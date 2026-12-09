# Distributed Key-Value Store

A sharded, replicated key-value store in Java, built to learn how systems like
Dynamo and Cassandra keep data available when nodes fail.

## Features
- [ ] Consistent hashing with virtual nodes to spread keys across N nodes
- [ ] Replication: each key stored on R nodes (configurable)
- [ ] Quorum reads and writes (W + R > N) for consistency
- [ ] Heartbeat-based failure detection; reads/writes continue with a node down
- [ ] Rebalancing when a node joins, moving only ~1/N of keys
- [ ] Benchmark harness: throughput (ops/sec) and p50/p99 latency
- [ ] Fault-injection test that kills a node under load

## Architecture
Client -> any node (coordinator) -> hash ring lookup -> R replica nodes
(diagram coming)

## Run it
    ./gradlew build
    ./scripts/start-cluster.sh 3      # starts 3 nodes on ports 7001-7003
    ./scripts/bench.sh                # runs the benchmark

## Results
| Setup | Ops/sec | p99 latency | Keys moved on node join |
|-------|---------|-------------|-------------------------|
|       |         |             |                         |

## Design decisions and trade-offs
(Why consistent hashing, why quorum, what happens on network partition,
what I would add next: hinted handoff, vector clocks, anti-entropy.)
