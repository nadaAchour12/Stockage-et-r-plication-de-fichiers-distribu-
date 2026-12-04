package dfs.common;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/** Client TCP du protocole de blocs (voir {@link Protocol}). Une connexion par opération. */
public final class BlockTransfer {
    private BlockTransfer() {}

    private static Socket open(String host, int port) throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), Protocol.CONNECT_TIMEOUT_MS);
        s.setSoTimeout(Protocol.READ_TIMEOUT_MS);
        s.setTcpNoDelay(true);
        return s;
    }

    private static DataOutputStream request(Socket s, byte op, String blockId) throws IOException {
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 64 * 1024));
        out.writeInt(Protocol.MAGIC);
        out.writeByte(op);
        out.writeUTF(blockId);
        return out;
    }

    private static void check(byte status, String what) throws IOException {
        switch (status) {
            case Protocol.ST_OK: return;
            case Protocol.ST_NOT_FOUND: throw new FileNotFoundException(what + " : bloc introuvable");
            case Protocol.ST_CHECKSUM: throw new ChecksumException(what + " : empreinte SHA-256 invalide");
            default: throw new IOException(what + " : erreur côté nœud (statut " + status + ")");
        }
    }

    public static void putBlock(String host, int port, String blockId, String sha256, byte[] data)
            throws IOException {
        try (Socket s = open(host, port)) {
            DataOutputStream out = request(s, Protocol.OP_PUT, blockId);
            out.writeUTF(sha256);
            out.writeLong(data.length);
            out.write(data);
            out.flush();
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            check(in.readByte(), "PUT " + blockId + " → " + host + ":" + port);
        }
    }

    public static byte[] getBlock(String host, int port, String blockId) throws IOException {
        try (Socket s = open(host, port)) {
            DataOutputStream out = request(s, Protocol.OP_GET, blockId);
            out.flush();
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 64 * 1024));
            check(in.readByte(), "GET " + blockId + " ← " + host + ":" + port);
            long len = in.readLong();
            if (len < 0 || len > Protocol.MAX_BLOCK_SIZE) {
                throw new IOException("Longueur de bloc invalide : " + len);
            }
            byte[] buf = new byte[(int) len];
            in.readFully(buf);
            return buf;
        }
    }

    public static boolean hasBlock(String host, int port, String blockId) throws IOException {
        try (Socket s = open(host, port)) {
            DataOutputStream out = request(s, Protocol.OP_HAS, blockId);
            out.flush();
            return new DataInputStream(s.getInputStream()).readByte() == Protocol.ST_OK;
        }
    }

    public static boolean deleteBlock(String host, int port, String blockId) throws IOException {
        try (Socket s = open(host, port)) {
            DataOutputStream out = request(s, Protocol.OP_DELETE, blockId);
            out.flush();
            return new DataInputStream(s.getInputStream()).readByte() == Protocol.ST_OK;
        }
    }
}
