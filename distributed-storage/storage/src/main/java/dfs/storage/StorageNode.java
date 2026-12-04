package dfs.storage;

import dfs.common.Args;
import dfs.common.BlockTransfer;
import dfs.common.Checksums;
import dfs.common.Constants;
import dfs.common.DfsException;
import dfs.common.Log;
import dfs.common.NodeCommand;
import dfs.common.NodeInfo;
import dfs.common.NodeRegistryService;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Nœud de stockage : sert les blocs en TCP, s'enregistre auprès du serveur de métadonnées (RMI),
 * envoie des heartbeats et exécute les ordres reçus en réponse (réplication, suppression).
 * <pre>
 * java -jar storage-node.jar --id node1 --port 9001 --data ./data/node1 [--host localhost]
 *                            [--meta localhost:1099] [--capacity-mb 10240] [--heartbeat 3000]
 * </pre>
 */
public class StorageNode {
    private final String nodeId;
    private final String advertisedHost;
    private final int tcpPort;
    private final Path dataDir;
    private final String metaHost;
    private final int metaPort;
    private final long capacityBytes;
    private final long heartbeatMs;

    private BlockStore store;
    private TcpBlockServer tcp;
    private volatile NodeRegistryService registry;
    private ScheduledExecutorService heartbeats;
    private ExecutorService workers;
    private volatile boolean running;

    public StorageNode(String nodeId, String advertisedHost, int tcpPort, Path dataDir,
                       String metaHost, int metaPort, long capacityBytes, long heartbeatMs) {
        this.nodeId = nodeId;
        this.advertisedHost = advertisedHost;
        this.tcpPort = tcpPort;
        this.dataDir = dataDir;
        this.metaHost = metaHost;
        this.metaPort = metaPort;
        this.capacityBytes = capacityBytes;
        this.heartbeatMs = heartbeatMs;
    }

    public void start() throws IOException {
        store = new BlockStore(dataDir);
        tcp = new TcpBlockServer(nodeId, tcpPort, store, this::onBlockStored);
        tcp.start();
        running = true;
        workers = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "node-worker-" + nodeId);
            t.setDaemon(true);
            return t;
        });
        heartbeats = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "node-heartbeat-" + nodeId);
            t.setDaemon(true);
            return t;
        });
        heartbeats.scheduleWithFixedDelay(this::beat, 0, heartbeatMs, TimeUnit.MILLISECONDS);
    }

    public void stop() {
        running = false;
        if (heartbeats != null) heartbeats.shutdownNow();
        if (workers != null) workers.shutdownNow();
        if (tcp != null) tcp.close();
        Log.info(nodeId, "Nœud arrêté");
    }

    public String getNodeId() { return nodeId; }
    public BlockStore getStore() { return store; }

    // ---------------------------------------------------------------- liaison avec les métadonnées

    private NodeInfo describe() throws IOException {
        NodeInfo info = new NodeInfo(nodeId, advertisedHost, tcp.getPort(), capacityBytes);
        info.setUsedBytes(store.usedBytes());
        info.setBlockCount(store.blockCount());
        return info;
    }

    private synchronized boolean connect() {
        try {
            NodeRegistryService svc = (NodeRegistryService)
                    LocateRegistry.getRegistry(metaHost, metaPort).lookup(Constants.RMI_NAME);
            svc.register(describe(), store.listBlocks());
            registry = svc;
            return true;
        } catch (Exception e) {
            registry = null;
            Log.warn(nodeId, "Serveur de métadonnées injoignable (%s:%d) : %s", metaHost, metaPort, e.getMessage());
            return false;
        }
    }

    private void beat() {
        if (!running) return;
        try {
            if (registry == null && !connect()) return;
            List<NodeCommand> cmds;
            try {
                cmds = registry.heartbeat(nodeId, store.usedBytes(), capacityBytes, store.blockCount());
            } catch (DfsException e) {            // inconnu ou déclaré en panne : on renvoie le rapport de blocs
                registry = null;
                connect();
                return;
            } catch (RemoteException e) {
                Log.warn(nodeId, "Heartbeat échoué : %s", e.getMessage());
                registry = null;
                return;
            }
            for (NodeCommand c : cmds) workers.submit(() -> execute(c));
        } catch (Throwable t) {
            Log.warn(nodeId, "Erreur de heartbeat : %s", t);
        }
    }

    private void onBlockStored(String blockId, long size, String sha256) throws Exception {
        NodeRegistryService svc = registry;
        if (svc == null) throw new IOException("serveur de métadonnées injoignable");
        svc.blockReceived(nodeId, blockId, size, sha256);
    }

    // ---------------------------------------------------------------- exécution des ordres

    private void execute(NodeCommand c) {
        try {
            switch (c.getType()) {
                case DELETE:
                    if (store.delete(c.getBlockId())) Log.info(nodeId, "Bloc %s supprimé", c.getBlockId());
                    break;
                case REPLICATE:
                    replicate(c);
                    break;
                default:
                    break;
            }
        } catch (Exception e) {
            Log.warn(nodeId, "Ordre %s échoué : %s", c, e.getMessage());
        }
    }

    private void replicate(NodeCommand c) throws Exception {
        String id = c.getBlockId();
        if (!store.has(id)) {
            NodeInfo src = c.getSource();
            byte[] data = BlockTransfer.getBlock(src.getHost(), src.getPort(), id);
            String sha = Checksums.sha256Hex(data);
            if (data.length != c.getExpectedSize()
                    || (c.getExpectedChecksum() != null && !c.getExpectedChecksum().equals(sha))) {
                throw new IOException("réplique source corrompue (taille ou SHA-256 inattendu)");
            }
            store.put(id, new ByteArrayInputStream(data), data.length, sha);
            Log.info(nodeId, "Bloc %s répliqué depuis %s (%d o)", id, src.getNodeId(), data.length);
        }
        onBlockStored(id, store.size(id), c.getExpectedChecksum() != null ? c.getExpectedChecksum()
                : Checksums.sha256Hex(java.nio.file.Files.readAllBytes(store.path(id))));
    }

    // ---------------------------------------------------------------- main

    public static void main(String[] argv) throws Exception {
        Args a = new Args(argv);
        String id = a.get("id", null);
        if (id == null) {
            System.err.println("Usage : --id <nom> --port <tcp> --data <dossier> [--host h] [--meta h:p] [--capacity-mb n] [--heartbeat ms]");
            System.exit(2);
        }
        String[] meta = a.get("meta", "localhost:" + Constants.DEFAULT_RMI_PORT).split(":");
        StorageNode node = new StorageNode(
                id,
                a.get("host", "localhost"),
                a.getInt("port", 9001),
                Paths.get(a.get("data", "data/" + id)),
                meta[0],
                meta.length > 1 ? Integer.parseInt(meta[1]) : Constants.DEFAULT_RMI_PORT,
                a.getLong("capacity-mb", 10_240) * 1024 * 1024,
                a.getLong("heartbeat", Constants.HEARTBEAT_INTERVAL_MS));
        node.start();
        Runtime.getRuntime().addShutdownHook(new Thread(node::stop));
        Thread.currentThread().join();
    }
}
