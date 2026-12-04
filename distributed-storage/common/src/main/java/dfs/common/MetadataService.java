package dfs.common;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;
import java.util.Map;

/**
 * Interface RMI exposée aux CLIENTS : gestion de l'arborescence, des emplacements de blocs
 * et des droits d'accès. Les données elles-mêmes ne transitent jamais par RMI (Sockets TCP).
 */
public interface MetadataService extends Remote {

    void mkdir(String user, String path) throws RemoteException, DfsException;

    /** Liste le contenu d'un répertoire (uniquement les entrées lisibles par l'utilisateur). */
    List<FileInfo> list(String user, String dir) throws RemoteException, DfsException;

    /** Informations détaillées (blocs + emplacements vivants) d'un fichier ou d'un répertoire. */
    FileInfo stat(String user, String path) throws RemoteException, DfsException;

    /**
     * Début d'un envoi : alloue les blocs et renvoie, pour chacun, les nœuds cibles
     * ({@code replication <= 0} et {@code blockSize <= 0} = valeurs par défaut du serveur).
     */
    FileInfo createFile(String user, String path, long size, int blockSize, int replication)
            throws RemoteException, DfsException;

    /** Fin d'un envoi : vérifie qu'au moins une réplique de chaque bloc existe et publie le fichier. */
    void commitFile(String user, String path, Map<String, String> blockChecksums)
            throws RemoteException, DfsException;

    /** Ouverture en lecture : blocs + emplacements des répliques vivantes. */
    FileInfo openFile(String user, String path) throws RemoteException, DfsException;

    /** Supprime un fichier ou un répertoire vide. */
    void delete(String user, String path) throws RemoteException, DfsException;

    /** Donne le droit de lecture à {@code targetUser} ({@code "*"} = public). Propriétaire uniquement. */
    void share(String owner, String path, String targetUser) throws RemoteException, DfsException;

    void unshare(String owner, String path, String targetUser) throws RemoteException, DfsException;

    ClusterStatus getClusterStatus() throws RemoteException;
}
