package dfs.common;

/**
 * Protocole binaire TCP de transfert de blocs (client ↔ nœud, nœud ↔ nœud).
 *
 * <pre>
 * Requête : int MAGIC | byte op | UTF blockId | [données propres à l'opération]
 *   PUT    : UTF sha256 | long longueur | octets
 *   GET    : (rien)
 *   DELETE : (rien)
 *   HAS    : (rien)
 * Réponse : byte statut | [GET + OK : long longueur | octets]
 * </pre>
 * Toutes les valeurs numériques sont en gros-boutiste ({@link java.io.DataOutputStream}).
 */
public final class Protocol {
    private Protocol() {}

    public static final int MAGIC = 0x44465331; // "DFS1"

    public static final byte OP_PUT = 1;
    public static final byte OP_GET = 2;
    public static final byte OP_DELETE = 3;
    public static final byte OP_HAS = 4;

    public static final byte ST_OK = 0;
    public static final byte ST_NOT_FOUND = 1;
    public static final byte ST_CHECKSUM = 2;
    public static final byte ST_ERROR = 3;

    /** Garde-fou : taille maximale d'un bloc acceptée (256 Mio). */
    public static final long MAX_BLOCK_SIZE = 256L * 1024 * 1024;

    public static final int CONNECT_TIMEOUT_MS = 5_000;
    public static final int READ_TIMEOUT_MS = 30_000;
}
