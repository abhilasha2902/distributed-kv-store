package kvstore.net;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import kvstore.storage.VersionedValue;

/**
 * Client for ONE remote node, with a small pool of reusable TCP connections.
 * Used both by nodes (to talk to each other) and by {@code KvClient}. Thread-safe.
 *
 * <p>Why a pool: opening a TCP connection per request costs a handshake and, under load,
 * leaves thousands of sockets in TIME_WAIT. Reusing connections avoids both.
 */
public final class PeerClient implements Closeable {

    /** Like java.util.function.Function, but allowed to throw IOException. */
    @FunctionalInterface
    public interface Call<T> {
        T apply(Connection c) throws IOException;
    }

    private static final int MAX_IDLE = 64;

    private final InetSocketAddress address;
    private final int timeoutMs;
    private final ConcurrentLinkedQueue<Connection> idle = new ConcurrentLinkedQueue<>();
    private final AtomicInteger idleCount = new AtomicInteger();
    private volatile boolean closed;

    public PeerClient(InetSocketAddress address, int timeoutMs) {
        this.address = address;
        this.timeoutMs = timeoutMs;
    }

    public InetSocketAddress address() {
        return address;
    }

    /**
     * Runs one request/response on a pooled connection. If a pooled connection turns out to be
     * broken (for example the peer restarted), retry once on a fresh connection. Retrying is
     * safe because every request in this protocol is idempotent: re-sending a REPLICA_PUT with
     * the same timestamp has no extra effect under last-write-wins.
     */
    public <T> T call(Call<T> call) throws IOException {
        if (closed) {
            throw new IOException("client closed");
        }
        Connection pooled = idle.poll();
        if (pooled != null) {
            idleCount.decrementAndGet();
            try {
                return runAndRelease(pooled, call);
            } catch (IOException staleConnection) {
                // Fall through and try once with a new connection. (A client PUT retried this
                // way gets a fresh timestamp; with the same value that is harmless.)
            }
        }
        return runAndRelease(Connection.open(address, timeoutMs), call);
    }

    private <T> T runAndRelease(Connection c, Call<T> call) throws IOException {
        T result;
        try {
            result = call.apply(c);
        } catch (KvException.Unchecked e) {
            release(c); // the error response was read completely, so the connection is fine
            throw e;
        } catch (IOException | RuntimeException e) {
            c.close(); // never return a connection in an unknown state to the pool
            throw e;
        }
        release(c);
        return result;
    }

    private void release(Connection c) {
        if (!closed && idleCount.incrementAndGet() <= MAX_IDLE) {
            idle.offer(c);
        } else {
            idleCount.decrementAndGet();
            c.close();
        }
    }

    // ---------- typed helpers for each request ----------

    public void ping() throws IOException {
        call(c -> {
            c.out.writeByte(Protocol.PING);
            c.out.flush();
            expectOk(c.in.readByte());
            return null;
        });
    }

    public void replicaPut(String key, VersionedValue v) throws IOException {
        call(c -> {
            c.out.writeByte(Protocol.REPLICA_PUT);
            c.out.writeUTF(key);
            c.out.writeUTF(v.value());
            c.out.writeLong(v.timestamp());
            c.out.writeUTF(v.writerId());
            c.out.flush();
            expectOk(c.in.readByte());
            return null;
        });
    }

    /** Returns the replica's version, or null if it has no copy. */
    public VersionedValue replicaGet(String key) throws IOException {
        return call(c -> {
            c.out.writeByte(Protocol.REPLICA_GET);
            c.out.writeUTF(key);
            c.out.flush();
            byte status = c.in.readByte();
            if (status == Protocol.NOT_FOUND) {
                return null;
            }
            expectOk(status);
            return new VersionedValue(c.in.readUTF(), c.in.readLong(), c.in.readUTF());
        });
    }

    /** Client GET through this node as coordinator. Returns null if the key does not exist. */
    public String get(String key) throws IOException, KvException {
        return call(c -> {
            c.out.writeByte(Protocol.GET);
            c.out.writeUTF(key);
            c.out.flush();
            byte status = c.in.readByte();
            switch (status) {
                case Protocol.OK: {
                    String value = c.in.readUTF();
                    c.in.readLong(); // timestamp, not needed by the caller
                    return value;
                }
                case Protocol.NOT_FOUND:
                    return null;
                default:
                    throw new KvException.Unchecked(c.in.readUTF());
            }
        }, true);
    }

    /** Client PUT through this node as coordinator. */
    public void put(String key, String value) throws IOException, KvException {
        call(c -> {
            c.out.writeByte(Protocol.PUT);
            c.out.writeUTF(key);
            c.out.writeUTF(value);
            c.out.flush();
            byte status = c.in.readByte();
            if (status == Protocol.OK) {
                c.in.readLong();
                return null;
            }
            throw new KvException.Unchecked(c.in.readUTF());
        }, true);
    }

    /** Unwraps a coordinator error so callers see a checked KvException. */
    private <T> T call(Call<T> call, boolean unwrap) throws IOException, KvException {
        try {
            return call(call);
        } catch (KvException.Unchecked e) {
            throw new KvException(e.getMessage());
        }
    }

    private static void expectOk(byte status) throws IOException {
        if (status != Protocol.OK) {
            throw new IOException("unexpected status " + status);
        }
    }

    @Override
    public void close() {
        closed = true;
        Connection c;
        while ((c = idle.poll()) != null) {
            c.close();
        }
    }
}
