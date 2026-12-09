# Distributed Key-Value Store

A sharded, replicated key-value store in Java, built to learn how systems like
Dynamo and Cassandra keep data available when nodes fail.

## Features
- [x] Consistent hashing with virtual nodes to spread keys across N nodes
- [ ] Replication: each key stored on 3 nodes (configurable)
- [ ] Quorum reads and writes (R=2, W=2, so W + R > N=3) for consistency
- [ ] Last-write-wins conflict resolution using timestamps
- [ ] Heartbeat-based failure detection; reads/writes continue with a node down
- [ ] Rebalancing when a node joins, moving only its share of keys
- [ ] Benchmark harness: throughput (ops/sec) and p50/p99 latency
- [ ] Fault-injection test that kills a node under load

## Design notes (one per stage)
1. [Consistent hashing with virtual nodes](docs/01-hash-ring.md)

## Run it locally

Requirements: JDK 17 or newer. Maven is optional, the repo includes the Maven wrapper (`./mvnw`).

    git clone https://github.com/abhilasha2902/distributed-kv-store.git
    cd distributed-kv-store
    ./mvnw test          # or: mvn test   (Windows: mvnw.cmd test)

## Results
| Setup | Ops/sec | p50 latency | p99 latency | Keys moved on node join |
|-------|---------|-------------|-------------|-------------------------|
|       |         |             |             |                         |

## Design decisions and trade-offs
(Why quorum, what happens on network partition,
what I would add next: hinted handoff, vector clocks, anti-entropy.)
