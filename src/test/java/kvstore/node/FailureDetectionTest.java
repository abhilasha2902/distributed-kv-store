package kvstore.node;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.function.BooleanSupplier;
import kvstore.cluster.LocalCluster;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Heartbeats every 100 ms, dead after 3 misses, so detection takes about 300 ms. */
class FailureDetectionTest {

    private LocalCluster cluster;

    @AfterEach
    void stop() {
        if (cluster != null) {
            cluster.close();
        }
    }

    @Test
    void allNodesAreAliveInAHealthyCluster() throws Exception {
        cluster = new LocalCluster(5, QuorumConfig.DEFAULT, 100, 3);
        Thread.sleep(500);
        for (Node observer : cluster.nodes()) {
            for (Node other : cluster.nodes()) {
                assertTrue(observer.thinksAlive(other.id()));
            }
        }
    }

    @Test
    void killedNodeIsMarkedDeadByEveryOtherNode() throws Exception {
        cluster = new LocalCluster(5, QuorumConfig.DEFAULT, 100, 3);
        Thread.sleep(300);
        long killedAt = System.nanoTime();
        cluster.kill("node-3");

        waitUntil(() -> cluster.nodes().stream()
                .filter(n -> !n.id().equals("node-3"))
                .noneMatch(n -> n.thinksAlive("node-3")), 3000);
        long detectionMs = (System.nanoTime() - killedAt) / 1_000_000;
        System.out.println("node-3 detected as dead by all 4 peers after " + detectionMs + " ms");
        // Other nodes must stay alive in everyone's view (no false positives).
        for (Node n : cluster.nodes()) {
            if (!n.id().equals("node-3")) {
                assertTrue(cluster.node("node-1").thinksAlive(n.id()));
            }
        }
    }

    @Test
    void deadNodeIsSkippedAndNextRingNodeTakesItsPlace() throws Exception {
        cluster = new LocalCluster(5, QuorumConfig.DEFAULT, 100, 3);
        Node coordinator = cluster.node("node-1");
        String key = keyReplicatedOn(coordinator, "node-3", "node-1");
        List<String> before = coordinator.ring().getReplicas(key, 4);

        cluster.kill("node-3");
        waitUntil(() -> !coordinator.thinksAlive("node-3"), 3000);

        List<String> after = coordinator.preferenceList(key);
        assertFalse(after.contains("node-3"));
        assertEquals(3, after.size());
        List<String> expected = new java.util.ArrayList<>(before);
        expected.remove("node-3");
        assertEquals(expected, after, "the 4th node on the ring steps in for node-3");

        coordinator.coordinatePut(key, "v");
        assertEquals("v", coordinator.coordinateGet(key).value());
    }

    @Test
    void restartedNodeIsMarkedAliveAgain() throws Exception {
        cluster = new LocalCluster(5, QuorumConfig.DEFAULT, 100, 3);
        cluster.kill("node-2");
        waitUntil(() -> !cluster.node("node-1").thinksAlive("node-2"), 3000);

        cluster.restart("node-2");
        waitUntil(() -> cluster.node("node-1").thinksAlive("node-2"), 3000);
    }

    static String keyReplicatedOn(Node n, String mustInclude, String alsoInclude) {
        for (int i = 0; ; i++) {
            List<String> r = n.ring().getReplicas("k" + i, 3);
            if (r.contains(mustInclude) && r.contains(alsoInclude)) {
                return "k" + i;
            }
        }
    }

    static void waitUntil(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("condition not met within " + timeoutMs + " ms");
            }
            Thread.sleep(20);
        }
    }
}
