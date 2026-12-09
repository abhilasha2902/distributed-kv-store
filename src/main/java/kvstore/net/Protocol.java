package kvstore.net;

/**
 * The wire protocol: a tiny binary request/response format over TCP.
 *
 * <p>Every request starts with one op byte, followed by its fields written with
 * {@code DataOutputStream} (strings use {@code writeUTF}, so keys and values are limited to
 * 64 KB each). Every response starts with one status byte. One TCP connection carries many
 * request/response pairs one after another, so connections can be pooled and reused.
 *
 * <pre>
 * Client-facing (sent to any node, which acts as coordinator):
 *   GET          key                          -> OK value timestamp | NOT_FOUND | ERROR msg
 *   PUT          key value                    -> OK timestamp       | ERROR msg
 *
 * Node-to-node:
 *   REPLICA_GET  key                          -> OK value timestamp writer | NOT_FOUND
 *   REPLICA_PUT  key value timestamp writer   -> OK
 *   PING                                      -> OK
 * </pre>
 */
public final class Protocol {

    private Protocol() {}

    // Op codes
    public static final byte GET = 1;
    public static final byte PUT = 2;
    public static final byte REPLICA_GET = 3;
    public static final byte REPLICA_PUT = 4;
    public static final byte PING = 5;

    // Status codes
    public static final byte OK = 0;
    public static final byte NOT_FOUND = 1;
    public static final byte ERROR = 2;
}
