package kvstore.node;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import kvstore.client.KvClient;
import kvstore.cluster.LocalCluster;
import kvstore.net.KvException;
import kvstore.storage.VersionedValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Runs a real 5-node cluster over localhost TCP with N=3, R=2, W=2. */
class ReplicationQuorumTest {

    private LocalCluster cluster;
    private KvClient client;

    private void start(QuorumConfig q) throws Exception {
        cluster = new LocalCluster(5, q);
        client = cluster.client();
    }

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
    void putThenGetFromEveryCoordinator() throws Exception {
        start(QuorumConfig.DEFAULT);
        cluster.node("node-1").coordinatePut("color", "blue");
        for (Node n : cluster.nodes()) {
            assertEquals("blue", n.coordinateGet("color").value(), "read via " + n.id());
        }
    }

    @Test
    void missingKeyReturnsNull() throws Exception {
        start(QuorumConfig.DEFAULT);
        assertNull(client.get("does-not-exist"));
    }

    @Test
    void eachKeyIsStoredOnExactlyItsThreeRingReplicas() throws Exception {
        start(QuorumConfig.DEFAULT);
        for (int i = 0; i < 500; i++) {
            client.put("key-" + i, "value-" + i);
        }
        // W=2 means the PUT returns after 2 acks; the 3rd copy may land a moment later.
        Thread.sleep(200);

        for (int i = 0; i < 500; i++) {
            String key = "key-" + i;
            List<String> expected = cluster.node("node-1").ring().getReplicas(key, 3);
            Set<String> holders = new HashSet<>();
            for (Node n : cluster.nodes()) {
                if (n.store().get(key) != null) {
                    holders.add(n.id());
                }
            }
            assertEquals(new HashSet<>(expected), holders, key);
        }
    }

    @Test
    void overwriteReturnsLatestValue() throws Exception {
        start(QuorumConfig.DEFAULT);
        for (int i = 0; i < 50; i++) {
            client.put("counter", "v" + i); // each PUT goes to a random coordinator
        }
        assertEquals("v49", client.get("counter"));
    }

    @Test
    void readQuorumOverlapsWriteQuorumSoStaleReplicaIsOutvoted() throws Exception {
        start(QuorumConfig.DEFAULT);
        String key = "user:42";
        List<String> replicas = cluster.node("node-1").ring().getReplicas(key, 3);

        // For each choice of "stale" replica: give it v1 and the other two v2 (as if the
        // v2 write reached only W=2 replicas). Any 2 replicas a read picks include at least one
        // with v2, because R + W = 4 > N = 3. So every read must return v2.
        for (String stale : replicas) {
            long t = System.currentTimeMillis() * 1000;
            for (String r : replicas) {
                cluster.node(r).store().remove(key);
                VersionedValue v = r.equals(stale)
                        ? new VersionedValue("v1", t, "test")
                        : new VersionedValue("v2", t + 1, "test");
                cluster.node(r).store().put(key, v);
            }
            for (int i = 0; i < 20; i++) {
                assertEquals("v2", client.get(key), "stale replica " + stale);
            }
        }
    }

    @Test
    void readRepairFixesStaleReplica() throws Exception {
        // R=3 makes the read wait for all replicas, so the stale one is always seen and repaired.
        start(new QuorumConfig(3, 3, 2, 1000));
        String key = "profile";
        client.put(key, "old");
        Thread.sleep(100);
        List<String> replicas = cluster.node("node-1").ring().getReplicas(key, 3);
        String stale = replicas.get(2);
        VersionedValue newer = new VersionedValue("new", Long.MAX_VALUE / 2, "test");
        cluster.node(replicas.get(0)).store().put(key, newer);
        cluster.node(replicas.get(1)).store().put(key, newer);

        assertEquals("new", client.get(key));
        long deadline = System.currentTimeMillis() + 2000;
        while (!"new".equals(cluster.node(stale).store().get(key).value())
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertEquals("new", cluster.node(stale).store().get(key).value());
    }

    @Test
    void writesAndReadsSucceedWithOneReplicaDown() throws Exception {
        // No failure detector here: the coordinator still sends to the dead replica, the call
        // fails, and the 2 live replicas are enough for W=2 and R=2.
        start(QuorumConfig.DEFAULT);
        String key = "order:7";
        List<String> replicas = cluster.node("node-1").ring().getReplicas(key, 3);
        cluster.kill(replicas.get(0));
        Node coordinator = cluster.node(replicas.get(1));

        coordinator.coordinatePut(key, "shipped");
        assertEquals("shipped", coordinator.coordinateGet(key).value());
    }

    @Test
    void writeFailsWhenTwoOfThreeReplicasAreDown() throws Exception {
        start(QuorumConfig.DEFAULT);
        String key = "order:8";
        List<String> replicas = cluster.node("node-1").ring().getReplicas(key, 3);
        cluster.kill(replicas.get(0));
        cluster.kill(replicas.get(1));
        Node coordinator = cluster.node(replicas.get(2));

        KvException e = assertThrows(KvException.class, () -> coordinator.coordinatePut(key, "x"));
        assertTrue(e.getMessage().contains("quorum not reached"), e.getMessage());
    }

    @Test
    void timestampsFromOneCoordinatorAlwaysIncrease() throws Exception {
        start(QuorumConfig.DEFAULT);
        Node n = cluster.node("node-1");
        long prev = 0;
        for (int i = 0; i < 100_000; i++) {
            long t = n.nextTimestamp();
            assertTrue(t > prev);
            prev = t;
        }
    }

    @Test
    void manyConcurrentClientsAllSeeTheirOwnWrites() throws Exception {
        start(QuorumConfig.DEFAULT);
        int threads = 8;
        Thread[] ts = new Thread[threads];
        Throwable[] error = new Throwable[1];
        for (int t = 0; t < threads; t++) {
            int id = t;
            ts[t] = new Thread(() -> {
                try {
                    for (int i = 0; i < 200; i++) {
                        String key = "t" + id + "-k" + i;
                        client.put(key, "v" + i);
                        assertEquals("v" + i, client.get(key));
                    }
                } catch (Throwable e) {
                    error[0] = e;
                }
            });
            ts[t].start();
        }
        for (Thread t : ts) {
            t.join();
        }
        if (error[0] != null) {
            throw new AssertionError(error[0]);
        }
    }
}
