package dfs.metadata;

import dfs.common.Log;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Surveille les heartbeats : un nœud silencieux plus de {@code timeoutMs} est déclaré en panne,
 * puis le {@link ReplicationManager} est relancé pour restaurer le niveau de réplication.
 */
public class HeartbeatMonitor {
    private static final String C = "heartbeat";

    private final MetadataServiceImpl svc;
    private final ReplicationManager replication;
    private final long timeoutMs;
    private final long intervalMs;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "heartbeat-monitor");
        t.setDaemon(true);
        return t;
    });

    public HeartbeatMonitor(MetadataServiceImpl svc, ReplicationManager replication, long timeoutMs, long intervalMs) {
        this.svc = svc;
        this.replication = replication;
        this.timeoutMs = timeoutMs;
        this.intervalMs = intervalMs;
    }

    public void start() {
        scheduler.scheduleWithFixedDelay(this::tick, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
        Log.info(C, "Surveillance démarrée (timeout %d ms, période %d ms)", timeoutMs, intervalMs);
    }

    void tick() {
        try {
            List<String> dead = svc.expireNodes(timeoutMs);
            if (!dead.isEmpty()) Log.warn(C, "Nœuds déclarés en panne : %s", dead);
            replication.scan(); // aussi à chaque tick : rattrape les blocs sous-répliqués (nouveau nœud, échec de copie…)
        } catch (Throwable t) {
            Log.warn(C, "Erreur dans le moniteur : %s", t);
        }
    }

    public void stop() {
        scheduler.shutdownNow();
    }
}
