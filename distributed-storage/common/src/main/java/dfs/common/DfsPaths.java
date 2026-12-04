package dfs.common;

import java.util.ArrayList;
import java.util.List;

/** Normalisation des chemins du système de fichiers distribué (style POSIX, séparateur « / »). */
public final class DfsPaths {
    private DfsPaths() {}

    public static String normalize(String raw) throws DfsException {
        if (raw == null || raw.isBlank()) {
            throw new DfsException("Chemin vide");
        }
        List<String> parts = new ArrayList<>();
        for (String seg : raw.trim().split("/")) {
            if (seg.isEmpty() || seg.equals(".")) continue;
            if (seg.equals("..")) throw new DfsException("Chemin invalide (« .. » interdit) : " + raw);
            if (seg.indexOf('\0') >= 0) throw new DfsException("Chemin invalide : " + raw);
            parts.add(seg);
        }
        return parts.isEmpty() ? Constants.ROOT : "/" + String.join("/", parts);
    }

    public static String parent(String normalized) {
        if (normalized.equals(Constants.ROOT)) return Constants.ROOT;
        int i = normalized.lastIndexOf('/');
        return i <= 0 ? Constants.ROOT : normalized.substring(0, i);
    }

    public static boolean isChild(String parent, String candidate) {
        return !candidate.equals(Constants.ROOT) && parent(candidate).equals(parent);
    }
}
