package dfs.client;

import dfs.common.BlockInfo;
import dfs.common.DfsException;
import dfs.common.FileInfo;
import dfs.common.Log;
import dfs.metadata.MetadataServer;
import dfs.storage.StorageNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;

/**
 * Scénario complet dans une seule JVM : 1 serveur de métadonnées + 3 nœuds de stockage + 1 client.
 * Vérifie envoi, lecture, panne d'un nœud (auto-guérison), retour du nœud (sur-réplication),
 * corruption d'un bloc, droits d'accès et suppression.
 */
public class EndToEndHarness {

    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    static StorageNode node(String id, int port, Path dir, int metaPort) throws Exception {
        StorageNode n = new StorageNode(id, "localhost", port, dir, "localhost", metaPort, 1L << 30, 300);
        n.start();
        return n;
    }

    static void waitUntil(String what, long timeoutMs, java.util.function.BooleanSupplier cond) throws Exception {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            if (cond.getAsBoolean()) return;
            Thread.sleep(200);
        }
        throw new AssertionError("Délai dépassé : " + what);
    }

    static boolean allBlocksHave(DfsClient c, String path, int n) {
        try {
            FileInfo f = c.stat(path);
            for (BlockInfo b : f.getBlocks()) if (b.getLocations().size() != n) return false;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean deadCount(DfsClient c, int expected) {
        try { return c.status().getNodes().stream().filter(x -> !x.isAlive()).count() == expected; }
        catch (Exception e) { return false; }
    }

    static boolean totalBlocks(StorageNode[] nodes, int expected) {
        try {
            int t = 0;
            for (StorageNode n : nodes) t += n.getStore().blockCount();
            return t == expected;
        } catch (Exception e) { return false; }
    }

    public static void run() throws Exception {
        Path root = Files.createTempDirectory("dfs-e2e");
        int metaPort = 21099;
        MetadataServer meta = MetadataServer.start(metaPort, "localhost", root.resolve("meta"), 2, 64 * 1024, 1500, 300);
        StorageNode n1 = node("n1", 29001, root.resolve("n1"), metaPort);
        StorageNode n2 = node("n2", 29002, root.resolve("n2"), metaPort);
        StorageNode n3 = node("n3", 29003, root.resolve("n3"), metaPort);
        final StorageNode[] nodes = {n1, n2, n3};
        DfsClient alice = null, bob = null;
        try {
            waitUntil("enregistrement des 3 nœuds", 10_000, () -> {
                try { return new DfsClient("alice", "localhost", metaPort, 2).status().getNodes().size() == 3; }
                catch (Exception e) { return false; }
            });
            alice = new DfsClient("alice", "localhost", metaPort, 4);
            bob = new DfsClient("bob", "localhost", metaPort, 4);
            final DfsClient fa = alice;

            // --- données de test : 1 Mio + 123 octets (blocs de 64 Kio, dernier bloc partiel)
            byte[] data = new byte[1024 * 1024 + 123];
            new Random(42).nextBytes(data);
            Path src = root.resolve("src.bin");
            Files.write(src, data);

            alice.mkdir("/docs/projets");
            FileInfo up = alice.upload(src, "/docs/projets/data.bin", 0, null);
            check(up.getBlocks().size() == 17, "17 blocs attendus, obtenu " + up.getBlocks().size());
            check(allBlocksHave(alice, "/docs/projets/data.bin", 2), "chaque bloc doit avoir 2 répliques");
            System.out.println("[OK] envoi : 17 blocs x 2 répliques");

            Path dst = root.resolve("dst.bin");
            alice.download("/docs/projets/data.bin", dst, null);
            check(Arrays.equals(data, Files.readAllBytes(dst)), "contenu téléchargé différent");
            System.out.println("[OK] téléchargement identique");

            // --- fichier vide
            Path empty = root.resolve("empty.bin");
            Files.write(empty, new byte[0]);
            alice.upload(empty, "/docs/empty.bin", 0, null);
            alice.download("/docs/empty.bin", root.resolve("empty.out"), null);
            check(Files.size(root.resolve("empty.out")) == 0, "fichier vide");
            System.out.println("[OK] fichier vide");

            // --- droits d'accès
            try { bob.download("/docs/projets/data.bin", root.resolve("bob.bin"), null); check(false, "bob ne doit pas lire"); }
            catch (DfsException expected) { /* refusé */ }
            alice.share("/docs/projets/data.bin", "bob");
            bob.download("/docs/projets/data.bin", root.resolve("bob.bin"), null);
            check(Arrays.equals(data, Files.readAllBytes(root.resolve("bob.bin"))), "bob lecture");
            try { bob.delete("/docs/projets/data.bin"); check(false, "bob ne doit pas supprimer"); }
            catch (DfsException expected) { /* refusé */ }
            alice.unshare("/docs/projets/data.bin", "bob");
            try { bob.download("/docs/projets/data.bin", root.resolve("bob2.bin"), null); check(false, "droit retiré"); }
            catch (DfsException expected) { /* refusé */ }
            System.out.println("[OK] droits d'accès (partage / retrait / suppression interdite)");

            // --- panne du nœud n1 : auto-guérison sur n2/n3 (2 nœuds vivants → 2 répliques chacun)
            nodes[0].stop();
            waitUntil("détection de panne + auto-guérison", 30_000,
                    () -> allBlocksHave(fa, "/docs/projets/data.bin", 2) && deadCount(fa, 1));
            check(alice.status().getUnderReplicatedBlocks() == 0, "plus de bloc sous-répliqué");
            Path dst2 = root.resolve("dst2.bin");
            alice.download("/docs/projets/data.bin", dst2, null);
            check(Arrays.equals(data, Files.readAllBytes(dst2)), "lecture après panne");
            System.out.println("[OK] panne de n1 : blocs re-répliqués sur les nœuds survivants, lecture intacte");

            // --- retour de n1 (mêmes données) : sur-réplication → retour à 2 répliques exactement
            nodes[0] = node("n1", 29001, root.resolve("n1"), metaPort);
            waitUntil("retour de n1 + nettoyage des copies en trop", 30_000,
                    () -> allBlocksHave(fa, "/docs/projets/data.bin", 2) && deadCount(fa, 0));
            System.out.println("[OK] retour de n1 : réplication stabilisée à 2");

            // --- corruption d'une réplique : le client bascule sur l'autre
            FileInfo st = alice.stat("/docs/projets/data.bin");
            BlockInfo b0 = st.getBlocks().get(0);
            StorageNode[] all = nodes;
            String victim = b0.getLocations().get(0).getNodeId();
            for (StorageNode sn : all) {
                if (sn.getNodeId().equals(victim)) {
                    Path p = sn.getStore().path(b0.getBlockId());
                    byte[] bad = Files.readAllBytes(p);
                    bad[0] ^= 0x55;
                    Files.write(p, bad);
                }
            }
            for (int i = 0; i < 5; i++) {
                Path d = root.resolve("corrupt" + i + ".bin");
                alice.download("/docs/projets/data.bin", d, null);
                check(Arrays.equals(data, Files.readAllBytes(d)), "lecture avec une réplique corrompue");
            }
            System.out.println("[OK] réplique corrompue détectée (SHA-256), lecture via une autre réplique");

            // --- suppression : les blocs disparaissent des nœuds
            alice.delete("/docs/projets/data.bin");
            waitUntil("suppression des blocs sur les nœuds", 15_000, () -> totalBlocks(nodes, 0));
            System.out.println("[OK] suppression : blocs libérés sur tous les nœuds");
        } finally {
            if (alice != null) alice.close();
            if (bob != null) bob.close();
            for (StorageNode n : nodes) n.stop();
            meta.stop();
        }
    }

    public static void main(String[] args) throws Exception {
        Log.setQuiet(args.length > 0 && args[0].equals("--quiet"));
        run();
        System.out.println("TOUS LES TESTS DE BOUT EN BOUT ONT RÉUSSI");
        System.exit(0);
    }
}
