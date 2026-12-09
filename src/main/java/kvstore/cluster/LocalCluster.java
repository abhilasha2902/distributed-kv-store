package kvstore.cluster;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private final Map<String, Node> nodes = new LinkedHashMap<>();

    public LocalCluster(int size, QuorumConfig quorum) throws IOException {
        this.quorum = quorum;
        for (int i = 1; i <= size; i++) {
            Node n = new Node("node-" + i,
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), quorum);
            nodes.put(n.id(), n);
        }
        // Full membership: every node knows every other node.
        for (Node a : nodes.values()) {
            for (Node b : nodes.values()) {
                a.addPeer(b.id(), b.address());
            }
        }
        nodes.values().forEach(Node::start);
    }

    public Node node(String id) {
        return nodes.get(id);
    }

    public List<Node> nodes() {
        return new ArrayList<>(nodes.values());
    }

    public List<InetSocketAddress> addresses() {
        List<InetSocketAddress> list = new ArrayList<>();
        for (Node n : nodes.values()) {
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

    public QuorumConfig quorum() {
        return quorum;
    }

    @Override
    public void close() {
        nodes.values().forEach(Node::close);
    }
}
