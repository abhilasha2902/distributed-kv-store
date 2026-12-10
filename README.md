# Distributed Key-Value Store

A sharded, replicated key-value store in Java, built to learn how systems like
Dynamo and Cassandra keep data available when nodes fail.

## Features
- [x] Consistent hashing with virtual nodes to spread keys across N nodes
- [x] Replication: each key stored on 3 nodes (configurable)
- [x] Quorum reads and writes (R=2, W=2, so W + R > N=3) for consistency
- [x] Last-write-wins conflict resolution using timestamps, plus read repair
- [x] Heartbeat-based failure detection; reads/writes continue with a node down
- [x] Rebalancing when a node joins, moving only its share of keys
- [x] Benchmark harness: throughput (ops/sec) and p50/p99 latency
- [x] Fault-injection test that kills a node under load

## Design notes (one per stage)
1. [Consistent hashing with virtual nodes](docs/01-hash-ring.md)
2. [Replication, quorum reads/writes, last-write-wins](docs/02-replication-quorum.md)
3. [Failure detection, fault injection, node join](docs/03-failure-detection-and-membership.md)
4. [Benchmark: how it measures, results](docs/04-benchmark.md)

## Architecture

    client ──► any node (coordinator) ──► hash ring lookup ──► 3 replica nodes
                                          (waits for W=2 acks on PUT, R=2 answers on GET)

Every node is identical (no leader). Nodes talk over TCP with a small binary protocol.

## Run it locally

Requirements: JDK 17 or newer. Maven is optional, the repo includes the Maven wrapper (`./mvnw`).

    git clone https://github.com/abhilasha2902/distributed-kv-store.git
    cd distributed-kv-store
    ./mvnw test          # or: mvn test   (Windows: mvnw.cmd test; the scripts/ need Git Bash or WSL)

Run a real 5-node cluster as separate processes (ports 7001-7005):

    ./mvnw compile
    scripts/start-cluster.sh 5
    scripts/kv.sh put color blue
    scripts/kv.sh get color            # -> blue
    scripts/stop-cluster.sh node-2     # kill one node
    scripts/kv.sh get color            # still works: 2 of 3 replicas are enough
    cat .cluster/node-1.log            # after ~3 s: "node-2 marked DEAD after 3 missed heartbeats"
    scripts/bench.sh                   # benchmark: prints ops/sec, p50, p99
    scripts/stop-cluster.sh            # stop everything

## Results

Measured on 2026-12-09 in a cloud Linux container (4 vCPUs, Java 21), client and all nodes on
one machine. These are not laptop numbers: rerun `scripts/bench.sh` on your own machine.
Details and raw output: [docs/04-benchmark.md](docs/04-benchmark.md).

| Setup | Ops/sec | p50 latency | p99 latency | Keys moved on node join |
|-------|---------|-------------|-------------|-------------------------|
| 5 nodes (one JVM), 16 threads, 50% reads | 31,917 | 0.46 ms | 1.42 ms | 17.3% of copies (ideal 1/6 = 16.7%) |
| 5 node processes, 16 threads, 50% reads | 27,660 | 0.52 ms | 1.88 ms | |

Fault injection (`FaultInjectionTest`): 8 threads, node-3 killed mid-run, 0 failed operations,
no acknowledged write lost; all peers marked it dead about 305 ms after the kill
(100 ms heartbeats, 3 misses).

## Tests

    ./mvnw test

35 JUnit tests, all run against real TCP sockets on localhost:

| Test class | What it covers |
|------------|----------------|
| `HashRingTest` | lookup, wrap-around, vnode balance, replica selection, add/remove node moves only ~1/N |
| `LocalStoreTest` | last-write-wins, out-of-order writes, tie-breaking, concurrent writers |
| `ReplicationQuorumTest` | 3 copies per key, quorum overlap, read repair, 1 node down works, 2 down fails |
| `FailureDetectionTest` | heartbeats mark a killed node dead, stand-in replica, restarted node comes back |
| `FaultInjectionTest` | kill a node under load: zero failed ops, no lost writes |
| `NodeJoinTest` | a 6th node takes only its share of keys, nothing moves between old nodes |

## Project layout

    src/main/java/kvstore/
      ring/HashRing.java            consistent hashing, virtual nodes, replica selection
      storage/                      per-node in-memory store with last-write-wins
      net/                          wire protocol, pooled TCP client
      node/Node.java                server + coordinator (quorum fan-out, read repair, hand-off)
      node/FailureDetector.java     heartbeats
      client/KvClient.java          client with failover
      cluster/LocalCluster.java     start N nodes in one JVM (tests, benchmark)
      bench/Benchmark.java          load generator: ops/sec, p50/p99
      NodeMain.java, Cli.java       run a node as a process, command-line client

## Design decisions and trade-offs

- **Consistent hashing with 100 vnodes** instead of `hash % N`: adding a node moves ~1/N of
  keys instead of ~all of them, and load stays even.
- **Leaderless, N=3, R=2, W=2** (Dynamo-style): any node coordinates; R + W > N means reads see
  the latest acknowledged write; one replica can fail without affecting reads or writes.
- **Last-write-wins** with microsecond timestamps: simple and convergent, but trusts clocks
  and silently drops one of two concurrent writes.
- **Sloppy quorum** once a node is detected dead: favours availability (AP in CAP terms).
- **Next steps I would add:** hinted handoff, vector clocks instead of LWW, Merkle-tree
  anti-entropy to repair replicas in the background, gossip-based membership, persistence
  (write-ahead log + SSTables) instead of in-memory storage.

---

## Also in this repository: `incident-platform/`

Two Java 17 / Spring Boot 3.5 microservices (incident-service with PostgreSQL, JPA and Flyway, and a
stateless alert-ingest-service that calls it over REST), with Docker Compose, GitHub Actions CI and
JUnit / Mockito / Testcontainers tests. See [incident-platform/README.md](incident-platform/README.md).
