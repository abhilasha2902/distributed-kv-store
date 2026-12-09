package kvstore;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import kvstore.client.KvClient;

/**
 * Command-line client.
 *
 * <pre>
 * java -cp target/classes kvstore.Cli 127.0.0.1:7001,127.0.0.1:7002 put color blue
 * java -cp target/classes kvstore.Cli 127.0.0.1:7001,127.0.0.1:7002 get color
 * </pre>
 */
public final class Cli {

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("usage: Cli <host:port,...> get <key> | put <key> <value>");
            System.exit(2);
        }
        List<InetSocketAddress> nodes = new ArrayList<>();
        for (String a : args[0].split(",")) {
            nodes.add(NodeMain.parseAddress(a.trim()));
        }
        try (KvClient client = new KvClient(nodes)) {
            switch (args[1]) {
                case "get": {
                    String v = client.get(args[2]);
                    System.out.println(v == null ? "(not found)" : v);
                    break;
                }
                case "put":
                    client.put(args[2], args[3]);
                    System.out.println("OK");
                    break;
                default:
                    System.err.println("unknown command " + args[1]);
                    System.exit(2);
            }
        }
    }
}
