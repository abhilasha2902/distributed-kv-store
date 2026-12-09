# Stage 3: Failure detection, fault injection, node join

Code: [`FailureDetector.java`](../src/main/java/kvstore/node/FailureDetector.java),
`Node.preferenceList` and `Node.handOffKeysTo` in [`Node.java`](../src/main/java/kvstore/node/Node.java),
[`LocalCluster.java`](../src/main/java/kvstore/cluster/LocalCluster.java)
Tests: [`FailureDetectionTest.java`](../src/test/java/kvstore/node/FailureDetectionTest.java),
[`FaultInjectionTest.java`](../src/test/java/kvstore/node/FaultInjectionTest.java),
[`NodeJoinTest.java`](../src/test/java/kvstore/node/NodeJoinTest.java)

## Heartbeat failure detection

Every node sends a `PING` to every other node every interval (1 s when run with
`scripts/start-cluster.sh`, 100 ms in tests). Each peer has a counter of consecutive missed
pings:

- ping succeeds: counter reset to 0, node marked ALIVE (so a restarted node comes back)
- ping fails or times out: counter + 1; at 3 misses the node is marked DEAD

Why 3 misses and not 1: one slow response (a GC pause, a busy network) should not take a
healthy node out of rotation. The cost is detection time: about interval x 3. In the tests
(100 ms x 3) all 4 surviving nodes marked the killed node dead after about 305 ms.

Heartbeats use their own connection with a short timeout, so a ping never waits behind a slow
data request, and a hung node (not just a crashed one) also counts as a miss.

This is all-to-all heartbeating: N x (N-1) pings per interval. Fine for 5 nodes; for hundreds
of nodes real systems use **gossip** (Cassandra) or SWIM-style probing so each node only
pings a few others.

## What the coordinator does with it

`Node.preferenceList(key)` walks the ring as before but skips nodes the detector marks dead,
so the next node clockwise takes the dead node's place. Writes and reads then go to 3 live
nodes and stop paying for calls to a dead one.

Before detection kicks in (the first ~300 ms), requests still go to the dead node; the call
fails immediately (connection refused) and the quorum of the other 2 replicas carries the
request. So there are two layers of protection:

1. **Quorum** (stage 2) tolerates one dead replica with no detection at all.
2. **Detection** routes around the dead node, so a *second* failure among that key's
   original replicas doesn't make it unavailable.

The client also fails over: if the node it picked as coordinator is dead, `KvClient` tries
the next node.

**Trade-off (sloppy quorum):** when a stand-in node replaces a dead replica, R + W > N is
counted over the *current* preference list, not the original replicas, so the strict overlap
guarantee from stage 2 is weakened while membership is changing. Dynamo accepts this for
availability and adds **hinted handoff**: the stand-in keeps the write with a note "this
belongs to node-3" and forwards it when node-3 returns. That is not implemented here; a
returning node is caught up by read repair instead. (Good "what would you add next" answer.)

## Fault-injection test

`FaultInjectionTest` starts 5 nodes with heartbeats, runs 8 client threads doing
PUT-then-GET on their own keys, kills `node-3` after 1.5 s, keeps the load running for
another 1.5 s after detection, then checks:

- **zero failed client operations**, before or after the kill
- **every GET returned the value that thread had just written** (no lost acknowledged writes)
- after the load stops, every key still reads back its last written value

Example output (from a run in a cloud Linux container; op counts vary by machine):

    fault injection: 43284 ops before kill, 49788 ops after kill, 0 errors

## Node join: taking over only its share

When `node-6` joins a 5-node cluster:

1. node-6 learns the membership and starts.
2. Every existing node adds node-6 to its ring.
3. Each existing node calls `handOffKeysTo("node-6")`.

The rule in step 3: for a key whose replica list now includes node-6, exactly one old replica
dropped off the end of the list (the list is still 3 long). **That** node sends its copy to
node-6 and deletes its own. Keys whose replica list didn't change are not touched. So each
key moves at most once, only to the new node, and node-6 ends up with about 1/6 of all copies.

`NodeJoinTest` writes 10,000 keys (30,000 copies), joins node-6, and checks:

- node-6 received about 1/6 of the copies (measured: 5,189 of 30,000 = 17.3%; ideal 16.7%)
- no key moved between old nodes; old nodes only lost keys, and only to node-6
- still exactly 3 copies per key, on the replicas the new ring expects
- every key still reads back its value

Compare with `hash(key) % N`: going from 5 to 6 nodes would move about 5/6 of the keys.

**Limitations to be honest about:** membership is configured, not discovered (no gossip), and
the join is coordinated by the test harness (`LocalCluster.join`). Writes that arrive at a
coordinator that hasn't heard about node-6 yet go to the old replica set; read repair
reconciles them later. A production system would stream data before switching ownership.

## Interview questions to be ready for

- **How fast do you detect failure, and what's the trade-off?** interval x misses. Lower
  means faster failover but more false positives under load.
- **What happens in a network partition?** Each side thinks the other is dead. With sloppy
  quorum both sides keep accepting writes for the same key; LWW picks a winner when the
  partition heals, so concurrent writes on the losing side are lost. With strict quorum
  the minority side would refuse writes instead (CAP: this design picks availability).
- **What if the failure detector is wrong?** A falsely "dead" node just gets skipped; no data
  is lost because it still has its copies and comes back on the next successful ping.
