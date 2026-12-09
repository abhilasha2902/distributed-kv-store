# Stage 1: Consistent hashing with virtual nodes

Code: [`HashRing.java`](../src/main/java/kvstore/ring/HashRing.java)
Tests: [`HashRingTest.java`](../src/test/java/kvstore/ring/HashRingTest.java)

## The problem

We have N nodes and millions of keys. Every node (and client) must agree on which node
stores a given key, without asking a central server.

The naive answer is `node = hash(key) % N`. It works until N changes. Going from 5 to 6
nodes changes the result of `% N` for about 5/6 of all keys, so almost all data has to move.

## Consistent hashing

Picture the 64-bit hash space as a circle (a "ring").

1. Each node is hashed onto the ring: `hash("node-1")` gives it a position.
2. Each key is hashed onto the same ring.
3. A key belongs to the first node found walking **clockwise** from the key's position.
   If the walk runs off the end, it wraps around to the start.

When a node joins, it lands at some point on the ring and takes over only the keys
between its predecessor and itself. Every other key keeps its owner. So adding the 6th node
moves only about 1/6 of the keys, and every moved key moves **to the new node**.
When a node leaves, only its keys move, to the next node clockwise.

## Virtual nodes

With one point per node, the arcs between points are random lengths, so one node can easily
own 2-3x more keys than another. The fix: put each physical node on the ring many times
(here 100), at `hash("node-1#0")`, `hash("node-1#1")`, ... Each node now owns many small arcs,
and the total evens out (the spread shrinks roughly with 1/sqrt(vnodes)).

Virtual nodes also help when a node fails: its keys are spread across *all* the other
nodes instead of landing on a single neighbour.

## Implementation

- The ring is a `TreeMap<Long, String>` from ring position to node id.
- `hash()` takes the first 8 bytes of MD5 as a `long`. MD5 is used for its uniform spread,
  not for security. (Cassandra uses Murmur3 for the same job.)
- **Lookup:** `ring.ceilingEntry(hash(key))` is the first point at or after the key,
  O(log V) where V = nodes x vnodes. If it returns `null` we wrap to `firstEntry()`.
- **Replicas:** keep walking clockwise and collect the first `n` **distinct physical** nodes.
  Skipping repeats matters: two virtual nodes of `node-2` next to each other must not
  count as two replicas.
- `getReplicas(key, n, filter)` takes a filter. Stage 3 passes "is this node alive?", so a
  dead node is skipped and the next node on the ring takes its place.

## What the tests prove

| Test | Property |
|------|----------|
| `lookupIsDeterministic` | Any two machines with the same membership agree on the owner |
| `keyPastTheLastPointWrapsToTheFirstPoint` | The ring really is a circle |
| `virtualNodesSpreadKeysEvenly` | With 100 vnodes each of 5 nodes owns 75%-125% of its fair share of 100k keys |
| `virtualNodesBalanceBetterThanOnePointPerNode` | Vnodes reduce the max/min load ratio |
| `replicasAreDistinctAndStartWithPrimary` | 3 replicas, 3 different machines, first one is the owner |
| `replicasSkipFilteredOutNodeAndUseTheNextOne` | A dead node is replaced by the next node on the ring |
| `addingANodeMovesOnlyAboutOneNthOfKeysAndOnlyToTheNewNode` | Adding node 6 moves 12%-22% of keys (ideal 16.7%), all to node 6 |
| `removingANodeMovesOnlyThatNodesKeys` | Removing a node moves nothing except that node's keys |

## Interview questions to be ready for

- **Why not `hash % N`?** Changing N remaps ~all keys. Consistent hashing remaps ~1/N.
- **Why virtual nodes?** Even load, and a failed node's load spreads over many nodes.
  Also lets a bigger machine take more vnodes (weighting).
- **Lookup cost?** O(log V) with a sorted map (binary search). V = 500 here.
- **What if two points collide?** With 64-bit hashes it is practically impossible;
  the code keeps the first owner so the ring stays deterministic.
