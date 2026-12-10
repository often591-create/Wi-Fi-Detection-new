package app.wifianalyzer.net;

import static org.junit.Assert.*;

import app.wifianalyzer.core.Finding;
import app.wifianalyzer.core.Judge;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** The gateway and external leg must describe the same network and measurement method. */
public class GatewayMeasurementsTest {
    private static double[] foreignPing() {
        fail("A bound gateway must never fall back to the default network's ping");
        return null;
    }

    private static boolean has(Judge.Net n, Finding.Code code) {
        for (Finding f : Judge.network(n)) if (f.code == code) return true;
        return false;
    }

    @Test public void boundGatewaySelectsARespondingPortAndKeepsItsActualCount() {
        List<Integer> ports = new ArrayList<>();
        Probe.GatewayResult result = Probe.gateway(true, 20, GatewayMeasurementsTest::foreignPing, port -> {
            ports.add(port);
            return port == 80 ? new NetTools.TcpResult(new double[]{100, -1, -1}, 3)
                    : new NetTools.TcpResult(new double[]{25, 12, 3}, 8);
        });
        Judge.Net n = new Judge.Net();
        assertNotNull(result);
        result.applyTo(n);
        assertEquals(Arrays.asList(80, 443), ports);
        assertEquals(8, n.gwSamples); // Neither the request's 20 nor both ports' combined 11.
        assertTrue(n.gwTcpMethod);
        assertEquals(25, n.gwLoss, 0);
        assertEquals(12, n.gwAvg, 0);
        assertEquals(3, n.gwJitter, 0);
    }

    @Test public void silentBoundGatewayCannotBorrowAnotherInterfaceToBlameTheIsp() {
        List<Integer> ports = new ArrayList<>();
        Probe.GatewayResult result = Probe.gateway(true, 10, GatewayMeasurementsTest::foreignPing, port -> {
            ports.add(port);
            return new NetTools.TcpResult(new double[]{100, -1, -1}, 3);
        });
        assertNull(result);
        assertEquals(Arrays.asList(80, 443, 53), ports);
        for (boolean bypassed : new boolean[]{false, true}) {
            Judge.Net n = new Judge.Net();
            n.internet = false;
            n.bypassed = bypassed;
            // Stable Wi-Fi and Ethernet with the same gateway address do not set invalid.
            n.invalid = false;
            assertEquals(-1, n.gwLoss, 0);
            assertEquals(-1, n.gwAvg, 0);
            assertEquals(0, n.gwSamples);
            assertTrue(has(n, Finding.Code.NO_INTERNET_UNKNOWN));
            assertFalse(has(n, Finding.Code.NO_INTERNET_ISP));
            assertFalse(has(n, Finding.Code.ROUTER_UNSTABLE));
        }
    }

    @Test public void defaultNetworkKeepsTheExistingIcmpMeasurement() {
        Probe.GatewayResult result = Probe.gateway(false, 20, () -> new double[]{5, 7, 2}, port -> {
            fail("The normal ICMP path should not change");
            return null;
        });
        Judge.Net n = new Judge.Net();
        assertNotNull(result);
        result.applyTo(n);
        assertFalse(n.gwTcpMethod);
        assertEquals(20, n.gwSamples);
        assertEquals(5, n.gwLoss, 0);
        assertEquals(7, n.gwAvg, 0);
        assertEquals(2, n.gwJitter, 0);
    }

    @Test public void missingDefaultPingStillMeansNoMeasurement() {
        assertNull(Probe.gateway(false, 20, () -> null, port -> {
            fail("The normal ICMP path should not change");
            return null;
        }));
    }

    @Test public void tcpFailuresCannotBeExplainedAwayAsLowPriorityIcmp() {
        Probe.GatewayResult result = Probe.gateway(true, 8, GatewayMeasurementsTest::foreignPing,
                port -> new NetTools.TcpResult(new double[]{25, 100, 0}, 8));
        Judge.Net n = new Judge.Net();
        assertNotNull(result);
        result.applyTo(n);
        assertFalse(Probe.needsRouterTcpCheck(n));
        assertTrue(has(n, Finding.Code.ROUTER_UNSTABLE));
        assertFalse(has(n, Finding.Code.ROUTER_SLOW_PING));
        for (Finding f : Judge.network(n))
            if (f.code == Finding.Code.ROUTER_UNSTABLE) assertEquals(1, f.arg(3), 0);
    }

    @Test public void poorIcmpStillAllowsTheExistingTcpCrossCheck() {
        Judge.Net n = new Judge.Net();
        n.gwLoss = 25;
        n.gwAvg = 100;
        assertTrue(Probe.needsRouterTcpCheck(n));
        for (Finding f : Judge.network(n))
            if (f.code == Finding.Code.ROUTER_UNSTABLE) assertEquals(0, f.arg(3), 0);
        n.gwTcp = 1;
        assertTrue(has(n, Finding.Code.ROUTER_SLOW_PING));
        assertFalse(has(n, Finding.Code.ROUTER_UNSTABLE));
    }

    @Test public void externalFindingsAlsoPreserveTheirMeasurementMethod() {
        for (boolean tcp : new boolean[]{false, true}) {
            Judge.Net n = new Judge.Net();
            n.extLoss = 25;
            n.extAvg = 200;
            n.extJitter = 45;
            n.extTcp = tcp;
            assertTrue(has(n, Finding.Code.EXT_SLOW));
            for (Finding f : Judge.network(n)) if (f.code == Finding.Code.EXT_SLOW) {
                assertEquals(25, f.arg(0), 0);
                assertEquals(200, f.arg(1), 0);
                assertEquals(45, f.arg(2), 0);
                assertEquals(tcp ? 1 : 0, f.arg(3), 0);
            }
        }
    }

    @Test public void cancelledGatewayDoesNotStartTheNextPort() {
        List<Integer> ports = new ArrayList<>();
        try {
            assertNull(Probe.gateway(true, 20, GatewayMeasurementsTest::foreignPing, port -> {
                ports.add(port);
                Thread.currentThread().interrupt();
                return new NetTools.TcpResult(new double[]{100, -1, -1}, 1);
            }));
            assertEquals(Arrays.asList(80), ports);
        } finally {
            Thread.interrupted();
        }
    }
}
