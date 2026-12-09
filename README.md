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
- [ ] Benchmark harness: throughput (ops/sec) and p50/p99 latency
- [x] Fault-injection test that kills a node under load

## Design notes (one per stage)
1. [Consistent hashing with virtual nodes](docs/01-hash-ring.md)
2. [Replication, quorum reads/writes, last-write-wins](docs/02-replication-quorum.md)
3. [Failure detection, fault injection, node join](docs/03-failure-detection-and-membership.md)

## Architecture

    client ──► any node (coordinator) ──► hash ring lookup ──► 3 replica nodes
                                          (waits for W=2 acks on PUT, R=2 answers on GET)

Every node is identical (no leader). Nodes talk over TCP with a small binary protocol.

## Run it locally

Requirements: JDK 17 or newer. Maven is optional, the repo includes the Maven wrapper (`./mvnw`).

    git clone https://github.com/abhilasha2902/distributed-kv-store.git
    cd distributed-kv-store
    ./mvnw test          # or: mvn test   (Windows: mvnw.cmd test)

Run a real 5-node cluster as separate processes (ports 7001-7005):

    ./mvnw compile
    scripts/start-cluster.sh 5
    scripts/kv.sh put color blue
    scripts/kv.sh get color            # -> blue
    scripts/stop-cluster.sh node-2     # kill one node
    scripts/kv.sh get color            # still works: 2 of 3 replicas are enough
    cat .cluster/node-1.log            # after ~3 s: "node-2 marked DEAD after 3 missed heartbeats"
    scripts/stop-cluster.sh            # stop everything

## Results
| Setup | Ops/sec | p50 latency | p99 latency | Keys moved on node join |
|-------|---------|-------------|-------------|-------------------------|
|       |         |             |             |                         |

## Design decisions and trade-offs
(Why quorum, what happens on network partition,
what I would add next: hinted handoff, vector clocks, anti-entropy.)
