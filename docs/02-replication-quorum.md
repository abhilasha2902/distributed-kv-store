# Stage 2: Replication, quorum reads/writes, last-write-wins

Code: [`Node.java`](../src/main/java/kvstore/node/Node.java),
[`LocalStore.java`](../src/main/java/kvstore/storage/LocalStore.java),
[`VersionedValue.java`](../src/main/java/kvstore/storage/VersionedValue.java),
[`PeerClient.java`](../src/main/java/kvstore/net/PeerClient.java),
[`KvClient.java`](../src/main/java/kvstore/client/KvClient.java)
Tests: [`ReplicationQuorumTest.java`](../src/test/java/kvstore/node/ReplicationQuorumTest.java),
[`LocalStoreTest.java`](../src/test/java/kvstore/storage/LocalStoreTest.java)

## Architecture

```
            PUT k v                       REPLICA_PUT k v ts
 client ───────────────►  any node  ─────────────────────────►  replica A  (ack)
 (KvClient picks a        (coordinator)  ─────────────────────►  replica B  (ack)  ← W=2 acks: reply OK
  random node)                           ─────────────────────►  replica C  (ack arrives later)
```

- **No leader.** Every node runs the same code. Whichever node receives a client request
  becomes the *coordinator* for that request. This is the Dynamo / Cassandra model.
- **N = 3 replicas.** The replicas of a key are the first 3 distinct nodes clockwise on the
  hash ring from stage 1. All nodes have the same ring, so they all agree on the replicas.
- **Transport.** Plain TCP with a tiny binary protocol (`Protocol.java`): one op byte, then
  fields written with `DataOutputStream`. Connections are pooled and reused (`PeerClient`),
  because opening a socket per request is slow and leaves thousands of sockets in TIME_WAIT.
- **Threads.** Each node accepts connections on one thread and serves each connection on a
  thread from a cached pool. The coordinator fans out to replicas on a second pool.

## Quorum: W=2, R=2, N=3

**PUT:** the coordinator sends the write to all 3 replicas in parallel and replies OK as soon
as **W=2** have acked. The third copy still gets written, just not waited for.

**GET:** the coordinator asks all 3 replicas and returns after **R=2** answer, picking the
newest version among those answers.

**Why R + W > N matters.** A write was acked by some set of 2 replicas. A read asks some set of
2 replicas. Two subsets of size 2 out of 3 always share at least one node (2 + 2 = 4 > 3), so
every read sees at least one copy of the latest acknowledged write, and picking the newest
timestamp returns it. The test `readQuorumOverlapsWriteQuorumSoStaleReplicaIsOutvoted`
makes each of the 3 replicas stale in turn and checks that reads still return the new value.

If R + W <= N (say R=1, W=1), a read can hit only the replica the write missed, and return
stale data. That is "eventual consistency": faster, but reads can go back in time.

**Tolerating failure.** With N=3, W=2, R=2, any one replica can be down and both reads and
writes still succeed (`writesAndReadsSucceedWithOneReplicaDown`). With two down, the
coordinator cannot get 2 acks and fails fast with "quorum not reached"
(`writeFailsWhenTwoOfThreeReplicasAreDown`).

**Early failure, timeout.** `Node.fanOut` stops waiting as soon as the quorum becomes
impossible (more than N - W failures) and otherwise gives up after `timeoutMs` (1s).

## Conflict resolution: last-write-wins (LWW)

Every value carries a `(timestamp, writerId)`. The coordinator stamps a write when it
accepts it. A replica keeps whichever version is newer (`VersionedValue.isNewerThan`):
higher timestamp wins, and on an exact tie the larger writer id wins, so every replica breaks
the tie the same way and they all converge.

The merge happens inside `ConcurrentHashMap.compute`, which is atomic per key, so two
concurrent writes on the same node can never both "win".

Timestamps are wall-clock microseconds, bumped by 1 if needed so one node never reuses a
value (`Node.nextTimestamp`).

**Known weakness (say this in interviews):** LWW trusts clocks. If node A's clock is
2 seconds ahead, A's writes beat later writes from other nodes for 2 seconds, and concurrent
updates are silently dropped instead of merged. Dynamo uses **vector clocks** to detect
concurrent writes and return both versions to the client; Cassandra uses LWW like this
project and relies on NTP.

## Read repair

When a GET sees that one of the answering replicas had an older version, the coordinator
writes the newest version back to it in the background. Data that missed a write gets fixed
the next time someone reads it. (`readRepairFixesStaleReplica`)

## Client failover

`KvClient` sends each request to a random node. If that node is unreachable or cannot
reach a quorum, it tries the next node. This is what keeps clients working when a node dies.

## Interview questions to be ready for

- **What does quorum give you?** Read-your-latest-acked-write, as long as no more than
  N - W replicas are down (for writes) or N - R (for reads).
- **Why W=2 rather than W=3?** W=3 means one dead replica blocks all writes to its keys.
  W=2 tolerates one failure. Tuning R and W trades latency vs consistency vs availability:
  R=1, W=3 gives fast reads; R=3, W=1 gives fast writes.
- **What if the coordinator crashes after 1 ack?** The client gets an error (or a timeout) and
  retries; the write may or may not be visible. The client must treat a failed write as
  "unknown", which is why retried writes should be idempotent.
- **What does LWW lose?** Concurrent writes: one silently overwrites the other. Fixes: vector
  clocks, CRDTs, or conditional writes (compare-and-set).
