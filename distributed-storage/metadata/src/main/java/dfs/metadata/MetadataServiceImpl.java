package dfs.metadata;

import dfs.common.BlockInfo;
import dfs.common.ClusterStatus;
import dfs.common.Constants;
import dfs.common.DfsException;
import dfs.common.DfsPaths;
import dfs.common.FileInfo;
import dfs.common.Log;
import dfs.common.MetadataService;
import dfs.common.NodeCommand;
import dfs.common.NodeInfo;
import dfs.common.NodeRegistryService;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Cœur du serveur de métadonnées : espace de noms, table des blocs, droits d'accès, registre des nœuds.
 * Toutes les structures sont protégées par un verrou unique {@link #lock} (simple et sûr ; les
 * opérations sont courtes car aucune donnée de fichier ne passe par ce serveur).
 */
public class MetadataServiceImpl extends UnicastRemoteObject implements MetadataService, NodeRegistryService {
    private static final long serialVersionUID = 1L;
    private static final String C = "metadata";

    // ---- état (package-private : utilisé par ReplicationManager, toujours sous synchronized(lock)) ----
    final transient Object lock = new Object();
    final transient Map<String, FileInfo> files = new HashMap<>();          // chemin -> fichier
    final transient Set<String> dirs = new TreeSet<>();                     // répertoires
    final transient Map<String, BlockInfo> blocks = new HashMap<>();        // blockId -> bloc
    final transient Map<String, FileInfo> blockFile = new HashMap<>();      // blockId -> fichier propriétaire
    final transient Map<String, Set<String>> locations = new HashMap<>();   // blockId -> ids de nœuds vivants
    final transient Map<String, NodeState> nodes = new LinkedHashMap<>();
    /** blockId -> (nodeId cible -> heure de début) : réplications demandées, non encore confirmées. */
    final transient Map<String, Map<String, Long>> inflight = new HashMap<>();

    private final int defaultReplication;
    private final int defaultBlockSize;
    private final Path snapshotFile;

    /** Instantané persistant de l'espace de noms (les emplacements de blocs sont reconstruits par les nœuds). */
    static class Snapshot implements Serializable {
        private static final long serialVersionUID = 1L;
        final Set<String> dirs = new TreeSet<>();
        final List<FileInfo> files = new ArrayList<>();
    }

    public MetadataServiceImpl(int rmiPort, Path dataDir, int defaultReplication, int defaultBlockSize)
            throws IOException {
        super(rmiPort);
        this.defaultReplication = defaultReplication;
        this.defaultBlockSize = defaultBlockSize;
        Files.createDirectories(dataDir);
        this.snapshotFile = dataDir.resolve("namespace.ser");
        dirs.add(Constants.ROOT);
        load();
    }

    // ======================================================================================
    //  Persistance
    // ======================================================================================

    private void load() {
        if (!Files.exists(snapshotFile)) return;
        try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(snapshotFile))) {
            Snapshot s = (Snapshot) in.readObject();
            synchronized (lock) {
                dirs.addAll(s.dirs);
                for (FileInfo f : s.files) registerFileLocked(f);
            }
            Log.info(C, "Espace de noms rechargé : %d fichier(s), %d répertoire(s)", files.size(), dirs.size());
        } catch (Exception e) {
            Log.warn(C, "Impossible de recharger %s : %s", snapshotFile, e);
        }
    }

    /** À appeler sous {@code synchronized(lock)} après chaque modification de l'espace de noms. */
    private void persistLocked() {
        Snapshot s = new Snapshot();
        s.dirs.addAll(dirs);
        for (FileInfo f : files.values()) if (f.isComplete()) s.files.add(f); // les envois inachevés sont abandonnés
        Path tmp = snapshotFile.resolveSibling("namespace.ser.tmp");
        try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(tmp))) {
            out.writeObject(s);
        } catch (IOException e) {
            Log.warn(C, "Échec de la sauvegarde de l'espace de noms : %s", e);
            return;
        }
        try {
            Files.move(tmp, snapshotFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Log.warn(C, "Échec du remplacement de l'instantané : %s", e);
        }
    }

    public void persist() {
        synchronized (lock) {
            persistLocked();
        }
    }

    private void registerFileLocked(FileInfo f) {
        files.put(f.getPath(), f);
        for (BlockInfo b : f.getBlocks()) {
            blocks.put(b.getBlockId(), b);
            blockFile.put(b.getBlockId(), f);
        }
    }

    // ======================================================================================
    //  Utilitaires
    // ======================================================================================

    private static String requireUser(String u) throws DfsException {
        if (u == null || u.isBlank()) throw new DfsException("Utilisateur requis");
        return u.trim();
    }

    private static boolean canRead(String user, FileInfo f) {
        return f.getOwner().equals(user) || f.getReaders().contains(user)
                || f.getReaders().contains(Constants.PUBLIC);
    }

    private void ensureParentsLocked(String path) throws DfsException {
        String p = DfsPaths.parent(path);
        while (!p.equals(Constants.ROOT)) {
            if (files.containsKey(p)) throw new DfsException("« " + p + " » est un fichier, pas un répertoire");
            dirs.add(p);
            p = DfsPaths.parent(p);
        }
    }

    /** Copie à destination du client ; {@code withLocations} : ajoute les répliques vivantes de chaque bloc. */
    private FileInfo toClientCopy(FileInfo fi, boolean withLocations) {
        FileInfo c = fi.shallowCopy();
        for (BlockInfo b : fi.getBlocks()) {
            BlockInfo bc = b.copyWithoutLocations();
            if (withLocations) {
                for (String nid : locations.getOrDefault(b.getBlockId(), Collections.emptySet())) {
                    NodeState st = nodes.get(nid);
                    if (st != null && st.alive) bc.getLocations().add(st.info.copy());
                }
                Collections.shuffle(bc.getLocations()); // répartit la charge de lecture
            }
            c.getBlocks().add(bc);
        }
        return c;
    }

    /** Politique de placement : nœuds vivants les moins chargés, avec assez d'espace libre. */
    List<NodeState> chooseTargets(int count, long blockSize, Collection<String> exclude) {
        List<NodeState> cand = new ArrayList<>();
        for (NodeState n : nodes.values()) {
            if (n.alive && !exclude.contains(n.info.getNodeId()) && n.freeBytes() >= blockSize) cand.add(n);
        }
        Collections.shuffle(cand);                                   // départage aléatoire des égalités
        cand.sort(Comparator.comparingDouble(NodeState::load));
        return cand.size() > count ? new ArrayList<>(cand.subList(0, count)) : cand;
    }

    private void queueDeleteLocked(String blockId, String nodeId) {
        NodeState st = nodes.get(nodeId);
        if (st == null) return;
        if (st.alive) st.commands.add(NodeCommand.delete(blockId));
        else st.pendingDeletes.add(blockId);
    }

    private void removeFileLocked(FileInfo f) {
        for (BlockInfo b : f.getBlocks()) {
            Set<String> locs = locations.remove(b.getBlockId());
            if (locs != null) for (String nid : locs) queueDeleteLocked(b.getBlockId(), nid);
            // nœuds en panne : leur copie devient orpheline → supprimée à leur retour
            for (NodeState st : nodes.values()) if (!st.alive) st.pendingDeletes.add(b.getBlockId());
            inflight.remove(b.getBlockId());
            blocks.remove(b.getBlockId());
            blockFile.remove(b.getBlockId());
        }
        files.remove(f.getPath());
    }

    List<NodeInfo> aliveNodeInfos() {
        List<NodeInfo> l = new ArrayList<>();
        for (NodeState n : nodes.values()) if (n.alive) l.add(n.info.copy());
        return l;
    }

    // ======================================================================================
    //  MetadataService (clients)
    // ======================================================================================

    @Override
    public void mkdir(String user, String path) throws RemoteException, DfsException {
        user = requireUser(user);
        path = DfsPaths.normalize(path);
        synchronized (lock) {
            if (files.containsKey(path)) throw new DfsException("Un fichier existe déjà : " + path);
            ensureParentsLocked(path);
            dirs.add(path);
            persistLocked();
        }
        Log.info(C, "mkdir %s (par %s)", path, user);
    }

    @Override
    public List<FileInfo> list(String user, String dir) throws RemoteException, DfsException {
        user = requireUser(user);
        dir = DfsPaths.normalize(dir);
        synchronized (lock) {
            if (!dirs.contains(dir)) {
                if (files.containsKey(dir)) throw new DfsException("Pas un répertoire : " + dir);
                throw new DfsException("Répertoire introuvable : " + dir);
            }
            List<FileInfo> out = new ArrayList<>();
            for (String d : dirs) if (DfsPaths.isChild(dir, d)) out.add(FileInfo.directory(d, "-"));
            for (FileInfo f : files.values()) {
                if (f.isComplete() && DfsPaths.isChild(dir, f.getPath()) && canRead(user, f)) {
                    out.add(toClientCopy(f, false));
                }
            }
            out.sort(Comparator.comparing((FileInfo f) -> !f.isDirectory()).thenComparing(FileInfo::getPath));
            return out;
        }
    }

    @Override
    public FileInfo stat(String user, String path) throws RemoteException, DfsException {
        user = requireUser(user);
        path = DfsPaths.normalize(path);
        synchronized (lock) {
            FileInfo f = files.get(path);
            if (f != null && f.isComplete()) {
                if (!canRead(user, f)) throw new DfsException("Accès refusé : " + path);
                return toClientCopy(f, true);
            }
            if (dirs.contains(path)) return FileInfo.directory(path, "-");
            throw new DfsException("Introuvable : " + path);
        }
    }

    @Override
    public FileInfo createFile(String user, String path, long size, int blockSize, int replication)
            throws RemoteException, DfsException {
        user = requireUser(user);
        path = DfsPaths.normalize(path);
        if (path.equals(Constants.ROOT)) throw new DfsException("Chemin invalide");
        if (size < 0) throw new DfsException("Taille négative");
        int bs = blockSize > 0 ? blockSize : defaultBlockSize;
        int rep = replication > 0 ? replication : defaultReplication;

        synchronized (lock) {
            if (dirs.contains(path)) throw new DfsException("Un répertoire existe déjà : " + path);
            FileInfo old = files.get(path);
            if (old != null) {
                if (old.isComplete()) throw new DfsException("Le fichier existe déjà : " + path);
                if (!old.getOwner().equals(user)) throw new DfsException("Envoi en cours par un autre utilisateur");
                removeFileLocked(old); // reprise d'un envoi interrompu
            }
            ensureParentsLocked(path);
            if (aliveNodeInfos().isEmpty()) throw new DfsException("Aucun nœud de stockage disponible");

            FileInfo fi = new FileInfo(path, user, size, bs, rep);
            int n = (int) ((size + bs - 1) / bs);
            List<List<NodeState>> placement = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                long bsz = Math.min(bs, size - (long) i * bs);
                List<NodeState> targets = chooseTargets(rep, bsz, Collections.emptySet());
                if (targets.isEmpty()) throw new DfsException("Espace de stockage insuffisant");
                for (NodeState t : targets) t.reserved += bsz;
                placement.add(targets);
                fi.getBlocks().add(new BlockInfo(UUID.randomUUID().toString(), i, bsz));
            }
            registerFileLocked(fi);

            FileInfo reply = toClientCopy(fi, false);
            for (int i = 0; i < n; i++) {
                for (NodeState t : placement.get(i)) reply.getBlocks().get(i).getLocations().add(t.info.copy());
            }
            Log.info(C, "createFile %s (%d o, %d bloc(s), réplication %d) par %s", path, size, n, rep, user);
            return reply;
        }
    }

    @Override
    public void commitFile(String user, String path, Map<String, String> blockChecksums)
            throws RemoteException, DfsException {
        user = requireUser(user);
        path = DfsPaths.normalize(path);
        synchronized (lock) {
            FileInfo f = files.get(path);
            if (f == null) throw new DfsException("Aucun envoi en cours pour " + path);
            if (!f.getOwner().equals(user)) throw new DfsException("Accès refusé : " + path);
            if (f.isComplete()) throw new DfsException("Fichier déjà validé : " + path);
            for (BlockInfo b : f.getBlocks()) {
                String cs = blockChecksums == null ? null : blockChecksums.get(b.getBlockId());
                if (cs == null) throw new DfsException("Empreinte manquante pour le bloc " + b.getIndex());
                if (b.getChecksum() != null && !b.getChecksum().equals(cs)) {
                    throw new DfsException("Empreinte incohérente pour le bloc " + b.getIndex());
                }
                Set<String> locs = locations.get(b.getBlockId());
                if (locs == null || locs.isEmpty()) {
                    throw new DfsException("Le bloc " + b.getIndex() + " n'est stocké sur aucun nœud");
                }
                b.setChecksum(cs);
            }
            f.setComplete(true);
            persistLocked();
        }
        Log.info(C, "commitFile %s", path);
    }

    @Override
    public FileInfo openFile(String user, String path) throws RemoteException, DfsException {
        user = requireUser(user);
        path = DfsPaths.normalize(path);
        synchronized (lock) {
            FileInfo f = files.get(path);
            if (f == null || !f.isComplete()) throw new DfsException("Fichier introuvable : " + path);
            if (!canRead(user, f)) throw new DfsException("Accès refusé : " + path);
            return toClientCopy(f, true);
        }
    }

    @Override
    public void delete(String user, String path) throws RemoteException, DfsException {
        user = requireUser(user);
        path = DfsPaths.normalize(path);
        if (path.equals(Constants.ROOT)) throw new DfsException("Impossible de supprimer la racine");
        synchronized (lock) {
            FileInfo f = files.get(path);
            if (f != null) {
                if (!f.getOwner().equals(user)) throw new DfsException("Seul le propriétaire peut supprimer " + path);
                removeFileLocked(f);
            } else if (dirs.contains(path)) {
                String prefix = path + "/";
                for (String d : dirs) if (d.startsWith(prefix)) throw new DfsException("Répertoire non vide : " + path);
                for (String p : files.keySet()) if (p.startsWith(prefix)) throw new DfsException("Répertoire non vide : " + path);
                dirs.remove(path);
            } else {
                throw new DfsException("Introuvable : " + path);
            }
            persistLocked();
        }
        Log.info(C, "delete %s (par %s)", path, user);
    }

    @Override
    public void share(String owner, String path, String targetUser) throws RemoteException, DfsException {
        changeReaders(owner, path, targetUser, true);
    }

    @Override
    public void unshare(String owner, String path, String targetUser) throws RemoteException, DfsException {
        changeReaders(owner, path, targetUser, false);
    }

    private void changeReaders(String owner, String path, String target, boolean add) throws DfsException {
        owner = requireUser(owner);
        target = requireUser(target);
        path = DfsPaths.normalize(path);
        synchronized (lock) {
            FileInfo f = files.get(path);
            if (f == null || !f.isComplete()) throw new DfsException("Fichier introuvable : " + path);
            if (!f.getOwner().equals(owner)) throw new DfsException("Seul le propriétaire peut modifier les droits");
            if (add) f.getReaders().add(target); else f.getReaders().remove(target);
            persistLocked();
        }
        Log.info(C, "%s lecture de %s pour %s (par %s)", add ? "Autorise" : "Retire", path, target, owner);
    }

    @Override
    public ClusterStatus getClusterStatus() throws RemoteException {
        synchronized (lock) {
            ClusterStatus s = new ClusterStatus();
            long now = System.currentTimeMillis();
            for (NodeState st : nodes.values()) {
                NodeInfo c = st.info.copy();
                c.setAlive(st.alive);
                c.setLastHeartbeatAgeMs(now - st.lastHeartbeat);
                s.getNodes().add(c);
            }
            int under = 0, lost = 0, nb = 0;
            long logical = 0;
            for (FileInfo f : files.values()) {
                if (!f.isComplete()) continue;
                logical += f.getSize();
                for (BlockInfo b : f.getBlocks()) {
                    nb++;
                    int have = locations.getOrDefault(b.getBlockId(), Collections.emptySet()).size();
                    if (have == 0) lost++;
                    else if (have < f.getReplication()) under++;
                }
            }
            s.setFileCount((int) files.values().stream().filter(FileInfo::isComplete).count());
            s.setBlockCount(nb);
            s.setUnderReplicatedBlocks(under);
            s.setLostBlocks(lost);
            s.setLogicalBytes(logical);
            s.setDefaultReplication(defaultReplication);
            return s;
        }
    }

    // ======================================================================================
    //  NodeRegistryService (nœuds de stockage)
    // ======================================================================================

    @Override
    public void register(NodeInfo info, List<String> storedBlockIds) throws RemoteException {
        synchronized (lock) {
            String id = info.getNodeId();
            NodeState st = nodes.get(id);
            boolean returning = st != null;
            if (st == null) {
                st = new NodeState(info.copy());
                nodes.put(id, st);
            } else {
                st.info = info.copy();
            }
            st.alive = true;
            st.lastHeartbeat = System.currentTimeMillis();
            st.reserved = 0;
            st.commands.clear();

            // Rapport de blocs : on reconstruit les emplacements de ce nœud à partir de ce qu'il détient réellement.
            for (Set<String> s : locations.values()) s.remove(id);
            int known = 0;
            for (String bid : storedBlockIds) {
                if (st.pendingDeletes.contains(bid)) {
                    st.commands.add(NodeCommand.delete(bid)); // copie d'un fichier supprimé pendant la panne
                } else if (blocks.containsKey(bid)) {
                    locations.computeIfAbsent(bid, k -> new HashSet<>()).add(id);
                    known++;
                    Map<String, Long> m = inflight.get(bid);
                    if (m != null) m.remove(id);
                }
            }
            st.pendingDeletes.clear();
            Log.info(C, "Nœud %s %senregistré (%s) : %d bloc(s) reconnu(s) sur %d", id,
                    returning ? "ré" : "", info.address(), known, storedBlockIds.size());
        }
    }

    @Override
    public List<NodeCommand> heartbeat(String nodeId, long usedBytes, long capacityBytes, int blockCount)
            throws RemoteException, DfsException {
        synchronized (lock) {
            NodeState st = nodes.get(nodeId);
            if (st == null || !st.alive) {
                // Inconnu (serveur redémarré) ou déclaré en panne : il doit renvoyer son rapport de blocs.
                throw new DfsException(Constants.ERR_UNKNOWN_NODE, "Nœud à ré-enregistrer : " + nodeId);
            }
            st.lastHeartbeat = System.currentTimeMillis();
            st.info.setUsedBytes(usedBytes);
            st.info.setCapacityBytes(capacityBytes);
            st.info.setBlockCount(blockCount);
            st.reserved = 0;
            List<NodeCommand> cmds = new ArrayList<>(st.commands);
            st.commands.clear();
            return cmds;
        }
    }

    @Override
    public void blockReceived(String nodeId, String blockId, long size, String checksum)
            throws RemoteException, DfsException {
        synchronized (lock) {
            NodeState st = nodes.get(nodeId);
            if (st == null || !st.alive) {
                throw new DfsException(Constants.ERR_UNKNOWN_NODE, "Nœud à ré-enregistrer : " + nodeId);
            }
            BlockInfo b = blocks.get(blockId);
            if (b == null) { // fichier supprimé entre-temps
                st.commands.add(NodeCommand.delete(blockId));
                return;
            }
            if (size != b.getSize()) {
                st.commands.add(NodeCommand.delete(blockId));
                throw new DfsException("Taille incohérente pour le bloc " + blockId);
            }
            if (b.getChecksum() == null) {
                b.setChecksum(checksum);
            } else if (!b.getChecksum().equals(checksum)) {
                st.commands.add(NodeCommand.delete(blockId));
                throw new DfsException("Empreinte incohérente pour le bloc " + blockId);
            }
            locations.computeIfAbsent(blockId, k -> new HashSet<>()).add(nodeId);
            Map<String, Long> m = inflight.get(blockId);
            if (m != null) {
                m.remove(nodeId);
                if (m.isEmpty()) inflight.remove(blockId);
            }
        }
    }

    // ======================================================================================
    //  Détection de pannes (appelé par HeartbeatMonitor)
    // ======================================================================================

    /** Déclare en panne les nœuds silencieux depuis plus de {@code timeoutMs}. */
    public List<String> expireNodes(long timeoutMs) {
        List<String> dead = new ArrayList<>();
        synchronized (lock) {
            long now = System.currentTimeMillis();
            for (NodeState st : nodes.values()) {
                if (st.alive && now - st.lastHeartbeat > timeoutMs) {
                    markDeadLocked(st);
                    dead.add(st.info.getNodeId());
                }
            }
        }
        return dead;
    }

    private void markDeadLocked(NodeState st) {
        String id = st.info.getNodeId();
        st.alive = false;
        st.commands.clear();
        int lostReplicas = 0;
        for (Set<String> s : locations.values()) if (s.remove(id)) lostReplicas++;
        for (Map<String, Long> m : inflight.values()) m.remove(id);
        Log.warn(C, "PANNE détectée : nœud %s (%s) – %d réplique(s) perdue(s)", id, st.info.address(), lostReplicas);
    }
}
