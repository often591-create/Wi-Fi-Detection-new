package app.wifianalyzer.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import app.wifianalyzer.core.WifiMath;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class ScanFreshnessTest {
    private static WifiMath.Net ap(String bssid, long seenAt) {
        WifiMath.Net n = new WifiMath.Net();
        n.bssid = bssid;
        n.freq = n.center = 5180;
        n.width = 20;
        n.rssi = -50;
        n.seenAtMs = seenAt;
        return n;
    }

    @Test public void rereadingTheSameScanDoesNotExtendItsLifetime() {
        Probe.NeighbourCache cache = new Probe.NeighbourCache();
        List<WifiMath.Net> nets = Arrays.asList(ap("own", 1000), ap("near", 1000));
        assertEquals(1, cache.read("own", nets, 10_000));
        assertEquals(1, cache.read("own", nets, 590_000));
        assertEquals(-1, cache.read("own", nets, 601_000));
    }

    @Test public void missingPermissionReusesOnlyAnUnexpiredObservation() {
        Probe.NeighbourCache cache = new Probe.NeighbourCache();
        cache.read("own", Arrays.asList(ap("own", 1000), ap("near", 1000)), 10_000);
        assertEquals(1, cache.read("OWN", Collections.emptyList(), 590_000));
        assertEquals(-1, cache.read("own", Collections.emptyList(), 601_000));
        assertEquals(-1, cache.read("another-ap", Collections.emptyList(), 590_000));
    }

    @Test public void oldUnknownAndFutureNeighboursAreNotCounted() {
        Probe.NeighbourCache cache = new Probe.NeighbourCache();
        List<WifiMath.Net> nets = Arrays.asList(ap("own", 650_000), ap("recent", 640_000),
                ap("old", 1000), ap("unknown", -1), ap("future", 700_000));
        assertEquals(1, cache.read("own", nets, 650_001));
    }

    @Test public void aNewObservationRefreshesButAnOlderReplayDoesNotReplaceIt() {
        Probe.NeighbourCache cache = new Probe.NeighbourCache();
        cache.read("own", Arrays.asList(ap("own", 1000), ap("near", 1000)), 10_000);
        assertEquals(0, cache.read("own", Collections.singletonList(ap("own", 650_000)), 650_001));
        assertEquals(0, cache.read("own", Collections.singletonList(ap("own", 600_000)), 650_002));
        assertEquals(0, cache.read("own", Collections.emptyList(), 1_249_999));
        assertEquals(-1, cache.read("own", Collections.emptyList(), 1_250_000));
    }

    @Test public void timestampBoundariesUseMonotonicObservationTime() {
        assertFalse(Scanner.fresh(-1, 1000, 600_000));
        assertFalse(Scanner.fresh(1001, 1000, 600_000));
        assertTrue(Scanner.fresh(1000, 600_999, 600_000));
        assertFalse(Scanner.fresh(1000, 601_000, 600_000));
    }
}
