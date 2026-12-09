package kvstore.node;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import kvstore.net.PeerClient;

/**
 * Heartbeat failure detector.
 *
 * <p>Every {@code intervalMs} this node sends a PING to each peer. A peer that misses
 * {@code maxMisses} heartbeats in a row is marked DEAD; a single successful ping marks it ALIVE
 * again. The coordinator asks {@link #isAlive} when building a key's replica list and skips
 * dead nodes, so requests stop waiting on a node that is known to be down.
 *
 * <p>Detection time is roughly {@code intervalMs * maxMisses} (3 s with the defaults of 1 s and 3).
 * Requiring several misses avoids declaring a node dead because of one slow response.
 */
public final class FailureDetector implements Closeable {

    private final String selfId;
    private final int intervalMs;
    private final int maxMisses;
    private final ScheduledExecutorService scheduler;
    private final Map<String, Watched> watched = new ConcurrentHashMap<>();

    private static final class Watched {
        final PeerClient client;
        final AtomicInteger misses = new AtomicInteger();
        volatile boolean alive = true;
        volatile ScheduledFuture<?> task;

        Watched(PeerClient client) {
            this.client = client;
        }
    }

    public FailureDetector(String selfId, int intervalMs, int maxMisses) {
        this.selfId = selfId;
        this.intervalMs = intervalMs;
        this.maxMisses = maxMisses;
        this.scheduler = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, selfId + "-heartbeat");
            t.setDaemon(true);
            return t;
        });
    }

    /** Starts sending heartbeats to a peer. Peers start out as alive. */
    public void watch(String peerId, InetSocketAddress address) {
        unwatch(peerId);
        // Heartbeats use their own connection with a short timeout, so a ping is never stuck
        // behind a slow data request, and a hung peer counts as a miss within one interval.
        Watched w = new Watched(new PeerClient(address, intervalMs));
        watched.put(peerId, w);
        w.task = scheduler.scheduleWithFixedDelay(
                () -> beat(peerId, w), 0, intervalMs, TimeUnit.MILLISECONDS);
    }

    public void unwatch(String peerId) {
        Watched w = watched.remove(peerId);
        if (w != null) {
            if (w.task != null) {
                w.task.cancel(true);
            }
            w.client.close();
        }
    }

    private void beat(String peerId, Watched w) {
        try {
            w.client.ping();
            w.misses.set(0);
            if (!w.alive) {
                w.alive = true;
                System.err.println(selfId + ": " + peerId + " is ALIVE again");
            }
        } catch (IOException e) {
            if (w.misses.incrementAndGet() >= maxMisses && w.alive) {
                w.alive = false;
                System.err.println(selfId + ": " + peerId + " marked DEAD after "
                        + maxMisses + " missed heartbeats");
            }
        }
    }

    /** Unknown nodes (never watched) are treated as alive. */
    public boolean isAlive(String peerId) {
        Watched w = watched.get(peerId);
        return w == null || w.alive;
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
        watched.values().forEach(w -> w.client.close());
        watched.clear();
    }
}
