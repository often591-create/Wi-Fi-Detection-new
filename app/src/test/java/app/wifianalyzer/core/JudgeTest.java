package app.wifianalyzer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class JudgeTest {
    static Judge.Net good() {
        Judge.Net n = new Judge.Net();
        n.rssi = -45; n.link = 286; n.linkBaseline = 286; n.neighbours = 1;
        n.gwLoss = 0; n.gwAvg = 3; n.gwJitter = 1; n.extLoss = 0; n.extAvg = 12; n.extJitter = 2; n.dns = 20;
        return n;
    }

    static Finding.Code top(Judge.Net n) {
        List<Finding> f = Judge.network(n);
        Collections.sort(f);
        return f.isEmpty() ? null : f.get(0).code;
    }

    @Test public void healthyNetworkHasNoFindings() {
        assertTrue(Judge.network(good()).isEmpty());
        assertEquals(100, Judge.health(Judge.network(good())));
    }

    @Test public void blamesTheRightLeg() {
        Judge.Net n = good(); n.gwLoss = 30; n.extLoss = 30;
        assertEquals(Finding.Code.ROUTER_UNSTABLE, top(n));
        n = good(); n.internet = false; n.extLoss = -1; n.extAvg = -1;
        assertEquals(Finding.Code.NO_INTERNET_ISP, top(n));
        n = good(); n.extAvg = 400;
        assertEquals(Finding.Code.EXT_SLOW, top(n));
    }

    @Test public void routerThatBlocksPingIsNotAFault() {
        Judge.Net n = good(); n.gwLoss = 100; n.gwAvg = -1;
        assertTrue(Judge.network(n).isEmpty());
    }

    @Test public void silentRouterIsNotBlamed() {
        Judge.Net n = good(); n.internet = false; n.extAvg = -1; n.extLoss = -1; n.gwLoss = 100; n.gwAvg = -1; n.gwSilent = true;
        assertEquals(Finding.Code.NO_INTERNET_UNKNOWN, top(n));
        assertEquals(1, Judge.network(n).size());
    }

    @Test public void slowPingButFastTcpIsOnlyAHint() {
        Judge.Net n = good(); n.gwLoss = 20; n.gwAvg = 80; n.gwTcp = 4;
        assertEquals(Finding.Code.ROUTER_SLOW_PING, top(n));
        assertFalse(Judge.laggy(Judge.network(n)));
        n.gwTcp = -1;
        assertEquals(Finding.Code.ROUTER_UNSTABLE, top(n));
    }

    @Test public void hintsNeedCompany() {
        Judge.Net n = good(); n.neighbours = 5;
        assertFalse(Judge.laggy(Judge.network(n)));
        n.link = 50;
        assertTrue(Judge.laggy(Judge.network(n)));
        n = good(); n.bypassed = true;
        assertFalse(Judge.laggy(Judge.network(n)));
    }

    @Test public void gateDebouncesAndCoolsDown() {
        Judge.Gate g = new Judge.Gate();
        assertFalse(g.offer(true, 0));
        assertTrue(g.offer(true, 15000));
        assertFalse(g.offer(true, 30000));
        assertFalse(g.offer(true, 190000));
        assertTrue(g.offer(true, 196000));
        g = new Judge.Gate();
        assertFalse(g.offer(true, 0));
        assertFalse(g.offer(false, 1));
        assertTrue(g.offer(true, 2));
    }

    @Test public void phone() {
        Judge.Phone p = new Judge.Phone();
        assertTrue(Judge.phone(p).isEmpty());
        p.thermal = 3;
        assertTrue(Judge.phone(p).get(0).serious());
    }

    @Test public void betterAndPoor() {
        double[] slow = {0, 300, 5}, fine = {0, 20, 2};
        assertTrue(Judge.poor(slow));
        assertFalse(Judge.poor(fine));
        assertSame(fine, Judge.better(slow, fine));
        assertSame(slow, Judge.better(null, slow));
    }

    @Test public void captivePortalWins() {
        Judge.Net n = good();
        n.captive = true;
        n.internet = false;
        assertEquals(Finding.Code.CAPTIVE, top(n));
    }

    @Test public void bandHintOnlyWithAStrongOtherBand() {
        Judge.Net n = good();
        n.on24 = true;
        n.otherBandRssi = -80;
        assertTrue(Judge.network(n).isEmpty());
        n.otherBandRssi = -60;
        assertEquals(Finding.Code.BAND_HINT, top(n));
        assertFalse(Judge.laggy(Judge.network(n)));
    }

    @Test public void doubleNatIsOnlyAHint() {
        Judge.Net n = good();
        n.doubleNat = true;
        assertEquals(Finding.Code.DOUBLE_NAT, top(n));
        assertFalse(Judge.network(n).get(0).serious());
    }

    @Test public void wiredHasNoRadioFindings() {
        Judge.Net n = good();
        n.wired = true;
        n.rssi = -127;
        n.link = -1;
        n.neighbours = -1;
        assertTrue(Judge.network(n).isEmpty());
    }

    @Test public void nothingMeasuredIsNotHealthy() {
        Judge.Net n = new Judge.Net();
        List<Finding> f = Judge.network(n);
        assertTrue(Judge.noData(f));
        assertTrue(!f.get(0).serious());
    }

    @Test public void aTestAcrossANetworkSwitchGivesNoVerdict() {
        Judge.Net n = new Judge.Net();
        n.gwLoss = 0; n.gwAvg = 3; n.extLoss = 0; n.extAvg = 20;
        assertTrue(!Judge.noData(Judge.network(n)));
        n.invalid = true;
        List<Finding> f = Judge.network(n);
        assertEquals(1, f.size());
        assertEquals(Finding.Code.NO_DATA, f.get(0).code);
        assertTrue(Judge.noData(f));
    }

    @Test public void aRealProblemBeatsMissingData() {
        Judge.Net n = new Judge.Net();
        n.rssi = -85;
        assertTrue(!Judge.noData(Judge.network(n)));
    }

    @Test public void someTargetsSilentIsReportedAsPartial() {
        Judge.Net n = new Judge.Net();
        n.gwLoss = 0; n.gwAvg = 3; n.extLoss = 0; n.extAvg = 20;
        n.extTargets = 2; n.extSilent = 1;
        boolean found = false;
        for (Finding x : Judge.network(n)) if (x.code == Finding.Code.EXT_PARTIAL) { found = true; assertTrue(!x.serious()); }
        assertTrue(found);
        n.extSilent = 2;
        for (Finding x : Judge.network(n)) assertTrue(x.code != Finding.Code.EXT_PARTIAL);
    }
}
