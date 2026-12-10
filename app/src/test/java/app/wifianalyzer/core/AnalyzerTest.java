package app.wifianalyzer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class AnalyzerTest {
    static List<Analyzer.Sample> run(double rx, double gw, double gwBusy, double ext, double extBusy, double extLoss, int rssi) {
        List<Analyzer.Sample> l = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            Analyzer.Sample s = new Analyzer.Sample();
            boolean busy = i >= 20 && rx > 0;
            s.time = i * 1500L;
            s.bssid = "aa:bb:cc:dd:ee:01";
            s.rx = busy ? rx : 1000; s.rssi = rssi; s.link = 286; s.gwLoss = 0; s.gwMs = busy ? gwBusy : gw;
            s.extLoss = extLoss; s.extMs = busy ? extBusy : ext;
            l.add(s);
        }
        return l;
    }

    static Finding.Code top(List<Analyzer.Sample> l) {
        List<Finding> f = Analyzer.findings(l);
        return f.isEmpty() ? null : f.get(0).code;
    }

    @Test public void cases() {
        assertNull(top(run(8e6, 3, 5, 12, 20, 0, -40)));
        assertEquals(Finding.Code.SOURCE_LIMIT, top(run(8e5, 3, 5, 12, 18, 0, -40)));
        assertEquals(Finding.Code.ROUTER_LEG, top(run(5e6, 3, 120, 12, 160, 0, -40)));
        assertEquals(Finding.Code.BUFFERBLOAT, top(run(5e6, 3, 6, 12, 300, 0, -40)));
        assertEquals(Finding.Code.EXT_LOSS, top(run(8e6, 3, 5, 12, 20, 15, -40)));
        assertEquals(Finding.Code.WEAK_TIME, top(run(8e5, 3, 5, 12, 18, 0, -80)));
        assertEquals(Finding.Code.NO_DOWNLOAD, top(run(0, 3, 3, 12, 12, 0, -40)));
    }

    @Test public void trafficAndSignalDoNotSubstituteForNetworkProbes() {
        List<Analyzer.Sample> l = run(8e6, -1, -1, -1, -1, -1, -40);
        for (Analyzer.Sample s : l) s.gwLoss = -1;
        Analyzer.Summary s = new Analyzer.Summary(l);
        assertEquals(40, s.online());
        assertEquals(0, s.gatewayMeasured);
        assertEquals(0, s.internetMeasured);
        assertTrue(!s.complete());
        assertEquals(Finding.Code.NO_DATA, top(l));
    }

    @Test public void gatewayOnlyAndTooFewValidProbesAreIncomplete() {
        List<Analyzer.Sample> l = run(8e6, 3, 5, -1, -1, -1, -40);
        assertEquals(Finding.Code.NO_DATA, top(l));
        assertEquals(40, new Analyzer.Summary(l).gatewayMeasured);
        for (int i = 0; i < 3; i++) { l.get(i).extLoss = 0; l.get(i).extMs = 10; }
        assertEquals(Finding.Code.NO_DATA, top(l));
    }

    @Test public void unknownLossCannotEstablishASourceBottleneck() {
        for (Finding finding : Analyzer.findings(run(8e5, 3, 5, 12, 18, -1, -40)))
            assertTrue(finding.code != Finding.Code.SOURCE_LIMIT);
    }

    @Test public void failedProbesAreMeasuredEvidenceWhileMissingProbesAreNot() {
        List<Analyzer.Sample> l = run(8e6, 3, 5, -1, -1, 100, -40);
        assertTrue(new Analyzer.Summary(l).complete());
        assertEquals(Finding.Code.EXT_LOSS, top(l));
        l.get(0).extLoss = Double.NaN;
        assertTrue(!new Analyzer.Summary(l).complete());
    }

    @Test public void dropsAndSilentRouter() {
        List<Analyzer.Sample> l = run(8e6, 3, 5, 12, 20, 0, -40);
        l.get(3).wifi = false;
        assertEquals(Finding.Code.DROPPED, top(l));
        for (Analyzer.Sample s : l) { s.wifi = true; s.gwLoss = 100; s.gwMs = -1; }
        assertNull(top(l));
        assertEquals(Finding.Code.TOO_SHORT, top(l.subList(0, 3)));
        assertTrue(!new Analyzer.Summary(l).routerAnswers);
    }

    @Test public void slowRoamIsReported() {
        List<Analyzer.Sample> l = run(8e6, 3, 5, 12, 20, 0, -50);
        for (int i = 10; i < 18; i++) l.get(i).wifi = false;
        for (int i = 18; i < l.size(); i++) l.get(i).bssid = "aa:bb:cc:dd:ee:02";
        List<Finding> f = Analyzer.findings(l);
        boolean found = false;
        for (Finding x : f) if (x.code == Finding.Code.ROAMING_GAP) { found = true; assertEquals(1, (int) x.arg(0)); }
        assertTrue(found);
    }

    @Test public void median() {
        List<Double> v = new ArrayList<>();
        assertEquals(-1, Analyzer.median(v), 0);
        v.add(1.0); v.add(9.0); v.add(3.0); v.add(5.0);
        assertEquals(4, Analyzer.median(v), 1e-9);
    }

    @Test public void aSwitchWithoutACaughtDropIsNotAnOutage() {
        List<Analyzer.Sample> l = run(8e6, 3, 5, 12, 20, 0, -50);
        // Two samples 4 s apart on different access points, every sample connected: only a switch.
        for (int i = 20; i < l.size(); i++) { l.get(i).bssid = "aa:bb:cc:dd:ee:02"; l.get(i).time += 2500; }
        for (Finding x : Analyzer.findings(l)) assertTrue(x.code != Finding.Code.ROAMING_GAP);
        Roaming r = new Roaming();
        for (Analyzer.Sample s : l) r.offer(s.time, s.bssid, s.rssi);
        assertEquals(1, r.events().size());
        assertTrue(!r.events().get(0).sawOffline);
        assertEquals(0, r.worstDownMs());
    }

    @Test public void samplesTakenWhileTheNetworkChangedAreLeftOut() {
        List<Analyzer.Sample> l = run(8e6, 3, 5, 12, 20, 0, -50);
        for (int i = 0; i < 30; i++) { l.get(i).invalid = true; l.get(i).extMs = 900; l.get(i).extLoss = 80; }
        Analyzer.Summary s = new Analyzer.Summary(l);
        assertEquals(30, s.unreliable);
        assertEquals(10, s.online());
        // The bad figures belong to another network and must not blame this one.
        for (Finding x : Analyzer.findings(l)) assertTrue(x.code != Finding.Code.EXT_LOSS && x.code != Finding.Code.EXT_HIGH);
        boolean said = false;
        for (Finding x : Analyzer.findings(l)) if (x.code == Finding.Code.NO_DATA) said = true;
        assertTrue(said);
    }
}
