package dfs.metadata;

import dfs.common.BlockInfo;
import dfs.common.FileInfo;
import dfs.common.Log;
import dfs.common.NodeCommand;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Auto-guérison (« self-healing ») : compare, pour chaque bloc, le nombre de répliques vivantes au
 * facteur de réplication voulu, puis ordonne aux nœuds de copier (sous-réplication) ou de supprimer
 * (sur-réplication, p. ex. après le retour d'un nœud réparé) des blocs.
 */
public class ReplicationManager {
    private static final String C = "replication";
    /** Au-delà de ce délai, une réplication demandée sans confirmation est considérée comme échouée. */
    static final long INFLIGHT_TIMEOUT_MS = 30_000;

    private final MetadataServiceImpl svc;
    private int lastLost = 0;
    private int lastUnavailable = 0;

    public ReplicationManager(MetadataServiceImpl svc) {
        this.svc = svc;
    }

    public void scan() {
        synchronized (svc.lock) {
            long now = System.currentTimeMillis();
            expireInflightLocked(now);

            int lost = 0, unavailable = 0;
            for (FileInfo f : new ArrayList<>(svc.files.values())) {
                if (!f.isComplete()) continue;
                for (BlockInfo b : f.getBlocks()) {
                    String id = b.getBlockId();
                    Set<String> locs = svc.locations.computeIfAbsent(id, k -> new HashSet<>());
                    Map<String, Long> pending = svc.inflight.getOrDefault(id, Collections.emptyMap());
                    int want = f.getReplication();
                    int have = locs.size();

                    if (have == 0) {
                        lost++;
                        continue; // plus aucune source : rien à copier (un nœud peut encore revenir)
                    }
                    if (have + pending.size() < want) {
                        Set<String> exclude = new HashSet<>(locs);
                        exclude.addAll(pending.keySet());
                        List<NodeState> targets = svc.chooseTargets(want - have - pending.size(), b.getSize(), exclude);
                        if (targets.size() < want - have - pending.size()) unavailable++;
                        for (NodeState t : targets) {
                            NodeState src = pickSource(locs);
                            if (src == null) break;
                            t.commands.add(NodeCommand.replicate(id, src.info.copy(), b.getSize(), b.getChecksum()));
                            t.reserved += b.getSize();
                            svc.inflight.computeIfAbsent(id, k -> new java.util.HashMap<>())
                                    .put(t.info.getNodeId(), now);
                            Log.info(C, "Auto-guérison : bloc %s de %s (%d/%d répliques) → copie %s → %s",
                                    shortId(id), f.getPath(), have, want, src.info.getNodeId(), t.info.getNodeId());
                        }
                    } else if (have > want) {
                        // Sur-réplication : on supprime les copies des nœuds les plus chargés.
                        List<NodeState> holders = new ArrayList<>();
                        for (String nid : locs) {
                            NodeState st = svc.nodes.get(nid);
                            if (st != null && st.alive) holders.add(st);
                        }
                        holders.sort(Comparator.comparingDouble(NodeState::load).reversed());
                        for (int i = 0; i < have - want && i < holders.size(); i++) {
                            NodeState st = holders.get(i);
                            locs.remove(st.info.getNodeId());
                            st.commands.add(NodeCommand.delete(id));
                            Log.info(C, "Sur-réplication : bloc %s de %s → suppression sur %s",
                                    shortId(id), f.getPath(), st.info.getNodeId());
                        }
                    }
                }
            }
            if (lost != lastLost) {
                if (lost > 0) Log.warn(C, "%d bloc(s) sans aucune réplique vivante (données indisponibles)", lost);
                else Log.info(C, "Plus aucun bloc perdu");
                lastLost = lost;
            }
            if (unavailable != lastUnavailable) {
                if (unavailable > 0) {
                    Log.warn(C, "%d bloc(s) ne peuvent pas atteindre le facteur de réplication : pas assez de nœuds", unavailable);
                }
                lastUnavailable = unavailable;
            }
        }
    }

    private NodeState pickSource(Set<String> locs) {
        List<NodeState> live = new ArrayList<>();
        for (String nid : locs) {
            NodeState st = svc.nodes.get(nid);
            if (st != null && st.alive) live.add(st);
        }
        if (live.isEmpty()) return null;
        return live.get((int) (Math.random() * live.size()));
    }

    private void expireInflightLocked(long now) {
        Iterator<Map.Entry<String, Map<String, Long>>> it = svc.inflight.entrySet().iterator();
        while (it.hasNext()) {
            Map<String, Long> m = it.next().getValue();
            m.values().removeIf(t -> now - t > INFLIGHT_TIMEOUT_MS);
            if (m.isEmpty()) it.remove();
        }
    }

    private static String shortId(String id) {
        return id.length() > 8 ? id.substring(0, 8) : id;
    }
}
