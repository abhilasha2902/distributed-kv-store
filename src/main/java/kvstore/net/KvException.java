package kvstore.net;

/** The cluster answered, but could not complete the request (for example: quorum not reached). */
public class KvException extends Exception {

    public KvException(String message) {
        super(message);
    }

    /** Internal: lets an error cross the IOException-only {@link PeerClient.Call} interface. */
    static final class Unchecked extends RuntimeException {
        Unchecked(String message) {
            super(message);
        }
    }
}
