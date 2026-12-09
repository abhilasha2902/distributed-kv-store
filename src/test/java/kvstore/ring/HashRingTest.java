package kvstore.ring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HashRingTest {

    private static final int KEYS = 100_000;

    private static HashRing ringOf(int nodes, int vnodes) {
        HashRing ring = new HashRing(vnodes);
        for (int i = 1; i <= nodes; i++) {
            ring.addNode("node-" + i);
        }
        return ring;
    }

    // ---------- lookup ----------

    @Test
    void emptyRingThrowsOnLookup() {
        assertThrows(IllegalStateException.class, () -> new HashRing().getPrimary("k"));
        assertTrue(new HashRing().getReplicas("k", 3).isEmpty());
    }

    @Test
    void lookupIsDeterministic() {
        HashRing a = ringOf(5, 100);
        HashRing b = ringOf(5, 100);
        for (int i = 0; i < 1000; i++) {
            assertEquals(a.getPrimary("key-" + i), b.getPrimary("key-" + i));
        }
    }

    @Test
    void singleNodeOwnsEverything() {
        HashRing ring = ringOf(1, 100);
        for (int i = 0; i < 1000; i++) {
            assertEquals("node-1", ring.getPrimary("key-" + i));
        }
    }

    @Test
    void keyPastTheLastPointWrapsToTheFirstPoint() {
        HashRing ring = ringOf(3, 5);
        // Find a key whose hash is larger than every point on the ring.
        // Its owner must be the node at the smallest point (the ring is a circle).
        String first = null;
        long maxPoint = Long.MIN_VALUE;
        long minPoint = Long.MAX_VALUE;
        for (String node : ring.getNodes()) {
            for (int i = 0; i < 5; i++) {
                long h = HashRing.hash(node + "#" + i);
                if (h > maxPoint) {
                    maxPoint = h;
                }
                if (h < minPoint) {
                    minPoint = h;
                    first = node;
                }
            }
        }
        String wrappingKey = null;
        for (int i = 0; wrappingKey == null; i++) {
            if (HashRing.hash("k" + i) > maxPoint) {
                wrappingKey = "k" + i;
            }
        }
        assertEquals(first, ring.getPrimary(wrappingKey));
    }

    @Test
    void virtualNodesSpreadKeysEvenly() {
        int n = 5;
        Map<String, Integer> counts = countPrimaries(ringOf(n, 100));
        double fair = (double) KEYS / n;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            double ratio = e.getValue() / fair;
            assertTrue(ratio > 0.75 && ratio < 1.25,
                    e.getKey() + " owns " + e.getValue() + " keys, fair share is " + fair);
        }
    }

    @Test
    void virtualNodesBalanceBetterThanOnePointPerNode() {
        double spreadWithOne = spread(countPrimaries(ringOf(5, 1)));
        double spreadWithHundred = spread(countPrimaries(ringOf(5, 100)));
        assertTrue(spreadWithHundred < spreadWithOne,
                "max/min load with 100 vnodes (" + spreadWithHundred
                        + ") should beat 1 vnode (" + spreadWithOne + ")");
    }

    // ---------- replica selection ----------

    @Test
    void replicasAreDistinctAndStartWithPrimary() {
        HashRing ring = ringOf(5, 100);
        for (int i = 0; i < 10_000; i++) {
            String key = "key-" + i;
            List<String> replicas = ring.getReplicas(key, 3);
            assertEquals(3, replicas.size());
            assertEquals(3, new HashSet<>(replicas).size(), "replicas must be distinct nodes");
            assertEquals(ring.getPrimary(key), replicas.get(0));
        }
    }

    @Test
    void askingForMoreReplicasThanNodesReturnsEveryNode() {
        HashRing ring = ringOf(2, 100);
        assertEquals(2, ring.getReplicas("k", 3).size());
    }

    @Test
    void replicasSkipFilteredOutNodeAndUseTheNextOne() {
        HashRing ring = ringOf(5, 100);
        for (int i = 0; i < 2_000; i++) {
            String key = "key-" + i;
            List<String> normal = ring.getReplicas(key, 4);
            String dead = normal.get(1);
            List<String> withoutDead = ring.getReplicas(key, 3, node -> !node.equals(dead));
            // Same walk, with the dead node skipped: the 4th node steps in.
            assertEquals(List.of(normal.get(0), normal.get(2), normal.get(3)), withoutDead);
            assertFalse(withoutDead.contains(dead));
        }
    }

    @Test
    void eachNodeHoldsAboutItsShareOfReplicas() {
        HashRing ring = ringOf(5, 100);
        Map<String, Integer> copies = new HashMap<>();
        for (int i = 0; i < KEYS; i++) {
            for (String node : ring.getReplicas("key-" + i, 3)) {
                copies.merge(node, 1, Integer::sum);
            }
        }
        double fair = KEYS * 3.0 / 5;
        copies.forEach((node, c) -> assertTrue(Math.abs(c / fair - 1) < 0.2,
                node + " holds " + c + " copies, fair share " + fair));
    }

    // ---------- node add / remove ----------

    @Test
    void addingANodeMovesOnlyAboutOneNthOfKeysAndOnlyToTheNewNode() {
        HashRing ring = ringOf(5, 100);
        Map<String, String> before = primaries(ring);

        ring.addNode("node-6");
        int moved = 0;
        for (int i = 0; i < KEYS; i++) {
            String key = "key-" + i;
            String now = ring.getPrimary(key);
            if (!now.equals(before.get(key))) {
                moved++;
                assertEquals("node-6", now, "a key may only move to the new node");
            }
        }
        double fraction = (double) moved / KEYS;
        // Ideal is 1/6 = 0.167. hash(key) % N would move about 5/6 of keys instead.
        assertTrue(fraction > 0.12 && fraction < 0.22, "moved fraction " + fraction);
    }

    @Test
    void removingANodeMovesOnlyThatNodesKeys() {
        HashRing ring = ringOf(5, 100);
        Map<String, String> before = primaries(ring);

        ring.removeNode("node-3");
        assertEquals(4, ring.size());
        for (int i = 0; i < KEYS; i++) {
            String key = "key-" + i;
            String was = before.get(key);
            String now = ring.getPrimary(key);
            if (!was.equals("node-3")) {
                assertEquals(was, now, "keys of surviving nodes must not move");
            } else {
                assertFalse(now.equals("node-3"));
            }
        }
    }

    @Test
    void addThenRemoveRestoresOriginalPlacement() {
        HashRing ring = ringOf(5, 100);
        Map<String, String> before = primaries(ring);
        ring.addNode("node-6");
        ring.removeNode("node-6");
        assertEquals(before, primaries(ring));
    }

    @Test
    void addingExistingNodeIsNoOp() {
        HashRing ring = ringOf(3, 100);
        Map<String, String> before = primaries(ring);
        ring.addNode("node-1");
        assertEquals(3, ring.size());
        assertEquals(before, primaries(ring));
    }

    // ---------- helpers ----------

    private static Map<String, String> primaries(HashRing ring) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < KEYS; i++) {
            m.put("key-" + i, ring.getPrimary("key-" + i));
        }
        return m;
    }

    private static Map<String, Integer> countPrimaries(HashRing ring) {
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < KEYS; i++) {
            counts.merge(ring.getPrimary("key-" + i), 1, Integer::sum);
        }
        return counts;
    }

    private static double spread(Map<String, Integer> counts) {
        int max = counts.values().stream().max(Integer::compare).orElse(0);
        int min = counts.values().stream().min(Integer::compare).orElse(0);
        return min == 0 ? Double.MAX_VALUE : (double) max / min;
    }
}
