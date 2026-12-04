package dfs.client;

/** Reçoit la progression d'un transfert (octets traités / total). */
@FunctionalInterface
public interface ProgressListener {
    void onProgress(long doneBytes, long totalBytes);

    ProgressListener NONE = (d, t) -> { };
}
