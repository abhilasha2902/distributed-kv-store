package kvstore.client;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import kvstore.net.KvException;
import kvstore.net.PeerClient;

/**
 * Client library. Sends each request to a random node, which coordinates it. If that node
 * cannot be reached (it crashed) or cannot reach a quorum, the client tries the next node.
 * Thread-safe: one KvClient can be shared by many threads.
 */
public final class KvClient implements Closeable {

    private final List<PeerClient> nodes = new ArrayList<>();

    public KvClient(List<InetSocketAddress> addresses) {
        this(addresses, 2000);
    }

    public KvClient(List<InetSocketAddress> addresses, int timeoutMs) {
        if (addresses.isEmpty()) {
            throw new IllegalArgumentException("need at least one node address");
        }
        for (InetSocketAddress a : addresses) {
            nodes.add(new PeerClient(a, timeoutMs));
        }
    }

    public void put(String key, String value) throws KvException {
        Exception last = null;
        int start = ThreadLocalRandom.current().nextInt(nodes.size());
        for (int i = 0; i < nodes.size(); i++) {
            try {
                nodes.get((start + i) % nodes.size()).put(key, value);
                return;
            } catch (IOException | KvException e) {
                last = e; // try the next node
            }
        }
        throw new KvException("PUT failed on every node, last error: " + last);
    }

    /** Returns the value, or null if the key does not exist. */
    public String get(String key) throws KvException {
        Exception last = null;
        int start = ThreadLocalRandom.current().nextInt(nodes.size());
        for (int i = 0; i < nodes.size(); i++) {
            try {
                return nodes.get((start + i) % nodes.size()).get(key);
            } catch (IOException | KvException e) {
                last = e;
            }
        }
        throw new KvException("GET failed on every node, last error: " + last);
    }

    @Override
    public void close() {
        nodes.forEach(PeerClient::close);
    }
}
