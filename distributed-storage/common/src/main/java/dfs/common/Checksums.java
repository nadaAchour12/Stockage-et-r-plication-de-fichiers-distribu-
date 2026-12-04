package dfs.common;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Empreintes SHA-256 des blocs. */
public final class Checksums {
    private Checksums() {}

    public static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sha256Hex(byte[] data) {
        return toHex(newDigest().digest(data));
    }

    public static String sha256Hex(byte[] data, int off, int len) {
        MessageDigest md = newDigest();
        md.update(data, off, len);
        return toHex(md.digest());
    }

    public static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
