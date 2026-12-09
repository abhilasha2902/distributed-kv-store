package kvstore.node;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import kvstore.client.KvClient;
import kvstore.cluster.LocalCluster;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Kills a node while 8 client threads are reading and writing, and checks that:
 * no client operation fails, every read returns the value that thread last wrote,
 * and the dead node is detected.
 */
class FaultInjectionTest {

    private static final int THREADS = 8;
    private static final int KEYS_PER_THREAD = 50;

    private LocalCluster cluster;

    @AfterEach
    void stop() {
        if (cluster != null) {
            cluster.close();
        }
    }

    @Test
    void killingANodeUnderLoadLosesNoOperationsAndNoAckedWrites() throws Exception {
        cluster = new LocalCluster(5, QuorumConfig.DEFAULT, 100, 3);
        AtomicBoolean stop = new AtomicBoolean();
        AtomicBoolean killed = new AtomicBoolean();
        AtomicLong opsBeforeKill = new AtomicLong();
        AtomicLong opsAfterKill = new AtomicLong();
        ConcurrentLinkedQueue<String> errors = new ConcurrentLinkedQueue<>();
        String[][] lastWritten = new String[THREADS][KEYS_PER_THREAD];

        List<Thread> workers = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            int tid = t;
            Thread w = new Thread(() -> {
                try (KvClient client = cluster.client()) {
                    int i = 0;
                    while (!stop.get()) {
                        int k = i % KEYS_PER_THREAD;
                        String key = "t" + tid + "-key" + k;
                        String value = "v" + i;
                        try {
                            client.put(key, value);
                            lastWritten[tid][k] = value;
                            String read = client.get(key);
                            // Each thread owns its keys, so it must read back its own last write.
                            if (!value.equals(read)) {
                                errors.add(key + ": wrote " + value + " but read " + read);
                            }
                        } catch (Exception e) {
                            errors.add(key + ": " + e.getMessage());
                        }
                        (killed.get() ? opsAfterKill : opsBeforeKill).addAndGet(2);
                        i++;
                    }
                }
            });
            workers.add(w);
            w.start();
        }

        Thread.sleep(1500);
        cluster.kill("node-3");
        killed.set(true);
        FailureDetectionTest.waitUntil(() -> !cluster.node("node-1").thinksAlive("node-3"), 3000);
        Thread.sleep(1500);
        stop.set(true);
        for (Thread w : workers) {
            w.join();
        }

        System.out.printf("fault injection: %d ops before kill, %d ops after kill, %d errors%n",
                opsBeforeKill.get(), opsAfterKill.get(), errors.size());
        assertTrue(errors.isEmpty(), "failed operations: " + errors);
        assertTrue(opsAfterKill.get() > 100, "load kept running after the kill");

        // Every acknowledged write is still readable with 4 of 5 nodes.
        try (KvClient client = cluster.client()) {
            for (int t = 0; t < THREADS; t++) {
                for (int k = 0; k < KEYS_PER_THREAD; k++) {
                    if (lastWritten[t][k] != null) {
                        assertEquals(lastWritten[t][k], client.get("t" + t + "-key" + k));
                    }
                }
            }
        }
    }
}
