package dfs.storage;

import dfs.common.ChecksumException;
import dfs.common.Log;
import dfs.common.Protocol;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Serveur TCP de transfert de blocs (protocole décrit dans {@link Protocol}), un thread par connexion. */
public class TcpBlockServer implements Closeable {

    /** Appelé après le stockage durable d'un bloc, avant de répondre OK au client. */
    public interface BlockListener {
        void onBlockStored(String blockId, long size, String sha256) throws Exception;
    }

    private final String nodeId;
    private final BlockStore store;
    private final BlockListener listener;
    private final ServerSocket server;
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "tcp-block-handler");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean running = true;

    public TcpBlockServer(String nodeId, int port, BlockStore store, BlockListener listener) throws IOException {
        this.nodeId = nodeId;
        this.store = store;
        this.listener = listener;
        this.server = new ServerSocket();
        this.server.setReuseAddress(true);
        this.server.bind(new InetSocketAddress(port));
    }

    public int getPort() {
        return server.getLocalPort();
    }

    public void start() {
        Thread acceptor = new Thread(() -> {
            while (running) {
                try {
                    Socket s = server.accept();
                    pool.execute(() -> handle(s));
                } catch (IOException e) {
                    if (running) Log.warn(nodeId, "accept : %s", e);
                }
            }
        }, "tcp-block-acceptor-" + nodeId);
        acceptor.setDaemon(true);
        acceptor.start();
        Log.info(nodeId, "Serveur TCP de blocs à l'écoute sur le port %d", server.getLocalPort());
    }

    private void handle(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(Protocol.READ_TIMEOUT_MS);
            sock.setTcpNoDelay(true);
            DataInputStream in = new DataInputStream(new BufferedInputStream(sock.getInputStream(), 64 * 1024));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(sock.getOutputStream(), 64 * 1024));

            if (in.readInt() != Protocol.MAGIC) {
                out.writeByte(Protocol.ST_ERROR);
                out.flush();
                return;
            }
            byte op = in.readByte();
            String blockId = in.readUTF();
            try {
                BlockStore.checkId(blockId);
                switch (op) {
                    case Protocol.OP_PUT: doPut(in, out, blockId); break;
                    case Protocol.OP_GET: doGet(out, blockId); break;
                    case Protocol.OP_DELETE:
                        out.writeByte(store.delete(blockId) ? Protocol.ST_OK : Protocol.ST_NOT_FOUND);
                        break;
                    case Protocol.OP_HAS:
                        out.writeByte(store.has(blockId) ? Protocol.ST_OK : Protocol.ST_NOT_FOUND);
                        break;
                    default:
                        out.writeByte(Protocol.ST_ERROR);
                }
            } catch (IOException e) {
                Log.warn(nodeId, "Requête %d sur %s refusée : %s", op, blockId, e.getMessage());
                out.writeByte(Protocol.ST_ERROR);
            }
            out.flush();
        } catch (IOException e) {
            if (running) Log.warn(nodeId, "Connexion interrompue : %s", e.getMessage());
        }
    }

    private void doPut(DataInputStream in, DataOutputStream out, String blockId) throws IOException {
        String expected = in.readUTF();
        long length = in.readLong();
        if (length < 0 || length > Protocol.MAX_BLOCK_SIZE) throw new IOException("Longueur invalide : " + length);
        String actual;
        try {
            actual = store.put(blockId, in, length, expected);
        } catch (ChecksumException e) {
            Log.warn(nodeId, "Bloc %s rejeté : %s", blockId, e.getMessage());
            out.writeByte(Protocol.ST_CHECKSUM);
            return;
        }
        try {
            listener.onBlockStored(blockId, length, actual); // le serveur de métadonnées apprend la réplique
        } catch (Exception e) {
            Log.warn(nodeId, "Bloc %s stocké mais métadonnées non notifiées : %s", blockId, e.getMessage());
            out.writeByte(Protocol.ST_ERROR);
            return;
        }
        out.writeByte(Protocol.ST_OK);
        Log.info(nodeId, "PUT %s (%d o) OK", blockId, length);
    }

    private void doGet(DataOutputStream out, String blockId) throws IOException {
        if (!store.has(blockId)) {
            out.writeByte(Protocol.ST_NOT_FOUND);
            return;
        }
        Path p = store.path(blockId);
        long size = Files.size(p);
        out.writeByte(Protocol.ST_OK);
        out.writeLong(size);
        try (InputStream fin = Files.newInputStream(p)) {
            fin.transferTo(out);
        }
    }

    @Override
    public void close() {
        running = false;
        try { server.close(); } catch (IOException ignored) { }
        pool.shutdownNow();
    }
}
