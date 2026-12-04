package dfs.common;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** Instantané de l'état du cluster (pour la commande « status »). */
public class ClusterStatus implements Serializable {
    private static final long serialVersionUID = 1L;

    private final List<NodeInfo> nodes = new ArrayList<>();
    private int fileCount;
    private int blockCount;
    private int underReplicatedBlocks;
    private int lostBlocks;
    private long logicalBytes;
    private int defaultReplication;

    public List<NodeInfo> getNodes() { return nodes; }
    public int getFileCount() { return fileCount; }
    public void setFileCount(int v) { fileCount = v; }
    public int getBlockCount() { return blockCount; }
    public void setBlockCount(int v) { blockCount = v; }
    public int getUnderReplicatedBlocks() { return underReplicatedBlocks; }
    public void setUnderReplicatedBlocks(int v) { underReplicatedBlocks = v; }
    public int getLostBlocks() { return lostBlocks; }
    public void setLostBlocks(int v) { lostBlocks = v; }
    public long getLogicalBytes() { return logicalBytes; }
    public void setLogicalBytes(long v) { logicalBytes = v; }
    public int getDefaultReplication() { return defaultReplication; }
    public void setDefaultReplication(int v) { defaultReplication = v; }
}
