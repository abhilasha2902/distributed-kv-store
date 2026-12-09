package kvstore.node;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import kvstore.net.Connection;
import kvstore.net.KvException;
import kvstore.net.PeerClient;
import kvstore.net.Protocol;
import kvstore.ring.HashRing;
import kvstore.storage.LocalStore;
import kvstore.storage.VersionedValue;

/**
 * One storage node. Every node is identical (no leader): it stores its share of the data AND
 * can act as the coordinator for any client request.
 *
 * <p>Request flow for a client PUT sent to this node:
 * <ol>
 *   <li>stamp the value with a timestamp (last-write-wins version)</li>
 *   <li>look up the key's N replicas on the hash ring</li>
 *   <li>send the write to all N replicas in parallel (one of them may be this node)</li>
 *   <li>reply OK as soon as W replicas have acked; fail if that becomes impossible</li>
 * </ol>
 * A GET does the same with R replies and returns the newest version among them.
 */
public final class Node implements Closeable {

    private final String id;
    private final QuorumConfig quorum;
    private final ServerSocket server;
    private final HashRing ring = new HashRing();
    private final LocalStore store = new LocalStore();
    private final Map<String, PeerClient> peers = new ConcurrentHashMap<>();
    private final Set<Socket> openSockets = ConcurrentHashMap.newKeySet();
    private final ExecutorService connectionThreads = Executors.newCachedThreadPool(daemon("conn"));
    private final ExecutorService fanOutThreads = Executors.newCachedThreadPool(daemon("fanout"));
    private final AtomicLong lastTimestamp = new AtomicLong();

    /** Which nodes the coordinator believes are alive. Stage 3 plugs the failure detector in here. */
    private volatile Predicate<String> liveness = node -> true;
    private volatile FailureDetector failureDetector;
    private volatile boolean running;

    /** Binds the server socket immediately. Port 0 picks a free port (used by tests). */
    public Node(String id, InetSocketAddress bindAddress, QuorumConfig quorum) throws IOException {
        this.id = id;
        this.quorum = quorum;
        this.server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(bindAddress);
        ring.addNode(id);
    }

    public String id() {
        return id;
    }

    public InetSocketAddress address() {
        return new InetSocketAddress(server.getInetAddress(), server.getLocalPort());
    }

    public HashRing ring() {
        return ring;
    }

    public LocalStore store() {
        return store;
    }

    public QuorumConfig quorum() {
        return quorum;
    }

    Map<String, PeerClient> peers() {
        return peers;
    }

    /**
     * Starts heartbeating every peer (now and any added later). From then on the coordinator
     * skips nodes the detector has marked dead.
     */
    public synchronized void enableFailureDetection(int intervalMs, int maxMisses) {
        if (failureDetector != null) {
            return;
        }
        FailureDetector fd = new FailureDetector(id, intervalMs, maxMisses);
        peers.forEach((peerId, client) -> fd.watch(peerId, client.address()));
        failureDetector = fd;
        liveness = fd::isAlive;
    }

    /** What this node's failure detector currently believes (always true without one). */
    public boolean thinksAlive(String nodeId) {
        return nodeId.equals(id) || liveness.test(nodeId);
    }

    // ---------------------------------------------------------------- membership

    /** Tells this node that another node exists. Its virtual nodes go onto our ring. */
    public void addPeer(String peerId, InetSocketAddress address) {
        if (peerId.equals(id)) {
            return;
        }
        PeerClient old = peers.put(peerId, new PeerClient(address, quorum.timeoutMs()));
        if (old != null) {
            old.close();
        }
        FailureDetector fd = failureDetector;
        if (fd != null) {
            fd.watch(peerId, address);
        }
        ring.addNode(peerId);
    }

    public void removePeer(String peerId) {
        FailureDetector fd = failureDetector;
        if (fd != null) {
            fd.unwatch(peerId);
        }
        ring.removeNode(peerId);
        PeerClient old = peers.remove(peerId);
        if (old != null) {
            old.close();
        }
    }

    /** Where this coordinator sends a key: the first N live distinct nodes on the ring. */
    public List<String> preferenceList(String key) {
        Predicate<String> alive = liveness;
        return ring.getReplicas(key, quorum.replicas(), node -> node.equals(id) || alive.test(node));
    }

    /**
     * Called on every existing node after {@code newNodeId} has joined the ring.
     *
     * <p>When a node joins, it lands inside some keys' replica lists, and for each such key
     * exactly one old replica falls off the end of the list (the list is still 3 long). That
     * old replica is the one that hands the key over: it sends its copy to the new node and
     * then deletes it locally. Keys whose replica list did not change are not touched, so the
     * new node receives only its own share of the data.
     *
     * @return how many keys this node handed over
     */
    public int handOffKeysTo(String newNodeId) {
        int moved = 0;
        for (Map.Entry<String, VersionedValue> e : store.entries().entrySet()) {
            String key = e.getKey();
            List<String> owners = ring.getReplicas(key, quorum.replicas());
            if (owners.contains(newNodeId) && !owners.contains(id)) {
                try {
                    peer(newNodeId).replicaPut(key, e.getValue());
                    // Conditional delete: if a newer write reached us meanwhile, keep it.
                    store.remove(key, e.getValue());
                    moved++;
                } catch (IOException ex) {
                    // Keep our copy; a later read repair or retry can still move it.
                }
            }
        }
        return moved;
    }

    // ---------------------------------------------------------------- server

    public void start() {
        running = true;
        Thread acceptor = new Thread(this::acceptLoop, id + "-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = server.accept();
                openSockets.add(s);
                try {
                    connectionThreads.execute(() -> serve(s));
                } catch (RejectedExecutionException shuttingDown) {
                    s.close();
                }
            } catch (IOException e) {
                if (running) {
                    System.err.println(id + ": accept failed: " + e);
                }
            }
        }
    }

    /** Handles requests on one connection until the other side closes it. */
    private void serve(Socket socket) {
        try (Connection c = new Connection(socket)) {
            while (running) {
                byte op;
                try {
                    op = c.in.readByte();
                } catch (EOFException | SocketException closed) {
                    return;
                }
                handle(op, c);
                c.out.flush();
            }
        } catch (IOException e) {
            // connection broke; the client will see an error and retry elsewhere
        } finally {
            openSockets.remove(socket);
        }
    }

    private void handle(byte op, Connection c) throws IOException {
        switch (op) {
            case Protocol.PING:
                c.out.writeByte(Protocol.OK);
                break;
            case Protocol.REPLICA_PUT: {
                String key = c.in.readUTF();
                VersionedValue v = new VersionedValue(c.in.readUTF(), c.in.readLong(), c.in.readUTF());
                store.put(key, v);
                c.out.writeByte(Protocol.OK);
                break;
            }
            case Protocol.REPLICA_GET: {
                VersionedValue v = store.get(c.in.readUTF());
                if (v == null) {
                    c.out.writeByte(Protocol.NOT_FOUND);
                } else {
                    c.out.writeByte(Protocol.OK);
                    c.out.writeUTF(v.value());
                    c.out.writeLong(v.timestamp());
                    c.out.writeUTF(v.writerId());
                }
                break;
            }
            case Protocol.PUT: {
                String key = c.in.readUTF();
                String value = c.in.readUTF();
                try {
                    long ts = coordinatePut(key, value);
                    c.out.writeByte(Protocol.OK);
                    c.out.writeLong(ts);
                } catch (KvException e) {
                    c.out.writeByte(Protocol.ERROR);
                    c.out.writeUTF(e.getMessage());
                }
                break;
            }
            case Protocol.GET: {
                String key = c.in.readUTF();
                try {
                    VersionedValue v = coordinateGet(key);
                    if (v == null) {
                        c.out.writeByte(Protocol.NOT_FOUND);
                    } else {
                        c.out.writeByte(Protocol.OK);
                        c.out.writeUTF(v.value());
                        c.out.writeLong(v.timestamp());
                    }
                } catch (KvException e) {
                    c.out.writeByte(Protocol.ERROR);
                    c.out.writeUTF(e.getMessage());
                }
                break;
            }
            default:
                throw new IOException("unknown op " + op);
        }
    }

    // ---------------------------------------------------------------- coordinator logic

    /** Writes to N replicas, returns once W have acked. Returns the write's timestamp. */
    public long coordinatePut(String key, String value) throws KvException {
        VersionedValue v = new VersionedValue(value, nextTimestamp(), id);
        List<String> targets = preferenceList(key);
        fanOut(targets, quorum.writeQuorum(), node -> {
            writeTo(node, key, v);
            return v;
        });
        return v.timestamp();
    }

    /**
     * Reads from N replicas, returns once R have answered: the newest version among the
     * answers (last-write-wins). Answers that were older get the newest version written back
     * ("read repair"), in the background.
     */
    public VersionedValue coordinateGet(String key) throws KvException {
        List<String> targets = preferenceList(key);
        List<Reply<VersionedValue>> replies = fanOut(targets, quorum.readQuorum(), node ->
                node.equals(id) ? store.get(key) : peer(node).replicaGet(key));

        VersionedValue newest = null;
        for (Reply<VersionedValue> r : replies) {
            if (r.value != null && r.value.isNewerThan(newest)) {
                newest = r.value;
            }
        }
        if (newest != null) {
            for (Reply<VersionedValue> r : replies) {
                if (newest.isNewerThan(r.value)) {
                    readRepair(r.node, key, newest);
                }
            }
        }
        return newest;
    }

    private void readRepair(String node, String key, VersionedValue newest) {
        try {
            fanOutThreads.execute(() -> {
                try {
                    writeTo(node, key, newest);
                } catch (IOException ignored) {
                    // best effort: the next read will try again
                }
            });
        } catch (RuntimeException rejectedBecauseStopping) {
            // node is shutting down
        }
    }

    private void writeTo(String node, String key, VersionedValue v) throws IOException {
        if (node.equals(id)) {
            store.put(key, v);
        } else {
            peer(node).replicaPut(key, v);
        }
    }

    private PeerClient peer(String node) throws IOException {
        PeerClient p = peers.get(node);
        if (p == null) {
            throw new IOException("unknown node " + node);
        }
        return p;
    }

    /** One replica's answer (or failure) in a fan-out. */
    private record Reply<T>(String node, T value, boolean ok) {}

    @FunctionalInterface
    private interface ReplicaCall<T> {
        T apply(String node) throws IOException;
    }

    /**
     * Sends {@code call} to every target in parallel and waits until {@code needed} succeed.
     * Fails early as soon as too many have failed for the quorum to still be reachable,
     * and fails after {@code timeoutMs} otherwise. Slow replicas keep running in the
     * background; their result is simply not waited for.
     */
    private <T> List<Reply<T>> fanOut(List<String> targets, int needed, ReplicaCall<T> call)
            throws KvException {
        if (targets.size() < needed) {
            throw new KvException("only " + targets.size() + " live replicas, need " + needed);
        }
        BlockingQueue<Reply<T>> done = new LinkedBlockingQueue<>();
        for (String node : targets) {
            fanOutThreads.execute(() -> {
                try {
                    done.add(new Reply<>(node, call.apply(node), true));
                } catch (Exception e) {
                    done.add(new Reply<>(node, null, false));
                }
            });
        }

        List<Reply<T>> successes = new ArrayList<>(needed);
        int failures = 0;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(quorum.timeoutMs());
        while (successes.size() < needed) {
            if (failures > targets.size() - needed) {
                throw new KvException("quorum not reached: " + successes.size() + " of "
                        + needed + " needed replicas answered (" + failures + " failed)");
            }
            Reply<T> r;
            try {
                r = done.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new KvException("interrupted");
            }
            if (r == null) {
                throw new KvException("quorum timeout after " + quorum.timeoutMs() + " ms");
            }
            if (r.ok) {
                successes.add(r);
            } else {
                failures++;
            }
        }
        return successes;
    }

    /**
     * Last-write-wins needs every write to get a timestamp that orders it. We use wall-clock
     * time in microseconds, bumped by 1 if needed so this node never hands out the same value
     * twice (two writes in the same microsecond still get different, increasing timestamps).
     *
     * <p>Microseconds, not milliseconds: with millisecond timestamps, two writes to the same key
     * sent one after the other through two different coordinators within the same millisecond
     * could be ordered the wrong way round. A test caught exactly that.
     */
    long nextTimestamp() {
        Instant now = Instant.now();
        long nowMicros = now.getEpochSecond() * 1_000_000L + now.getNano() / 1_000;
        return lastTimestamp.updateAndGet(prev -> Math.max(prev + 1, nowMicros));
    }

    // ---------------------------------------------------------------- shutdown

    /** Stops the node abruptly, like a crash: closes the listener and every open connection. */
    @Override
    public void close() {
        running = false;
        FailureDetector fd = failureDetector;
        if (fd != null) {
            fd.close();
        }
        try {
            server.close();
        } catch (IOException ignored) {
            // closing anyway
        }
        for (Socket s : openSockets) {
            try {
                s.close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }
        connectionThreads.shutdownNow();
        fanOutThreads.shutdownNow();
        peers.values().forEach(PeerClient::close);
    }

    public boolean isRunning() {
        return running;
    }

    private static ThreadFactory daemon(String name) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, name + "-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }
}
