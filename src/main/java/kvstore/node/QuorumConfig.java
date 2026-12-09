package kvstore.node;

/**
 * Replication settings.
 *
 * @param replicas  N: how many nodes store each key
 * @param readQuorum  R: replica answers a GET waits for
 * @param writeQuorum W: replica acks a PUT waits for
 * @param timeoutMs how long a coordinator waits for a quorum (and for any single peer call)
 */
public record QuorumConfig(int replicas, int readQuorum, int writeQuorum, int timeoutMs) {

    /** N=3, R=2, W=2: R + W = 4 > 3, so every read quorum overlaps every write quorum. */
    public static final QuorumConfig DEFAULT = new QuorumConfig(3, 2, 2, 1000);

    public QuorumConfig {
        if (replicas < 1 || readQuorum < 1 || writeQuorum < 1) {
            throw new IllegalArgumentException("N, R and W must be >= 1");
        }
        if (readQuorum > replicas || writeQuorum > replicas) {
            throw new IllegalArgumentException("R and W cannot exceed N");
        }
    }

    /** True if R + W > N, the condition that guarantees a read sees the latest acked write. */
    public boolean isStronglyConsistent() {
        return readQuorum + writeQuorum > replicas;
    }
}
