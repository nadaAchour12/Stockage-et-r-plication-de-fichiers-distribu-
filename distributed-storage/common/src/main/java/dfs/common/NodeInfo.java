package dfs.common;

import java.io.Serializable;
import java.util.Objects;

/** Description d'un nœud de stockage (adresse TCP + statistiques). */
public class NodeInfo implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String nodeId;
    private final String host;
    private final int port;
    private long capacityBytes;
    private long usedBytes;
    private int blockCount;
    private boolean alive = true;
    private long lastHeartbeatAgeMs;

    public NodeInfo(String nodeId, String host, int port, long capacityBytes) {
        this.nodeId = nodeId;
        this.host = host;
        this.port = port;
        this.capacityBytes = capacityBytes;
    }

    public NodeInfo copy() {
        NodeInfo n = new NodeInfo(nodeId, host, port, capacityBytes);
        n.usedBytes = usedBytes;
        n.blockCount = blockCount;
        n.alive = alive;
        n.lastHeartbeatAgeMs = lastHeartbeatAgeMs;
        return n;
    }

    public String getNodeId() { return nodeId; }
    public String getHost() { return host; }
    public int getPort() { return port; }
    public long getCapacityBytes() { return capacityBytes; }
    public void setCapacityBytes(long v) { this.capacityBytes = v; }
    public long getUsedBytes() { return usedBytes; }
    public void setUsedBytes(long v) { this.usedBytes = v; }
    public int getBlockCount() { return blockCount; }
    public void setBlockCount(int v) { this.blockCount = v; }
    public boolean isAlive() { return alive; }
    public void setAlive(boolean v) { this.alive = v; }
    public long getLastHeartbeatAgeMs() { return lastHeartbeatAgeMs; }
    public void setLastHeartbeatAgeMs(long v) { this.lastHeartbeatAgeMs = v; }

    public String address() {
        return host + ":" + port;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof NodeInfo && ((NodeInfo) o).nodeId.equals(nodeId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(nodeId);
    }

    @Override
    public String toString() {
        return nodeId + "@" + address();
    }
}
