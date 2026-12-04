package dfs.common;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Entrée de l'arborescence : fichier (liste de blocs) ou répertoire. */
public class FileInfo implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String path;
    private final String owner;
    private final long size;
    private final int blockSize;
    private final int replication;
    private final long createdAt;
    private final boolean directory;
    private boolean complete;
    private final Set<String> readers = new TreeSet<>();
    private final List<BlockInfo> blocks = new ArrayList<>();

    public FileInfo(String path, String owner, long size, int blockSize, int replication) {
        this(path, owner, size, blockSize, replication, false, System.currentTimeMillis());
    }

    private FileInfo(String path, String owner, long size, int blockSize, int replication,
                     boolean directory, long createdAt) {
        this.path = path;
        this.owner = owner;
        this.size = size;
        this.blockSize = blockSize;
        this.replication = replication;
        this.directory = directory;
        this.createdAt = createdAt;
        this.complete = directory;
    }

    public static FileInfo directory(String path, String owner) {
        return new FileInfo(path, owner, 0, 0, 0, true, System.currentTimeMillis());
    }

    /** Copie sans les blocs (les droits de lecture sont conservés). */
    public FileInfo shallowCopy() {
        FileInfo f = new FileInfo(path, owner, size, blockSize, replication, directory, createdAt);
        f.complete = complete;
        f.readers.addAll(readers);
        return f;
    }

    public String getPath() { return path; }
    public String getName() {
        int i = path.lastIndexOf('/');
        return (i < 0 || path.length() == 1) ? path : path.substring(i + 1);
    }
    public String getOwner() { return owner; }
    public long getSize() { return size; }
    public int getBlockSize() { return blockSize; }
    public int getReplication() { return replication; }
    public long getCreatedAt() { return createdAt; }
    public boolean isDirectory() { return directory; }
    public boolean isComplete() { return complete; }
    public void setComplete(boolean complete) { this.complete = complete; }
    public Set<String> getReaders() { return readers; }
    public List<BlockInfo> getBlocks() { return blocks; }

    @Override
    public String toString() {
        return (directory ? "DIR " : "FILE ") + path + " (" + size + "o, " + blocks.size() + " blocs)";
    }
}
