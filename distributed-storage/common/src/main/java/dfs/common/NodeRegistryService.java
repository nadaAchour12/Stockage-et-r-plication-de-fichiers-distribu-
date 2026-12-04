package dfs.common;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/** Interface RMI exposée aux NŒUDS DE STOCKAGE : enregistrement, heartbeat, rapports de blocs. */
public interface NodeRegistryService extends Remote {

    /** Enregistre (ou ré-enregistre) un nœud avec son rapport complet de blocs. */
    void register(NodeInfo info, List<String> storedBlockIds) throws RemoteException;

    /**
     * Heartbeat périodique. Renvoie les ordres à exécuter (réplication, suppression).
     * Lève {@link DfsException} (code {@link Constants#ERR_UNKNOWN_NODE}) si le nœud doit se ré-enregistrer.
     */
    List<NodeCommand> heartbeat(String nodeId, long usedBytes, long capacityBytes, int blockCount)
            throws RemoteException, DfsException;

    /** Notifie qu'un bloc vient d'être stocké durablement sur ce nœud. */
    void blockReceived(String nodeId, String blockId, long size, String checksum)
            throws RemoteException, DfsException;
}
