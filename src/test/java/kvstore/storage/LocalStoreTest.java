package kvstore.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class LocalStoreTest {

    @Test
    void missingKeyReturnsNull() {
        assertNull(new LocalStore().get("nope"));
    }

    @Test
    void newerTimestampWins() {
        LocalStore s = new LocalStore();
        assertTrue(s.put("k", new VersionedValue("old", 100, "node-1")));
        assertTrue(s.put("k", new VersionedValue("new", 200, "node-1")));
        assertEquals("new", s.get("k").value());
    }

    @Test
    void olderWriteArrivingLateIsIgnored() {
        // Replicas can receive writes out of order (network delays). Last-write-wins means the
        // write with the higher timestamp survives no matter which one arrives first.
        LocalStore s = new LocalStore();
        s.put("k", new VersionedValue("new", 200, "node-1"));
        assertFalse(s.put("k", new VersionedValue("old", 100, "node-2")));
        assertEquals("new", s.get("k").value());
    }

    @Test
    void sameTimestampTieIsBrokenByWriterIdTheSameWayEverywhere() {
        VersionedValue a = new VersionedValue("from-1", 100, "node-1");
        VersionedValue b = new VersionedValue("from-2", 100, "node-2");

        LocalStore replica1 = new LocalStore();
        replica1.put("k", a);
        replica1.put("k", b);
        LocalStore replica2 = new LocalStore();
        replica2.put("k", b);
        replica2.put("k", a);

        // Different arrival order, same final answer: the replicas converge.
        assertEquals("from-2", replica1.get("k").value());
        assertEquals("from-2", replica2.get("k").value());
    }

    @Test
    void concurrentWritersConvergeToHighestTimestamp() throws Exception {
        LocalStore s = new LocalStore();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            int id = t;
            threads.add(new Thread(() -> {
                for (int i = 0; i < 10_000; i++) {
                    s.put("k", new VersionedValue("v" + id + "-" + i, i * 8L + id, "node-" + id));
                }
            }));
        }
        threads.forEach(Thread::start);
        for (Thread t : threads) {
            t.join();
        }
        assertEquals(9_999 * 8L + 7, s.get("k").timestamp());
    }
}
