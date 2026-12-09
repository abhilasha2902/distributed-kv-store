package kvstore.node;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kvstore.client.KvClient;
import kvstore.cluster.LocalCluster;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A 6th node joins a loaded 5-node cluster and must take over only its share of the data. */
class NodeJoinTest {

    private static final int KEYS = 10_000;

    private LocalCluster cluster;
    private KvClient client;

    @AfterEach
    void stop() {
        if (client != null) {
            client.close();
        }
        if (cluster != null) {
            cluster.close();
        }
    }

    @Test
    void joiningNodeTakesOverOnlyItsShareOfKeys() throws Exception {
        cluster = new LocalCluster(5, QuorumConfig.DEFAULT);
        client = cluster.client();
        for (int i = 0; i < KEYS; i++) {
            client.put("key-" + i, "value-" + i);
        }
        Thread.sleep(300); // let the 3rd (un-awaited) copy of each write land

        Map<String, Set<String>> before = new HashMap<>();
        int copiesBefore = 0;
        for (Node n : cluster.nodes()) {
            before.put(n.id(), new HashSet<>(n.store().entries().keySet()));
            copiesBefore += n.store().size();
        }
        assertEquals(KEYS * 3, copiesBefore, "every key on exactly 3 nodes before the join");

        int moved = cluster.join("node-6");
        Node newNode = cluster.node("node-6");

        // 1. The new node got about 1/6 of all copies: its fair share in a 6-node cluster.
        double share = (double) newNode.store().size() / (KEYS * 3);
        System.out.printf("node-6 joined: %d of %d key copies moved (%.1f%%, fair share 1/6 = 16.7%%)%n",
                moved, KEYS * 3, 100.0 * moved / (KEYS * 3));
        assertEquals(moved, newNode.store().size());
        assertTrue(share > 0.12 && share < 0.22, "share " + share);

        // 2. Nothing moved between old nodes: each old node only lost keys, and only to node-6.
        int copiesAfter = newNode.store().size();
        for (Node n : cluster.nodes()) {
            if (n.id().equals("node-6")) {
                continue;
            }
            Set<String> now = n.store().entries().keySet();
            assertTrue(before.get(n.id()).containsAll(now), n.id() + " gained keys");
            for (String lost : difference(before.get(n.id()), now)) {
                assertTrue(newNode.store().get(lost) != null, lost + " was lost, not moved");
            }
            copiesAfter += now.size();
        }

        // 3. Still exactly 3 copies per key, on the replicas the NEW ring says.
        assertEquals(KEYS * 3, copiesAfter);
        for (int i = 0; i < KEYS; i += 37) {
            String key = "key-" + i;
            List<String> owners = newNode.ring().getReplicas(key, 3);
            for (String owner : owners) {
                assertTrue(cluster.node(owner).store().get(key) != null, key + " missing on " + owner);
            }
        }

        // 4. All data is still readable through the cluster.
        try (KvClient c = cluster.client()) {
            for (int i = 0; i < KEYS; i += 7) {
                assertEquals("value-" + i, c.get("key-" + i));
            }
        }
    }

    private static Set<String> difference(Set<String> a, Set<String> b) {
        Set<String> d = new HashSet<>(a);
        d.removeAll(b);
        return d;
    }
}
