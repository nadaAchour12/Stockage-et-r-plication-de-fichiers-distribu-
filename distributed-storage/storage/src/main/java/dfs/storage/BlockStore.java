package dfs.storage;

import dfs.common.ChecksumException;
import dfs.common.Checksums;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Stockage local des blocs : un fichier {@code <blockId>.blk} par bloc dans le répertoire de données.
 * L'écriture passe par un fichier temporaire puis un renommage atomique : un bloc n'est jamais visible à moitié écrit.
 */
public class BlockStore {
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private static final String EXT = ".blk";

    private final Path dir;
    private final AtomicLong used = new AtomicLong();

    public BlockStore(Path dir) throws IOException {
        this.dir = dir;
        Files.createDirectories(dir);
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                String n = p.getFileName().toString();
                if (n.endsWith(".tmp")) Files.deleteIfExists(p);           // écritures interrompues
                else if (n.endsWith(EXT)) used.addAndGet(Files.size(p));
            }
        }
    }

    /** Empêche toute traversée de répertoire via un identifiant de bloc malveillant. */
    public static void checkId(String blockId) throws IOException {
        if (blockId == null || !VALID_ID.matcher(blockId).matches()) {
            throw new IOException("Identifiant de bloc invalide");
        }
    }

    private Path pathOf(String blockId) throws IOException {
        checkId(blockId);
        return dir.resolve(blockId + EXT);
    }

    /**
     * Écrit un bloc de {@code length} octets lu sur {@code in}. Renvoie son SHA-256.
     * Si {@code expectedSha256} n'est pas nul et ne correspond pas, le bloc est rejeté ({@link ChecksumException}).
     */
    public String put(String blockId, InputStream in, long length, String expectedSha256) throws IOException {
        Path target = pathOf(blockId);
        Path tmp = dir.resolve(blockId + "." + UUID.randomUUID() + ".tmp");
        MessageDigest md = Checksums.newDigest();
        try {
            try (OutputStream out = Files.newOutputStream(tmp)) {
                byte[] buf = new byte[64 * 1024];
                long remaining = length;
                while (remaining > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                    if (n < 0) throw new IOException("Flux interrompu : " + remaining + " octet(s) manquant(s)");
                    md.update(buf, 0, n);
                    out.write(buf, 0, n);
                    remaining -= n;
                }
            }
            String actual = Checksums.toHex(md.digest());
            if (expectedSha256 != null && !expectedSha256.equalsIgnoreCase(actual)) {
                throw new ChecksumException("SHA-256 attendu " + expectedSha256 + " mais calculé " + actual);
            }
            long old = Files.exists(target) ? Files.size(target) : 0;
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            used.addAndGet(length - old);
            return actual;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public boolean has(String blockId) throws IOException {
        return Files.isRegularFile(pathOf(blockId));
    }

    public long size(String blockId) throws IOException {
        return Files.size(pathOf(blockId));
    }

    /** Chemin du fichier d'un bloc (lecture par flux direct). */
    public Path path(String blockId) throws IOException {
        return pathOf(blockId);
    }

    public boolean delete(String blockId) throws IOException {
        Path p = pathOf(blockId);
        if (!Files.exists(p)) return false;
        long size = Files.size(p);
        boolean deleted = Files.deleteIfExists(p);
        if (deleted) used.addAndGet(-size);
        return deleted;
    }

    /** Identifiants de tous les blocs présents (rapport de blocs envoyé au serveur de métadonnées). */
    public List<String> listBlocks() throws IOException {
        List<String> ids = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*" + EXT)) {
            for (Path p : ds) {
                String n = p.getFileName().toString();
                ids.add(n.substring(0, n.length() - EXT.length()));
            }
        }
        return ids;
    }

    public long usedBytes() {
        return used.get();
    }

    public int blockCount() throws IOException {
        return listBlocks().size();
    }
}
