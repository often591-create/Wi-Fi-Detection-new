package app.wifianalyzer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

public class NetKeyTest {
    @Test public void sameBrandSameRouterAddressAreDifferentNetworks() {
        // Same maker prefix, same default gateway, different network name and range: two networks, two lists.
        String a = NetKey.of("Home", "aa:bb:cc:11:22:33", "192.168.1.1", "192.168.1.20");
        String b = NetKey.of("Shop", "aa:bb:cc:44:55:66", "192.168.1.1", "192.168.1.30");
        assertNotEquals(a, b);
        assertEquals(NetKey.legacy("Home", "aa:bb:cc:11:22:33", "192.168.1.1"), NetKey.legacy("Shop", "aa:bb:cc:44:55:66", "192.168.1.1"));
    }

    @Test public void sameNetworkOnAnotherAccessPointKeepsItsList() {
        assertEquals(NetKey.of("Home", "aa:bb:cc:11:22:33", "192.168.1.1", "192.168.1.20"),
                NetKey.of("Home", "dd:ee:ff:11:22:33", "192.168.1.1", "192.168.1.77"));
    }

    @Test public void hiddenNameFallsBackToTheAccessPoint() {
        assertEquals("aa:bb:cc/192.168.0.1/192.168.0", NetKey.of("<unknown ssid>", "aa:bb:cc:11:22:33", "192.168.0.1", "192.168.0.9"));
        assertEquals("?/?/?", NetKey.of(null, null, null, null));
    }
}
