package kvstore.bench;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import kvstore.client.KvClient;
import kvstore.cluster.LocalCluster;
import kvstore.node.QuorumConfig;

/**
 * Multithreaded load generator. Each worker thread loops: pick a random key, do a GET (with
 * probability readRatio) or a PUT, and record how long the call took in nanoseconds.
 * After the run all latencies are merged and sorted, and percentiles are read off the sorted
 * array (p99 = the value 99% of requests were faster than).
 *
 * <p>Usage (all optional):
 * <pre>
 *   --threads 16  --seconds 30  --warmup 5  --read-ratio 0.5  --keys 10000  --value-size 100
 *   --nodes host:port,host:port   (benchmark an already-running cluster; default: start
 *                                  5 nodes inside this JVM on localhost)
 * </pre>
 */
public final class Benchmark {

    public static void main(String[] args) throws Exception {
        int threads = intArg(args, "--threads", 16);
        int seconds = intArg(args, "--seconds", 30);
        int warmup = intArg(args, "--warmup", 5);
        double readRatio = Double.parseDouble(arg(args, "--read-ratio", "0.5"));
        int keys = intArg(args, "--keys", 10_000);
        int valueSize = intArg(args, "--value-size", 100);
        String nodesArg = arg(args, "--nodes", null);

        LocalCluster cluster = null;
        List<InetSocketAddress> addresses;
        if (nodesArg == null) {
            cluster = new LocalCluster(5, QuorumConfig.DEFAULT, 1000, 3);
            addresses = cluster.addresses();
        } else {
            addresses = new ArrayList<>();
            for (String hp : nodesArg.split(",")) {
                int c = hp.lastIndexOf(':');
                addresses.add(new InetSocketAddress(hp.substring(0, c),
                        Integer.parseInt(hp.substring(c + 1))));
            }
        }

        String value = "x".repeat(valueSize);
        System.out.printf("cluster: %d nodes (N=3, R=2, W=2)%s%n", addresses.size(),
                cluster == null ? "" : ", in-process on localhost");
        System.out.printf("load: %d threads, %.0f%% reads / %.0f%% writes, %d keys, %d-byte values%n",
                threads, readRatio * 100, (1 - readRatio) * 100, keys, valueSize);
        System.out.printf("machine: %d CPUs, Java %s, %s %s%n",
                Runtime.getRuntime().availableProcessors(), System.getProperty("java.version"),
                System.getProperty("os.name"), System.getProperty("os.arch"));

        try (KvClient client = new KvClient(addresses)) {
            System.out.print("preloading keys... ");
            for (int i = 0; i < keys; i++) {
                client.put("key-" + i, value);
            }
            System.out.println("done");

            if (warmup > 0) {
                System.out.printf("warmup %d s (not measured)...%n", warmup);
                run(client, threads, warmup, readRatio, keys, value);
            }
            System.out.printf("measuring %d s...%n", seconds);
            Result r = run(client, threads, seconds, readRatio, keys, value);
            r.print();
        } finally {
            if (cluster != null) {
                cluster.close();
            }
        }
    }

    /** Latencies recorded by one thread. A plain growable array: no locking while measuring. */
    private static final class Recorder {
        long[] latencies = new long[1 << 16];
        int count;

        void add(long nanos) {
            if (count == latencies.length) {
                latencies = Arrays.copyOf(latencies, count * 2);
            }
            latencies[count++] = nanos;
        }
    }

    private static Result run(KvClient client, int threads, int seconds, double readRatio,
                              int keys, String value) throws InterruptedException {
        Recorder[] recorders = new Recorder[threads];
        AtomicLong errors = new AtomicLong();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> workers = new ArrayList<>();
        long[] window = new long[2];

        for (int t = 0; t < threads; t++) {
            Recorder rec = new Recorder();
            recorders[t] = rec;
            Thread w = new Thread(() -> {
                ThreadLocalRandom rnd = ThreadLocalRandom.current();
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                long end = window[1];
                while (System.nanoTime() < end) {
                    String key = "key-" + rnd.nextInt(keys);
                    long t0 = System.nanoTime();
                    try {
                        if (rnd.nextDouble() < readRatio) {
                            client.get(key);
                        } else {
                            client.put(key, value);
                        }
                        rec.add(System.nanoTime() - t0);
                    } catch (Exception e) {
                        errors.incrementAndGet();
                    }
                }
            });
            workers.add(w);
            w.start();
        }
        window[0] = System.nanoTime();
        window[1] = window[0] + seconds * 1_000_000_000L;
        start.countDown(); // the latch also publishes window[] to the workers
        for (Thread w : workers) {
            w.join();
        }
        long elapsed = System.nanoTime() - window[0];

        int total = 0;
        for (Recorder r : recorders) {
            total += r.count;
        }
        long[] all = new long[total];
        int pos = 0;
        for (Recorder r : recorders) {
            System.arraycopy(r.latencies, 0, all, pos, r.count);
            pos += r.count;
        }
        Arrays.sort(all);
        return new Result(all, elapsed, errors.get());
    }

    private record Result(long[] sortedNanos, long elapsedNanos, long errors) {

        /** Nearest-rank percentile: the smallest value with at least p% of samples at or below it. */
        long percentile(double p) {
            if (sortedNanos.length == 0) {
                return 0;
            }
            int rank = (int) Math.ceil(p / 100.0 * sortedNanos.length);
            return sortedNanos[Math.max(0, rank - 1)];
        }

        void print() {
            double secs = elapsedNanos / 1e9;
            System.out.println("------------------------------------------");
            System.out.printf("operations:  %,d in %.1f s (%,d errors)%n", sortedNanos.length, secs, errors);
            System.out.printf("throughput:  %,.0f ops/sec%n", sortedNanos.length / secs);
            System.out.printf("latency p50: %.3f ms%n", percentile(50) / 1e6);
            System.out.printf("latency p99: %.3f ms%n", percentile(99) / 1e6);
            System.out.printf("latency p99.9: %.3f ms%n", percentile(99.9) / 1e6);
            System.out.printf("latency max: %.3f ms%n",
                    sortedNanos.length == 0 ? 0 : sortedNanos[sortedNanos.length - 1] / 1e6);
            System.out.println("------------------------------------------");
        }
    }

    private static String arg(String[] args, String name, String def) {
        for (int i = 0; i < args.length - 1; i++) {
            if (args[i].equals(name)) {
                return args[i + 1];
            }
        }
        return def;
    }

    private static int intArg(String[] args, String name, int def) {
        return Integer.parseInt(arg(args, name, String.valueOf(def)));
    }
}
