package dfs.metadata;

import dfs.common.NodeCommand;
import dfs.common.NodeInfo;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;

/** État interne (côté serveur de métadonnées) d'un nœud de stockage. */
class NodeState {
    NodeInfo info;
    boolean alive = true;
    long lastHeartbeat = System.currentTimeMillis();
    /** Octets réservés par des allocations en cours (remis à zéro à chaque heartbeat). */
    long reserved;
    final Queue<NodeCommand> commands = new ArrayDeque<>();
    /** Blocs à supprimer dès que le nœud (actuellement en panne) revient. */
    final Set<String> pendingDeletes = new HashSet<>();

    NodeState(NodeInfo info) {
        this.info = info;
    }

    long freeBytes() {
        return info.getCapacityBytes() - info.getUsedBytes() - reserved;
    }

    double load() {
        return (info.getUsedBytes() + reserved) / (double) Math.max(1, info.getCapacityBytes());
    }
}
