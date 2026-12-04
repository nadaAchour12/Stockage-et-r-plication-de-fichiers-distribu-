package dfs.common;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** Un bloc d'un fichier : identifiant, rang, taille, empreinte et emplacements des répliques. */
public class BlockInfo implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String blockId;
    private final int index;
    private final long size;
    private String checksum; // SHA-256 hexadécimal, connu après le premier stockage
    private final List<NodeInfo> locations = new ArrayList<>();

    public BlockInfo(String blockId, int index, long size) {
        this.blockId = blockId;
        this.index = index;
        this.size = size;
    }

    public String getBlockId() { return blockId; }
    public int getIndex() { return index; }
    public long getSize() { return size; }
    public String getChecksum() { return checksum; }
    public void setChecksum(String checksum) { this.checksum = checksum; }
    /** Nœuds (vivants) qui détiennent une réplique ; en création : cibles d'écriture. */
    public List<NodeInfo> getLocations() { return locations; }

    public BlockInfo copyWithoutLocations() {
        BlockInfo b = new BlockInfo(blockId, index, size);
        b.checksum = checksum;
        return b;
    }

    @Override
    public String toString() {
        return "Block#" + index + "[" + blockId + ", " + size + "o, " + locations + "]";
    }
}
