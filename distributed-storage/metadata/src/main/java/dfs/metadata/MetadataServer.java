package dfs.metadata;

import dfs.common.Args;
import dfs.common.Constants;
import dfs.common.Log;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;

/**
 * Point d'entrée du serveur de métadonnées.
 * <pre>
 * java -jar metadata-server.jar [--port 1099] [--host &lt;adresse annoncée&gt;] [--data ./metadata-data]
 *                               [--replication 2] [--block-size 4194304] [--timeout 10000] [--interval 1000]
 * </pre>
 */
public class MetadataServer {
    private static final String C = "metadata";

    private final Registry registry;
    private final MetadataServiceImpl service;
    private final HeartbeatMonitor monitor;

    private MetadataServer(Registry registry, MetadataServiceImpl service, HeartbeatMonitor monitor) {
        this.registry = registry;
        this.service = service;
        this.monitor = monitor;
    }

    public static MetadataServer start(int port, String advertisedHost, Path dataDir, int replication,
                                       int blockSize, long timeoutMs, long checkIntervalMs) throws Exception {
        if (advertisedHost != null && !advertisedHost.isBlank()) {
            System.setProperty("java.rmi.server.hostname", advertisedHost);
        }
        Registry registry = LocateRegistry.createRegistry(port);
        MetadataServiceImpl service = new MetadataServiceImpl(port, dataDir, replication, blockSize);
        registry.rebind(Constants.RMI_NAME, service);
        ReplicationManager rm = new ReplicationManager(service);
        HeartbeatMonitor monitor = new HeartbeatMonitor(service, rm, timeoutMs, checkIntervalMs);
        monitor.start();
        Log.info(C, "Serveur de métadonnées prêt sur le port RMI %d (réplication=%d, bloc=%d o)",
                port, replication, blockSize);
        return new MetadataServer(registry, service, monitor);
    }

    public MetadataServiceImpl service() {
        return service;
    }

    public void stop() {
        try {
            monitor.stop();
            service.persist();
            try { registry.unbind(Constants.RMI_NAME); } catch (Exception ignored) { }
            UnicastRemoteObject.unexportObject(service, true);
            UnicastRemoteObject.unexportObject(registry, true);
            Log.info(C, "Serveur de métadonnées arrêté");
        } catch (Exception e) {
            Log.warn(C, "Arrêt : %s", e);
        }
    }

    public static void main(String[] argv) throws Exception {
        Args a = new Args(argv);
        MetadataServer s = start(
                a.getInt("port", Constants.DEFAULT_RMI_PORT),
                a.get("host", null),
                Paths.get(a.get("data", "metadata-data")),
                a.getInt("replication", Constants.DEFAULT_REPLICATION),
                a.getInt("block-size", Constants.DEFAULT_BLOCK_SIZE),
                a.getLong("timeout", Constants.HEARTBEAT_TIMEOUT_MS),
                a.getLong("interval", 1000));
        Runtime.getRuntime().addShutdownHook(new Thread(s::stop));
    }
}
