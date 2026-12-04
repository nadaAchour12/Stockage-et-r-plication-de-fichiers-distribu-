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
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Envoi d'un fichier : (1) RMI {@code createFile} → blocs + nœuds cibles ; (2) pour chaque bloc, en parallèle,
 * envoi TCP vers chaque réplique cible avec son SHA-256 ; (3) RMI {@code commitFile}.
 * Si un bloc n'a pu être écrit sur aucun nœud, l'envoi est annulé et le fichier supprimé.
 * Un bloc écrit sur moins de nœuds que prévu sera complété ensuite par l'auto-guérison.
 */
public class UploadManager {
    private final String user;
    private final MetadataService meta;
    private final ExecutorService pool;

    public UploadManager(String user, MetadataService meta, int threads) {
        this.user = user;
        this.meta = meta;
        this.pool = Executors.newFixedThreadPool(Math.max(1, threads), r -> {
            Thread t = new Thread(r, "upload");
            t.setDaemon(true);
            return t;
        });
    }

    public FileInfo upload(Path local, String remote, int replication, ProgressListener listener)
            throws IOException, DfsException {
        if (!Files.isRegularFile(local)) throw new IOException("Fichier local introuvable : " + local);
        long size = Files.size(local);
        FileInfo plan = meta.createFile(user, remote, size, 0, replication);
        ProgressListener progress = listener == null ? ProgressListener.NONE : listener;

        Map<String, String> checksums = new ConcurrentHashMap<>();
        AtomicLong done = new AtomicLong();
        try (FileChannel ch = FileChannel.open(local, StandardOpenOption.READ)) {
            List<Future<?>> futures = new ArrayList<>();
            for (BlockInfo b : plan.getBlocks()) {
                futures.add(pool.submit(() -> {
                    uploadBlock(ch, plan.getBlockSize(), b, checksums);
                    progress.onProgress(done.addAndGet(b.getSize()), size);
                    return null;
                }));
            }
            for (Future<?> f : futures) f.get();
            meta.commitFile(user, remote, checksums);
        } catch (ExecutionException e) {
            abort(remote);
            Throwable c = e.getCause();
            if (c instanceof IOException) throw (IOException) c;
            throw new IOException("Envoi échoué : " + c, c);
        } catch (InterruptedException e) {
            abort(remote);
            Thread.currentThread().interrupt();
            throw new IOException("Envoi interrompu", e);
        } catch (DfsException | RuntimeException e) {
            abort(remote);
            throw e;
        }
        return plan;
    }

    private void uploadBlock(FileChannel ch, int blockSize, BlockInfo b, Map<String, String> checksums)
            throws IOException {
        ByteBuffer buf = ByteBuffer.allocate((int) b.getSize());
        long pos = (long) b.getIndex() * blockSize;
        while (buf.hasRemaining()) {
            int n = ch.read(buf, pos + buf.position());
            if (n < 0) throw new IOException("Fin de fichier inattendue (fichier modifié pendant l'envoi ?)");
        }
        byte[] data = buf.array();
        String sha = Checksums.sha256Hex(data);

        int ok = 0;
        StringBuilder errors = new StringBuilder();
        for (NodeInfo target : b.getLocations()) {
            try {
                BlockTransfer.putBlock(target.getHost(), target.getPort(), b.getBlockId(), sha, data);
                ok++;
            } catch (IOException e) {
                errors.append(" [").append(target).append(": ").append(e.getMessage()).append("]");
            }
        }
        if (ok == 0) throw new IOException("Bloc " + b.getIndex() + " : aucune réplique écrite." + errors);
        checksums.put(b.getBlockId(), sha);
    }

    private void abort(String remote) {
        try {
            meta.delete(user, remote);
        } catch (Exception ignored) {
            // le serveur abandonne de toute façon les envois non validés
        }
    }

    public void close() {
        pool.shutdownNow();
    }
}
