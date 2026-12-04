package dfs.client;

import dfs.common.BlockInfo;
import dfs.common.BlockTransfer;
import dfs.common.Checksums;
import dfs.common.DfsException;
import dfs.common.FileInfo;
import dfs.common.MetadataService;
import dfs.common.NodeInfo;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Téléchargement : (1) RMI {@code openFile} → blocs + répliques vivantes ; (2) lecture TCP parallèle des blocs,
 * avec vérification SHA-256 et bascule automatique sur la réplique suivante en cas de panne ou de corruption ;
 * (3) assemblage dans un fichier temporaire {@code .part} renommé en fin de transfert.
 */
public class DownloadManager {
    private final String user;
    private final MetadataService meta;
    private final ExecutorService pool;

    public DownloadManager(String user, MetadataService meta, int threads) {
        this.user = user;
        this.meta = meta;
        this.pool = Executors.newFixedThreadPool(Math.max(1, threads), r -> {
            Thread t = new Thread(r, "download");
            t.setDaemon(true);
            return t;
        });
    }

    public void download(String remote, Path local, ProgressListener listener) throws IOException, DfsException {
        FileInfo fi = meta.openFile(user, remote);
        ProgressListener progress = listener == null ? ProgressListener.NONE : listener;
        Path part = local.resolveSibling(local.getFileName() + ".part");
        if (local.getParent() != null) Files.createDirectories(local.getParent());

        try (FileChannel ch = FileChannel.open(part, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            AtomicLong done = new AtomicLong();
            List<Future<?>> futures = new ArrayList<>();
            for (BlockInfo b : fi.getBlocks()) {
                futures.add(pool.submit(() -> {
                    byte[] data = fetchBlock(b);
                    ByteBuffer buf = ByteBuffer.wrap(data);
                    long pos = (long) b.getIndex() * fi.getBlockSize();
                    while (buf.hasRemaining()) pos += ch.write(buf, pos);
                    progress.onProgress(done.addAndGet(b.getSize()), fi.getSize());
                    return null;
                }));
            }
            for (Future<?> f : futures) f.get();
            ch.force(true);
        } catch (ExecutionException e) {
            Files.deleteIfExists(part);
            Throwable c = e.getCause();
            if (c instanceof IOException) throw (IOException) c;
            throw new IOException("Téléchargement échoué : " + c, c);
        } catch (InterruptedException e) {
            Files.deleteIfExists(part);
            Thread.currentThread().interrupt();
            throw new IOException("Téléchargement interrompu", e);
        }
        Files.move(part, local, StandardCopyOption.REPLACE_EXISTING);
    }

    private byte[] fetchBlock(BlockInfo b) throws IOException {
        if (b.getLocations().isEmpty()) {
            throw new IOException("Bloc " + b.getIndex() + " indisponible : aucun nœud vivant ne le détient");
        }
        StringBuilder errors = new StringBuilder();
        for (NodeInfo n : b.getLocations()) {      // ordre aléatoire fixé par le serveur
            try {
                byte[] data = BlockTransfer.getBlock(n.getHost(), n.getPort(), b.getBlockId());
                if (data.length != b.getSize()) throw new IOException("taille inattendue (" + data.length + " o)");
                if (!Checksums.sha256Hex(data).equals(b.getChecksum())) throw new IOException("SHA-256 invalide");
                return data;
            } catch (IOException e) {
                errors.append(" [").append(n).append(": ").append(e.getMessage()).append("]");
            }
        }
        throw new IOException("Bloc " + b.getIndex() + " illisible sur toutes les répliques :" + errors);
    }

    public void close() {
        pool.shutdownNow();
    }
}
