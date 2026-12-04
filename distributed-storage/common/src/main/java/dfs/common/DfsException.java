package dfs.common;

/** Erreur métier du système de fichiers distribué (transportée à travers RMI). */
public class DfsException extends Exception {
    private static final long serialVersionUID = 1L;
    private final String code;

    public DfsException(String message) {
        this("ERROR", message);
    }

    public DfsException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
