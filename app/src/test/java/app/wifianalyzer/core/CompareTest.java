package app.wifianalyzer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

public class CompareTest {
    static Compare.Leg leg(double down, double gwMs, double extMs) {
        Compare.Leg l = new Compare.Leg();
        l.ok = true;
        l.down = down; l.up = down / 2;
        l.gwLoss = 0; l.gwMs = gwMs; l.gwJitter = 1;
        l.extLoss = 0; l.extMs = extMs; l.extJitter = 2;
        l.idleMs = extMs; l.loadedMs = extMs + 20;
        return l;
    }

    @Test public void goodOnBoth() {
        assertEquals(Compare.Verdict.BOTH_GOOD, Compare.judge(leg(500, 1, 10), leg(400, 4, 14), 500).get(0));
    }

    @Test public void reachabilityWithoutThroughputIsIncomplete() {
        for (double missing : new double[]{-1, 0, Double.NaN, Double.POSITIVE_INFINITY}) {
            Compare.Leg wired = leg(500, 1, 10), wifi = leg(450, 3, 12);
            wired.down = missing;
            List<Compare.Verdict> v = Compare.judge(wired, wifi, 500);
            assertTrue(v.contains(Compare.Verdict.INCOMPLETE));
            assertFalse(v.contains(Compare.Verdict.BOTH_GOOD));
        }
    }

    @Test public void missingUploadOrProbeCannotClaimBothGood() {
        Compare.Leg wired = leg(500, 1, 10), wifi = leg(450, 3, 12);
        wifi.up = -1;
        assertTrue(Compare.judge(wired, wifi, 500).contains(Compare.Verdict.INCOMPLETE));
        wifi.up = 100;
        wired.extLoss = -1;
        assertFalse(Compare.judge(wired, wifi, 500).contains(Compare.Verdict.BOTH_GOOD));
    }

    @Test public void fastWifiContradictsASharedLineBottleneck() {
        List<Compare.Verdict> v = Compare.judge(leg(150, 1, 10), leg(450, 4, 12), 500);
        assertTrue(v.contains(Compare.Verdict.WIRED_SLOWER));
        assertFalse(v.contains(Compare.Verdict.LINE_SLOW));
    }

    @Test public void wifiIsTheBottleneck() {
        List<Compare.Verdict> v = Compare.judge(leg(480, 1, 10), leg(60, 30, 40), 500);
        assertTrue(v.contains(Compare.Verdict.WIFI_SLOWER));
        assertTrue(v.contains(Compare.Verdict.WIFI_LAGGY));
        assertFalse(v.contains(Compare.Verdict.LINE_SLOW));
    }

    @Test public void lineIsSlowOnBoth() {
        List<Compare.Verdict> v = Compare.judge(leg(60, 1, 10), leg(55, 4, 12), 300);
        assertTrue(v.contains(Compare.Verdict.LINE_SLOW));
        assertFalse(v.contains(Compare.Verdict.WIFI_SLOWER));
    }

    @Test public void hundredMegabitCable() {
        List<Compare.Verdict> v = Compare.judge(leg(93, 1, 10), leg(350, 4, 12), 500);
        assertTrue(v.contains(Compare.Verdict.WIRED_100M));
        assertTrue(v.contains(Compare.Verdict.WIRED_SLOWER));
        assertFalse(v.contains(Compare.Verdict.LINE_SLOW));
    }

    @Test public void lineLagShowsOnTheCable() {
        Compare.Leg w = leg(300, 1, 180);
        assertTrue(Compare.judge(w, leg(280, 4, 185), 0).contains(Compare.Verdict.LINE_LAGGY));
    }

    @Test public void bufferbloat() {
        Compare.Leg w = leg(300, 1, 10);
        w.loadedMs = 250;
        assertTrue(Compare.judge(w, leg(280, 4, 12), 0).contains(Compare.Verdict.BLOAT));
    }

    @Test public void downLegs() {
        Compare.Leg dead = new Compare.Leg();
        assertEquals(Compare.Verdict.BOTH_DOWN, Compare.judge(dead, new Compare.Leg(), 0).get(0));
        assertEquals(Compare.Verdict.WIRED_DOWN, Compare.judge(dead, leg(100, 2, 10), 0).get(0));
        assertEquals(Compare.Verdict.WIFI_DOWN, Compare.judge(leg(100, 2, 10), dead, 0).get(0));
    }

    @Test public void addressKinds() {
        assertEquals(Addr.PRIVATE, Addr.kind("192.168.1.1"));
        assertEquals(Addr.PRIVATE, Addr.kind("172.20.0.1"));
        assertEquals(Addr.PUBLIC, Addr.kind("172.32.0.1"));
        assertEquals(Addr.CGNAT, Addr.kind("100.70.1.1"));
        assertEquals(Addr.PUBLIC, Addr.kind("8.8.8.8"));
        assertEquals(Addr.OTHER, Addr.kind(""));
    }
}
