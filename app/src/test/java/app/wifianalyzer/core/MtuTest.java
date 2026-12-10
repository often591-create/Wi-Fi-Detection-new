package app.wifianalyzer.core;

import static org.junit.Assert.assertEquals;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class MtuTest {
    /** A path whose limit is {@code limit} payload bytes; every {@code lossEvery}-th reply is lost (0 = never). */
    static Mtu.Tester path(int limit, int lossEvery, AtomicInteger calls) {
        return size -> {
            int n = calls.incrementAndGet();
            if (lossEvery > 0 && n % lossEvery == 0) return Mtu.NO_REPLY;
            return size <= limit ? Mtu.OK : Mtu.TOO_BIG;
        };
    }

    @Test public void findsTheLimit() {
        assertEquals(1492, Mtu.search(path(1464, 0, new AtomicInteger())));
        assertEquals(1500, Mtu.search(path(1472, 0, new AtomicInteger())));
        assertEquals(1328, Mtu.search(path(1300, 0, new AtomicInteger())));
    }

    @Test public void oneLostPacketDoesNotLowerTheResult() {
        // Without the retry a single lost reply in the middle of the search would be read as "too big".
        for (int every = 2; every <= 7; every++)
            assertEquals("loss every " + every, 1500, Mtu.search(path(1472, every, new AtomicInteger())));
    }

    @Test public void silentHostGivesNoAnswer() {
        assertEquals(-1, Mtu.search(size -> Mtu.NO_REPLY));
        assertEquals(-1, Mtu.search(size -> Mtu.TOO_BIG));
    }

    @Test public void classifiesPingOutput() {
        assertEquals(Mtu.TOO_BIG, Mtu.classify("ping: local error: message too long, mtu=1500"));
        assertEquals(Mtu.OK, Mtu.classify("1 packets transmitted, 1 received, 0% packet loss\nrtt min/avg/max/mdev = 5/5/5/0 ms"));
        assertEquals(Mtu.NO_REPLY, Mtu.classify("1 packets transmitted, 0 received, 100% packet loss"));
        assertEquals(Mtu.NO_REPLY, Mtu.classify(null));
    }
}
