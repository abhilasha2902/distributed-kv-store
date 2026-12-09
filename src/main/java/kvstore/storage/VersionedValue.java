package kvstore.storage;

/**
 * A value plus the version information used for last-write-wins (LWW).
 *
 * @param value     the stored string
 * @param timestamp microseconds since the epoch, assigned by the coordinator that accepted the write
 * @param writerId  id of that coordinator; breaks ties when two writes have the same timestamp
 */
public record VersionedValue(String value, long timestamp, String writerId) {

    /** True if this version should replace {@code other} under last-write-wins. */
    public boolean isNewerThan(VersionedValue other) {
        if (other == null) {
            return true;
        }
        if (timestamp != other.timestamp) {
            return timestamp > other.timestamp;
        }
        // Same timestamp from two different coordinators: pick a deterministic winner so every
        // replica resolves the conflict the same way.
        return writerId.compareTo(other.writerId) > 0;
    }
}
