package kvstore.cluster;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import kvstore.client.KvClient;
import kvstore.node.Node;
import kvstore.node.QuorumConfig;

/**
 * Starts several nodes inside one JVM, each on its own TCP port on localhost. They still talk
 * to each other over real sockets, exactly as separate processes would. Used by the tests
 * and the benchmark.
 */
public final class LocalCluster implements Closeable {

    private final QuorumConfig quorum;
    private final int heartbeatMs;
    private final int maxMisses;
    private final Map<String, Node> nodes = new ConcurrentHashMap<>();
    private final List<String> order = new ArrayList<>();

    /** A cluster without failure detection. */
    public LocalCluster(int size, QuorumConfig quorum) throws IOException {
        this(size, quorum, 0, 0);
    }

    /**
     * @param heartbeatMs heartbeat interval; 0 disables failure detection
     * @param maxMisses   missed heartbeats before a node is marked dead
     */
    public LocalCluster(int size, QuorumConfig quorum, int heartbeatMs, int maxMisses)
            throws IOException {
        this.quorum = quorum;
        this.heartbeatMs = heartbeatMs;
        this.maxMisses = maxMisses;
        List<Node> created = new ArrayList<>();
        for (int i = 1; i <= size; i++) {
            Node n = newNode("node-" + i, 0);
            created.add(n);
        }
        // Full membership: every node knows every other node.
        for (Node a : created) {
            for (Node b : created) {
                a.addPeer(b.id(), b.address());
            }
        }
        for (Node n : created) {
            register(n);
            if (heartbeatMs > 0) {
                n.enableFailureDetection(heartbeatMs, maxMisses);
            }
            n.start();
        }
    }

    private Node newNode(String id, int port) throws IOException {
        return new Node(id, new InetSocketAddress(InetAddress.getLoopbackAddress(), port), quorum);
    }

    private synchronized void register(Node n) {
        if (nodes.put(n.id(), n) == null) {
            order.add(n.id());
        }
    }

    public Node node(String id) {
        return nodes.get(id);
    }

    public synchronized List<Node> nodes() {
        List<Node> list = new ArrayList<>();
        for (String id : order) {
            list.add(nodes.get(id));
        }
        return list;
    }

    public List<InetSocketAddress> addresses() {
        List<InetSocketAddress> list = new ArrayList<>();
        for (Node n : nodes()) {
            list.add(n.address());
        }
        return list;
    }

    public KvClient client() {
        return new KvClient(addresses());
    }

    /** Simulates a crash: the node stops answering and closes all its connections. */
    public void kill(String id) {
        nodes.get(id).close();
    }

    /** Starts a fresh (empty) node with the same id and port as a killed one. */
    public Node restart(String id) throws IOException {
        Node old = nodes.get(id);
        Node n = newNode(id, old.address().getPort());
        for (Node other : nodes()) {
            n.addPeer(other.id(), other.address());
        }
        register(n);
        if (heartbeatMs > 0) {
            n.enableFailureDetection(heartbeatMs, maxMisses);
        }
        n.start();
        return n;
    }

    /**
     * Adds a new node to a running cluster: the new node learns the membership, every existing
     * node adds it to its ring, then each existing node hands over the keys the new node now
     * owns. Returns the number of keys handed over.
     */
    public int join(String newId) throws IOException {
        List<Node> existing = nodes();
        Node n = newNode(newId, 0);
        for (Node other : existing) {
            n.addPeer(other.id(), other.address());
        }
        if (heartbeatMs > 0) {
            n.enableFailureDetection(heartbeatMs, maxMisses);
        }
        n.start();
        register(n);
        for (Node other : existing) {
            other.addPeer(newId, n.address());
        }
        int moved = 0;
        for (Node other : existing) {
            if (other.isRunning()) {
                moved += other.handOffKeysTo(newId);
            }
        }
        return moved;
    }

    public QuorumConfig quorum() {
        return quorum;
    }

    @Override
    public void close() {
        nodes().forEach(Node::close);
    }
}
