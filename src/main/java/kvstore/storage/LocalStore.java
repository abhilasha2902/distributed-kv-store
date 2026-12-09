package kvstore.storage;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The in-memory data of ONE node. Thread-safe.
 *
 * <p>Writes are merged with last-write-wins: an incoming version replaces the stored one only
 * if it is newer. Because the merge is decided per key inside {@code ConcurrentHashMap.compute}
 * (which is atomic for that key), two concurrent writes can never both "win".
 */
public final class LocalStore {

    private final ConcurrentHashMap<String, VersionedValue> data = new ConcurrentHashMap<>();

    /** Applies the write if it is newer than what we have. Returns true if it was applied. */
    public boolean put(String key, VersionedValue incoming) {
        boolean[] applied = {false};
        data.compute(key, (k, current) -> {
            if (incoming.isNewerThan(current)) {
                applied[0] = true;
                return incoming;
            }
            return current;
        });
        return applied[0];
    }

    /** Returns the stored version, or null if this node has no copy of the key. */
    public VersionedValue get(String key) {
        return data.get(key);
    }

    public void remove(String key) {
        data.remove(key);
    }

    /** Removes the key only if it still holds exactly {@code expected} (no newer write landed). */
    public boolean remove(String key, VersionedValue expected) {
        return data.remove(key, expected);
    }

    public int size() {
        return data.size();
    }

    /** Snapshot view used for rebalancing and by tests. */
    public Map<String, VersionedValue> entries() {
        return Map.copyOf(data);
    }
}
