package dfs.common;

/** Constantes partagées par tous les modules. */
public final class Constants {
    private Constants() {}

    /** Nom sous lequel le service de métadonnées est publié dans le registre RMI. */
    public static final String RMI_NAME = "MetadataService";
    public static final int DEFAULT_RMI_PORT = 1099;

    /** Taille de bloc par défaut : 4 Mio. */
    public static final int DEFAULT_BLOCK_SIZE = 4 * 1024 * 1024;
    /** Facteur de réplication par défaut. */
    public static final int DEFAULT_REPLICATION = 2;

    /** Période d'envoi des heartbeats (nœud → serveur de métadonnées). */
    public static final long HEARTBEAT_INTERVAL_MS = 3_000;
    /** Au-delà de ce délai sans heartbeat, un nœud est déclaré en panne. */
    public static final long HEARTBEAT_TIMEOUT_MS = 10_000;

    public static final String ROOT = "/";
    /** Pseudo-utilisateur signifiant « tout le monde » dans les droits de lecture. */
    public static final String PUBLIC = "*";

    /** Codes d'erreur transportés par {@link DfsException}. */
    public static final String ERR_UNKNOWN_NODE = "UNKNOWN_NODE";
}
