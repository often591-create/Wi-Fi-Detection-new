package app.wifianalyzer.net;

import static org.junit.Assert.assertEquals;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class SpeedTestCancellationTest {
    @Test public void cancellationAfterFirstHandshakePreventsTheOtherFour() {
        AtomicBoolean cancel = new AtomicBoolean();
        AtomicInteger calls = new AtomicInteger();
        SpeedTest.latency(5, cancel, () -> {
            calls.incrementAndGet();
            cancel.set(true);
            return 10;
        });
        assertEquals(1, calls.get());
    }

    @Test public void alreadyCancelledLatencyDoesNotTouchTheNetwork() {
        AtomicBoolean cancel = new AtomicBoolean(true);
        AtomicInteger calls = new AtomicInteger();
        assertEquals(-1, SpeedTest.latency(5, cancel, () -> {
            calls.incrementAndGet();
            return 10;
        }), 0);
        assertEquals(0, calls.get());
    }

    @Test public void ordinaryLatencyStillUsesTheMedian() {
        long[] values = {20, -1, 8, 12, 50};
        AtomicInteger calls = new AtomicInteger();
        assertEquals(20, SpeedTest.latency(5, new AtomicBoolean(), () -> values[calls.getAndIncrement()]), 0);
        assertEquals(5, calls.get());
    }
}
