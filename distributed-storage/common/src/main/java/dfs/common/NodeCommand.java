package dfs.common;

import java.io.Serializable;

/**
 * Ordre donné par le serveur de métadonnées à un nœud de stockage, en réponse à un heartbeat
 * (le nœud « tire » ses ordres : aucun rappel RMI vers les nœuds n'est nécessaire).
 */
public class NodeCommand implements Serializable {
    private static final long serialVersionUID = 1L;

    public enum Type { REPLICATE, DELETE }

    private final Type type;
    private final String blockId;
    private final NodeInfo source;       // REPLICATE : nœud où copier le bloc
    private final long expectedSize;     // REPLICATE
    private final String expectedChecksum; // REPLICATE

    private NodeCommand(Type type, String blockId, NodeInfo source, long size, String checksum) {
        this.type = type;
        this.blockId = blockId;
        this.source = source;
        this.expectedSize = size;
        this.expectedChecksum = checksum;
    }

    public static NodeCommand replicate(String blockId, NodeInfo source, long size, String checksum) {
        return new NodeCommand(Type.REPLICATE, blockId, source, size, checksum);
    }

    public static NodeCommand delete(String blockId) {
        return new NodeCommand(Type.DELETE, blockId, null, 0, null);
    }

    public Type getType() { return type; }
    public String getBlockId() { return blockId; }
    public NodeInfo getSource() { return source; }
    public long getExpectedSize() { return expectedSize; }
    public String getExpectedChecksum() { return expectedChecksum; }

    @Override
    public String toString() {
        return type + " " + blockId + (source != null ? " depuis " + source : "");
    }
}
