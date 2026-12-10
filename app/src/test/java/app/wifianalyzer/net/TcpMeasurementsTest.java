package app.wifianalyzer.net;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class TcpMeasurementsTest {
    @Test public void successfulSeriesReportsTheEightActualAttempts() {
        AtomicInteger calls = new AtomicInteger();
        NetTools.TcpResult r = NetTools.tcpMeasurements(8, () -> { calls.incrementAndGet(); return 10; });
        assertEquals(8, calls.get());
        assertEquals(calls.get(), r.attempted);
        assertArrayEquals(new double[]{0, 10, 0}, r.values, 0);
    }

    @Test public void completelySilentTargetStopsAfterThreeAndReportsThree() {
        AtomicInteger calls = new AtomicInteger();
        NetTools.TcpResult r = NetTools.tcpMeasurements(20, () -> { calls.incrementAndGet(); return -1; });
        assertEquals(3, calls.get());
        assertEquals(calls.get(), r.attempted);
        assertArrayEquals(new double[]{100, -1, -1}, r.values, 0);
    }

    @Test public void aReplyOnTheThirdAttemptAllowsTheRemainingMeasurements() {
        long[] answers = {-1, -1, 10, 20, 30, 40, 50, 60};
        AtomicInteger calls = new AtomicInteger();
        NetTools.TcpResult r = NetTools.tcpMeasurements(8, () -> answers[calls.getAndIncrement()]);
        assertEquals(8, r.attempted);
        assertEquals(8, calls.get());
        assertArrayEquals(new double[]{25, 35, 15}, r.values, 0);
    }

    @Test public void cancelledSeriesDoesNotStartAnotherConnection() {
        AtomicInteger calls = new AtomicInteger();
        try {
            NetTools.TcpResult r = NetTools.tcpMeasurements(20, () -> {
                calls.incrementAndGet();
                Thread.currentThread().interrupt();
                return 10;
            });
            assertEquals(1, calls.get());
            assertEquals(1, r.attempted);
            assertArrayEquals(new double[]{0, 10, 0}, r.values, 0);
        } finally {
            Thread.interrupted();
        }
    }

    @Test public void alreadyCancelledSeriesOpensNoConnection() {
        AtomicInteger calls = new AtomicInteger();
        try {
            Thread.currentThread().interrupt();
            NetTools.TcpResult r = NetTools.tcpMeasurements(8, () -> { calls.incrementAndGet(); return 10; });
            assertEquals(0, calls.get());
            assertEquals(0, r.attempted);
            assertArrayEquals(new double[]{100, -1, -1}, r.values, 0);
        } finally {
            Thread.interrupted();
        }
    }
}
