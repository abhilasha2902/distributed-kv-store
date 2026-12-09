package kvstore;

import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.Map;
import kvstore.node.Node;
import kvstore.node.QuorumConfig;

/**
 * Runs one node as its own process.
 *
 * <pre>
 * java -cp target/classes kvstore.NodeMain node-1 \
 *      node-1=127.0.0.1:7001,node-2=127.0.0.1:7002,node-3=127.0.0.1:7003
 * </pre>
 * The second argument is the full cluster membership (including this node).
 */
public final class NodeMain {

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("usage: NodeMain <nodeId> <id=host:port,id=host:port,...>");
            System.exit(2);
        }
        String myId = args[0];
        Map<String, InetSocketAddress> members = parseMembers(args[1]);
        InetSocketAddress me = members.get(myId);
        if (me == null) {
            throw new IllegalArgumentException(myId + " is not in the member list");
        }
        Node node = new Node(myId, me, QuorumConfig.DEFAULT);
        members.forEach(node::addPeer);
        node.enableFailureDetection(1000, 3); // ping every 1 s, dead after 3 misses
        node.start();
        System.out.println(myId + " listening on " + me + " with " + members.size() + " members");
        Runtime.getRuntime().addShutdownHook(new Thread(node::close));
        Thread.currentThread().join(); // run until killed
    }

    static Map<String, InetSocketAddress> parseMembers(String spec) {
        Map<String, InetSocketAddress> members = new LinkedHashMap<>();
        for (String part : spec.split(",")) {
            String[] idAndAddr = part.trim().split("=");
            members.put(idAndAddr[0], parseAddress(idAndAddr[1]));
        }
        return members;
    }

    static InetSocketAddress parseAddress(String hostPort) {
        int colon = hostPort.lastIndexOf(':');
        return new InetSocketAddress(hostPort.substring(0, colon),
                Integer.parseInt(hostPort.substring(colon + 1)));
    }
}
