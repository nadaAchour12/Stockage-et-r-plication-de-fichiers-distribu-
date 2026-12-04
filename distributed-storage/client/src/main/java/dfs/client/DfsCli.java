package dfs.client;

import dfs.common.Args;
import dfs.common.ClusterStatus;
import dfs.common.Constants;
import dfs.common.DfsException;
import dfs.common.FileInfo;
import dfs.common.NodeInfo;
import dfs.common.BlockInfo;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Client en ligne de commande.
 * <pre>
 * java -jar dfs-client.jar --user alice [--meta localhost:1099] [--threads 4] [commande …]
 * Sans commande : shell interactif.
 * </pre>
 */
public class DfsCli {

    private static final String HELP = String.join("\n",
            "Commandes :",
            "  ls [chemin]                    liste un répertoire (défaut : /)",
            "  mkdir <chemin>                 crée un répertoire (et ses parents)",
            "  put <local> <distant> [-r n]   envoie un fichier (n répliques, défaut du serveur)",
            "  get <distant> <local>          télécharge un fichier",
            "  rm <chemin>                    supprime un fichier ou un répertoire vide",
            "  stat <chemin>                  détails : blocs, empreintes, répliques",
            "  share <chemin> <user|*>        autorise la lecture (« * » = tout le monde)",
            "  unshare <chemin> <user>        retire l'autorisation de lecture",
            "  status                         état du cluster (nœuds, blocs sous-répliqués)",
            "  help | exit");

    public static void main(String[] argv) throws Exception {
        Args a = new Args(argv);
        String user = a.get("user", System.getProperty("user.name", "anonymous"));
        String[] meta = a.get("meta", "localhost:" + Constants.DEFAULT_RMI_PORT).split(":");
        DfsClient client = new DfsClient(user, meta[0],
                meta.length > 1 ? Integer.parseInt(meta[1]) : Constants.DEFAULT_RMI_PORT, a.getInt("threads", 4));
        try {
            if (!a.positional().isEmpty()) {
                run(client, a.positional());
            } else {
                System.out.println("Connecté en tant que « " + user + " ». Tapez « help ».");
                BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
                while (true) {
                    System.out.print("dfs:" + user + "> ");
                    System.out.flush();
                    String line = in.readLine();
                    if (line == null) break;
                    List<String> t = tokenize(line);
                    if (t.isEmpty()) continue;
                    if (t.get(0).equals("exit") || t.get(0).equals("quit")) break;
                    run(client, t);
                }
            }
        } finally {
            client.close();
        }
    }

    static void run(DfsClient c, List<String> t) {
        try {
            String cmd = t.get(0);
            switch (cmd) {
                case "help": System.out.println(HELP); break;
                case "ls": ls(c, t.size() > 1 ? t.get(1) : "/"); break;
                case "mkdir": need(t, 2); c.mkdir(t.get(1)); break;
                case "put": put(c, t); break;
                case "get": get(c, t); break;
                case "rm": need(t, 2); c.delete(t.get(1)); break;
                case "stat": need(t, 2); stat(c.stat(t.get(1))); break;
                case "share": need(t, 3); c.share(t.get(1), t.get(2)); break;
                case "unshare": need(t, 3); c.unshare(t.get(1), t.get(2)); break;
                case "status": status(c.status()); break;
                default: System.out.println("Commande inconnue : " + cmd + " (help)");
            }
        } catch (DfsException e) {
            System.out.println("Erreur : " + e.getMessage());
        } catch (IllegalArgumentException e) {
            System.out.println("Usage incorrect : " + e.getMessage());
        } catch (Exception e) {
            System.out.println("Échec : " + e);
        }
    }

    private static void need(List<String> t, int n) {
        if (t.size() < n) throw new IllegalArgumentException("arguments manquants pour « " + t.get(0) + " »");
    }

    private static void ls(DfsClient c, String dir) throws Exception {
        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm");
        for (FileInfo f : c.list(dir)) {
            if (f.isDirectory()) {
                System.out.printf("d  %-10s %12s  %-16s  %s/%n", "-", "-", "", f.getName());
            } else {
                System.out.printf("-  %-10s %12d  %-16s  %s  (x%d)%n", f.getOwner(), f.getSize(),
                        df.format(new Date(f.getCreatedAt())), f.getName(), f.getReplication());
            }
        }
    }

    private static void put(DfsClient c, List<String> t) throws Exception {
        need(t, 3);
        int rep = 0;
        for (int i = 3; i + 1 < t.size(); i++) if (t.get(i).equals("-r")) rep = Integer.parseInt(t.get(i + 1));
        Path local = Paths.get(t.get(1));
        String remote = t.get(2);
        if (remote.endsWith("/")) remote += local.getFileName();
        long t0 = System.nanoTime();
        FileInfo fi = c.upload(local, remote, rep, progressBar("envoi"));
        System.out.printf("%nEnvoyé : %s (%d o, %d bloc(s), x%d) en %.2f s%n", fi.getPath(), fi.getSize(),
                fi.getBlocks().size(), fi.getReplication(), (System.nanoTime() - t0) / 1e9);
    }

    private static void get(DfsClient c, List<String> t) throws Exception {
        need(t, 3);
        long t0 = System.nanoTime();
        c.download(t.get(1), Paths.get(t.get(2)), progressBar("réception"));
        System.out.printf("%nTéléchargé dans %s en %.2f s%n", t.get(2), (System.nanoTime() - t0) / 1e9);
    }

    private static ProgressListener progressBar(String label) {
        return (done, total) -> {
            int pct = total == 0 ? 100 : (int) (done * 100 / total);
            System.out.print("\r" + label + " : " + pct + " %   ");
            System.out.flush();
        };
    }

    private static void stat(FileInfo f) {
        if (f.isDirectory()) {
            System.out.println(f.getPath() + " : répertoire");
            return;
        }
        System.out.printf("%s%n  propriétaire : %s%n  taille : %d o%n  bloc : %d o, réplication voulue : %d%n  lecteurs : %s%n",
                f.getPath(), f.getOwner(), f.getSize(), f.getBlockSize(), f.getReplication(),
                f.getReaders().isEmpty() ? "(propriétaire seul)" : f.getReaders());
        for (BlockInfo b : f.getBlocks()) {
            System.out.printf("  bloc %d  %s  %d o  sha256=%s…  répliques=%s%n", b.getIndex(), b.getBlockId(),
                    b.getSize(), b.getChecksum() == null ? "?" : b.getChecksum().substring(0, 12), b.getLocations());
        }
    }

    private static void status(ClusterStatus s) {
        System.out.printf("Fichiers : %d   Blocs : %d   Octets logiques : %d   Réplication par défaut : %d%n",
                s.getFileCount(), s.getBlockCount(), s.getLogicalBytes(), s.getDefaultReplication());
        System.out.printf("Blocs sous-répliqués : %d   Blocs perdus : %d%n", s.getUnderReplicatedBlocks(), s.getLostBlocks());
        System.out.printf("%-10s %-8s %-22s %8s %12s %12s%n", "NŒUD", "ÉTAT", "ADRESSE", "BLOCS", "UTILISÉ", "CAPACITÉ");
        for (NodeInfo n : s.getNodes()) {
            System.out.printf("%-10s %-8s %-22s %8d %12d %12d%n", n.getNodeId(), n.isAlive() ? "VIVANT" : "EN PANNE",
                    n.address(), n.getBlockCount(), n.getUsedBytes(), n.getCapacityBytes());
        }
    }

    /** Découpe une ligne en mots ; les guillemets doubles protègent les espaces. */
    static List<String> tokenize(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false, has = false;
        for (char ch : line.toCharArray()) {
            if (ch == '"') { inQuotes = !inQuotes; has = true; }
            else if (Character.isWhitespace(ch) && !inQuotes) {
                if (has) { out.add(cur.toString()); cur.setLength(0); has = false; }
            } else { cur.append(ch); has = true; }
        }
        if (has) out.add(cur.toString());
        return out;
    }
}
