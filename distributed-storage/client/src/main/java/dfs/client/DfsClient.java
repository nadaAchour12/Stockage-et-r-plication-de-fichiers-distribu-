package dfs.client;

import dfs.common.ClusterStatus;
import dfs.common.Constants;
import dfs.common.DfsException;
import dfs.common.FileInfo;
import dfs.common.MetadataService;

import java.io.IOException;
import java.nio.file.Path;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.util.List;

/** Façade du client : connexion RMI + opérations de haut niveau (upload/download via TCP). */
public class DfsClient {
    private final String user;
    private final MetadataService meta;
    private final UploadManager uploads;
    private final DownloadManager downloads;

    public DfsClient(String user, String metaHost, int metaPort, int threads)
            throws RemoteException, NotBoundException {
        this.user = user;
        this.meta = (MetadataService) LocateRegistry.getRegistry(metaHost, metaPort).lookup(Constants.RMI_NAME);
        this.uploads = new UploadManager(user, meta, threads);
        this.downloads = new DownloadManager(user, meta, threads);
    }

    public String getUser() { return user; }

    public void mkdir(String path) throws RemoteException, DfsException { meta.mkdir(user, path); }
    public List<FileInfo> list(String dir) throws RemoteException, DfsException { return meta.list(user, dir); }
    public FileInfo stat(String path) throws RemoteException, DfsException { return meta.stat(user, path); }
    public void delete(String path) throws RemoteException, DfsException { meta.delete(user, path); }
    public void share(String path, String target) throws RemoteException, DfsException { meta.share(user, path, target); }
    public void unshare(String path, String target) throws RemoteException, DfsException { meta.unshare(user, path, target); }
    public ClusterStatus status() throws RemoteException { return meta.getClusterStatus(); }

    public FileInfo upload(Path local, String remote, int replication, ProgressListener l)
            throws IOException, DfsException {
        return uploads.upload(local, remote, replication, l);
    }

    public void download(String remote, Path local, ProgressListener l) throws IOException, DfsException {
        downloads.download(remote, local, l);
    }

    public void close() {
        uploads.close();
        downloads.close();
    }
}
