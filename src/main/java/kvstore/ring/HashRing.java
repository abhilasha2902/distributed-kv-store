package kvstore.ring;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Consistent hash ring with virtual nodes.
 *
 * <p>Every physical node is placed on the ring {@code virtualNodes} times, at the hash of
 * "nodeId#0", "nodeId#1", ... A key is owned by the first virtual node found walking
 * clockwise from the key's hash. The replicas of a key are the first {@code n} DISTINCT
 * physical nodes found on that clockwise walk.
 *
 * <p>Why virtual nodes: with one point per node the arcs between nodes are very uneven, so
 * one node can own far more than 1/N of the keys. With ~100 points per node the arcs average
 * out and each node owns close to 1/N.
 *
 * <p>Thread safety: methods are synchronized. Lookups are cheap (O(log V) for the TreeMap
 * search plus a short walk), and membership changes are rare, so a simple lock is enough.
 */
public final class HashRing {

    public static final int DEFAULT_VIRTUAL_NODES = 100;

    private final int virtualNodes;
    private final TreeMap<Long, String> ring = new TreeMap<>();
    private final Set<String> nodes = new LinkedHashSet<>();

    public HashRing() {
        this(DEFAULT_VIRTUAL_NODES);
    }

    public HashRing(int virtualNodes) {
        if (virtualNodes < 1) {
            throw new IllegalArgumentException("virtualNodes must be >= 1");
        }
        this.virtualNodes = virtualNodes;
    }

    /** Adds a physical node (and its virtual nodes). Adding an existing node is a no-op. */
    public synchronized void addNode(String nodeId) {
        if (!nodes.add(nodeId)) {
            return;
        }
        for (int i = 0; i < virtualNodes; i++) {
            long h = hash(nodeId + "#" + i);
            // A collision between two 64-bit hashes is astronomically unlikely, but if it ever
            // happened we keep the existing owner so the ring stays deterministic.
            ring.putIfAbsent(h, nodeId);
        }
    }

    /** Removes a physical node and all of its virtual nodes. */
    public synchronized void removeNode(String nodeId) {
        if (!nodes.remove(nodeId)) {
            return;
        }
        ring.values().removeIf(nodeId::equals);
    }

    public synchronized Set<String> getNodes() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(nodes));
    }

    public synchronized int size() {
        return nodes.size();
    }

    /** The node that owns this key: the first virtual node clockwise from hash(key). */
    public synchronized String getPrimary(String key) {
        if (ring.isEmpty()) {
            throw new IllegalStateException("ring is empty");
        }
        Map.Entry<Long, String> e = ring.ceilingEntry(hash(key));
        if (e == null) {
            e = ring.firstEntry(); // wrap around: the ring is a circle
        }
        return e.getValue();
    }

    /** The first {@code n} distinct physical nodes clockwise from hash(key). */
    public List<String> getReplicas(String key, int n) {
        return getReplicas(key, n, node -> true);
    }

    /**
     * The first {@code n} distinct physical nodes clockwise from hash(key) that pass
     * {@code include}. The cluster passes "is this node alive?" here, so a dead node is
     * skipped and the next node on the ring takes its place.
     *
     * <p>Returns fewer than {@code n} nodes if not enough nodes pass the filter.
     */
    public synchronized List<String> getReplicas(String key, int n, Predicate<String> include) {
        List<String> result = new ArrayList<>(n);
        if (ring.isEmpty() || n <= 0) {
            return result;
        }
        long h = hash(key);
        // Walk clockwise: first the part of the ring at or after h, then wrap to the start.
        SortedMap<Long, String> tail = ring.tailMap(h);
        SortedMap<Long, String> head = ring.headMap(h);
        for (SortedMap<Long, String> part : List.of(tail, head)) {
            for (String node : part.values()) {
                if (!result.contains(node) && include.test(node)) {
                    result.add(node);
                    if (result.size() == n) {
                        return result;
                    }
                }
            }
        }
        return result;
    }

    /**
     * 64-bit position on the ring: the first 8 bytes of MD5(s).
     * MD5 is not used for security here, only because it spreads values uniformly and is
     * available in every JDK. (Cassandra uses Murmur3 for the same purpose.)
     */
    static long hash(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            long h = 0;
            for (int i = 0; i < 8; i++) {
                h = (h << 8) | (d[i] & 0xFFL);
            }
            return h;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 not available", e);
        }
    }
}
