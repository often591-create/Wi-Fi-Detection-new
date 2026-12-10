package app.wifianalyzer.core;

/**
 * Binary search for the largest packet that passes without fragmentation. No Android dependency.
 *
 * <p>An explicit "message too long" answer settles a size at once. A missing reply is ambiguous (a lost packet looks
 * the same as a dropped oversize one), so it is tried a second time before the size is judged too big; otherwise a
 * single lost packet would drag the result far below the real value.
 */
public final class Mtu {
    private Mtu() { }

    public static final int OK = 1, TOO_BIG = 0, NO_REPLY = -1;
    public static final int LOW = 1200, HIGH = 1472, HEADERS = 28;

    /** Sends one do-not-fragment ping with this payload size and reports OK, TOO_BIG or NO_REPLY. */
    public interface Tester {
        int test(int payload);
    }

    /** Classifies the output of one ping. Null output means ping could not run at all. */
    public static int classify(String out) {
        if (out == null) return NO_REPLY;
        if (Ping.rejected(out)) return TOO_BIG;
        return Ping.answered(out) ? OK : NO_REPLY;
    }

    static boolean fits(Tester t, int payload) {
        int r = t.test(payload);
        if (r == NO_REPLY) r = t.test(payload);
        return r == OK;
    }

    /** Path MTU in bytes, or -1 if even a mid-sized packet gets no clear answer (ping blocked or unsupported). */
    public static int search(Tester t) {
        if (!fits(t, LOW)) return -1;
        int lo = LOW, hi = HIGH;
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (fits(t, mid)) lo = mid; else hi = mid - 1;
        }
        return lo + HEADERS;
    }
}
