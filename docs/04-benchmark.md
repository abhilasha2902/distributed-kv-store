# Stage 4: Benchmark

Code: [`Benchmark.java`](../src/main/java/kvstore/bench/Benchmark.java), run with `scripts/bench.sh`.

## How it measures

- Starts a 5-node cluster (N=3, R=2, W=2, heartbeats on) inside the JVM on localhost, or
  connects to a running one with `--nodes`. Nodes always talk over real TCP sockets.
- Preloads 10,000 keys, runs a 5 s **warmup** that is not measured (lets the JIT compile the
  hot paths and the connection pools fill up), then measures for 30 s.
- 16 worker threads share one `KvClient`. Each loop: pick a random key, GET with
  probability `--read-ratio`, otherwise PUT a 100-byte value, and record the call's latency
  with `System.nanoTime()`.
- Each thread writes latencies into its own array (no locks while measuring). At the end the
  arrays are merged and sorted. **p50/p99 are read off the sorted array** (nearest-rank:
  p99 is the value at position ceil(0.99 x count)). Throughput = completed ops / elapsed time.
- A latency is the full client round trip: client -> coordinator -> 3 replicas in parallel ->
  wait for 2 -> back to the client.

## Results

Measured on 2026-12-09 in a **cloud Linux container (4 vCPUs, Intel Xeon 2.1 GHz, 15 GB RAM,
Java 21)**. Client and all 5 nodes share those 4 CPUs, so this measures the software on one
small machine, not a real network. **Rerun on your own laptop** and use your numbers.
Raw output is in [`bench-runs/`](bench-runs/).

| Setup | Ops/sec | p50 | p99 | p99.9 | Errors |
|-------|---------|-----|-----|-------|--------|
| 5 nodes in one JVM, 16 threads, 50% reads | 31,917 | 0.459 ms | 1.415 ms | 5.593 ms | 0 |
| 5 nodes in one JVM, 16 threads, 90% reads | 33,051 | 0.446 ms | 1.273 ms | 4.258 ms | 0 |
| 5 separate processes, 16 threads, 50% reads | 27,660 | 0.521 ms | 1.879 ms | 5.386 ms | 0 |

## Reading the numbers

- **Reads cost about the same as writes** here, because both wait for 2 of 3 replicas. A
  read-heavy mix is only slightly faster.
- **p99 is ~3x p50.** The tail comes from thread scheduling on 4 shared CPUs and GC pauses,
  not from the algorithm. That's why you report p99, not the average: the average hides the
  slow requests users actually notice.
- **Bottleneck:** CPU. Each client op causes 1 client round trip + 3 replica round trips, all
  on the same 4 cores, plus one thread per open connection. Ideas to go faster: batch
  requests, use non-blocking I/O (Netty) or Java 21 virtual threads, or run nodes on separate
  machines.

## How to run it yourself

    scripts/bench.sh                          # 16 threads, 30 s, 50% reads, in-process cluster
    scripts/bench.sh --read-ratio 0.9         # read-heavy
    scripts/bench.sh --threads 32 --seconds 60

    # against 5 separate processes
    scripts/start-cluster.sh 5
    scripts/bench.sh --nodes 127.0.0.1:7001,127.0.0.1:7002,127.0.0.1:7003,127.0.0.1:7004,127.0.0.1:7005
    scripts/stop-cluster.sh

## Interview questions to be ready for

- **How did you measure p99?** Record every request's latency with `nanoTime`, sort, take
  the value at the 99th percentile rank. Warmup excluded. Say which machine.
- **Why a warmup?** The first seconds include JIT compilation and connection setup, which
  would inflate latencies and say nothing about steady state.
- **What's wrong with this benchmark?** Client and servers share one machine, so they compete
  for CPU and there is no real network latency. It's also a closed-loop benchmark (each thread
  waits for its reply before sending the next), which can hide queueing delays
  ("coordinated omission"); a fixed-rate open-loop load generator measures tail latency more
  honestly.
