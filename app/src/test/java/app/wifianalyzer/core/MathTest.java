package app.wifianalyzer.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class MathTest {
    static WifiMath.Net net(String bssid, int freq, int center, int width, int rssi) {
        WifiMath.Net n = new WifiMath.Net();
        n.bssid = bssid; n.ssid = bssid; n.freq = freq; n.center = center; n.width = width; n.rssi = rssi;
        return n;
    }

    @Test public void channels() {
        assertEquals(1, WifiMath.channel(2412));
        assertEquals(14, WifiMath.channel(2484));
        assertEquals(36, WifiMath.channel(5180));
        assertEquals(165, WifiMath.channel(5825));
        assertEquals(5, WifiMath.channel(5975));
        assertEquals(WifiMath.BAND_6, WifiMath.band(5975));
        assertEquals(5180, WifiMath.frequency(WifiMath.BAND_5, 36));
        assertTrue(WifiMath.dfs(100));
        assertFalse(WifiMath.dfs(149));
    }

    @Test public void overlapUsesWidth() {
        WifiMath.Net a = net("a", 5180, 5210, 80, -50), b = net("b", 5240, 5240, 20, -50), c = net("c", 5745, 5745, 20, -50);
        assertEquals(20, WifiMath.overlap(a, b), 1e-9);
        assertEquals(0, WifiMath.overlap(a, c), 1e-9);
        List<WifiMath.Net> nets = Arrays.asList(a, b, c);
        assertEquals(1, WifiMath.neighbours(nets, a, -75));
    }

    @Test public void rankAvoidsBusySpectrum() {
        List<WifiMath.Net> nets = new ArrayList<>();
        nets.add(net("x", 5180, 5210, 80, -45));     // occupies 36–48
        List<WifiMath.Choice> r = WifiMath.rank(nets, WifiMath.BAND_5, 80, false, null);
        assertEquals(149, r.get(0).channel);
        assertEquals(36, r.get(r.size() - 1).channel);
        for (WifiMath.Choice ch : r) assertFalse(ch.dfs);
        List<WifiMath.Choice> withDfs = WifiMath.rank(nets, WifiMath.BAND_5, 80, true, null);
        assertTrue(withDfs.size() > r.size());
        List<WifiMath.Choice> two = WifiMath.rank(nets, WifiMath.BAND_24, 20, false, null);
        assertEquals(3, two.size());
        assertEquals(9, WifiMath.rank(new ArrayList<>(), WifiMath.BAND_5, 20, false, null).size());
    }

    @Test public void security() {
        assertEquals(Security.Kind.WPA2_WPA3, Security.kind("[WPA2-PSK-CCMP][RSN-PSK+SAE-CCMP][ESS]"));
        assertEquals(Security.Kind.OPEN, Security.kind("[ESS]"));
        assertTrue(Security.issues("[WPA2-PSK-CCMP][ESS][WPS]").contains(Security.Issue.WPS));
        assertTrue(Security.issues("[WPA-PSK-TKIP][ESS]").contains(Security.Issue.LEGACY));
        assertTrue(Security.issues("[WPA2-PSK-CCMP][ESS]").contains(Security.Issue.NO_WPA3));
        assertEquals(3, Security.worst(Security.issues("[WEP][ESS]")));
        WifiMath.Net a = net("1", 2412, 2412, 20, -50), b = net("2", 2437, 2437, 20, -60);
        a.ssid = b.ssid = "Cafe"; a.caps = "[WPA2-PSK-CCMP][ESS]"; b.caps = "[ESS]";
        assertTrue(Security.twins(Arrays.asList(a, b)).containsKey("Cafe"));
    }

    @Test public void cell() {
        assertEquals("B3 FDD", CellMath.lte(1575)[0]);
        assertEquals("1842.5/1747.5 MHz", CellMath.lte(1575)[1]);
        assertNull(CellMath.lte(70000));
        assertEquals(3500.0, CellMath.nrMhz(633334), 0.02);
        assertEquals("n78", CellMath.nrBands(3500));
        assertEquals("n41/n7", CellMath.nrBands(2650));
        assertEquals("n28", CellMath.nrBands(CellMath.nrMhz(152690)));
        assertEquals(0, CellMath.rsrpLevel(-75));
        assertEquals(4, CellMath.rssiLevel(-90));
        assertEquals(12.5, CellMath.sinrDb(125, 29), 1e-9);
    }

    @Test public void ping() {
        double[] r = Ping.summary("10 packets transmitted, 0 received, 100% packet loss");
        assertNotNull(r);
        assertEquals(100, r[0], 0);
        assertEquals(-1, r[1], 0);
        r = Ping.summary("10 packets transmitted, 9 received, 10% packet loss\nrtt min/avg/max/mdev = 1/2.5/4/0.5 ms");
        assertArrayEquals(new double[]{10, 2.5, 0.5}, r, 1e-9);
        assertArrayEquals(new String[]{"192.168.1.1", ""},
                Ping.hop("PING 1.1.1.1 (1.1.1.1) 56(84) bytes of data.\nFrom 192.168.1.1: icmp_seq=1 Time to live exceeded\n"));
        assertArrayEquals(new String[]{"1.1.1.1", "5.21"},
                Ping.hop("64 bytes from 1.1.1.1: icmp_seq=1 ttl=57 time=5.21 ms\n"));
        assertTrue(Ping.tooBig("ping: local error: message too long, mtu=1500"));
        assertFalse(Ping.tooBig("1 packets transmitted, 1 received, 0% packet loss\nrtt min/avg/max/mdev = 5/5/5/0 ms"));
    }

    @Test public void dns() {
        byte[] q = Dns.query(0x1234, "www.example.com");
        assertEquals(0x12, q[0]);
        assertEquals(17 + 12 + 4, q.length);
        byte[] reply = Arrays.copyOf(q, q.length);
        reply[2] = (byte) 0x81; reply[3] = (byte) 0x80; reply[7] = 2;
        assertArrayEquals(new int[]{0, 2}, Dns.reply(reply, reply.length, 0x1234));
        assertNull(Dns.reply(q, q.length, 0x1234));
    }

    @Test public void csvAndRedact() {
        assertEquals("a,\"b,c\",\"d\"\"e\"\r\n", Csv.line("a", "b,c", "d\"e"));
        assertEquals(Arrays.asList("a", "b,c", "d\"e"), Csv.split("a,\"b,c\",\"d\"\"e\""));
        String s = Redact.text("AP aa:bb:cc:dd:ee:ff at 192.168.1.23, 24.987654 121.123456 on MyHome", Arrays.asList("MyHome"));
        assertEquals("AP aa:bb:cc:xx:xx:xx at 192.168.1.x, 24.98 121.12 on My****", s);
    }

    @Test public void idw() {
        List<Idw.Point> p = Arrays.asList(new Idw.Point(0, 0, -40), new Idw.Point(1, 0, -80));
        assertEquals(-60, Idw.at(p, 0.5, 0, 1, 2), 1e-9);
        assertEquals(-40, Idw.at(p, 0, 0, 1, 2), 1e-9);
        assertTrue(Double.isNaN(Idw.at(p, 0.5, 1, 1, 0.2)));
        assertEquals(6, Idw.grid(p, 3, 2, 1, 2).length);
    }

    @Test public void roaming() {
        Roaming r = new Roaming();
        r.offer(0, "aa:bb:cc:dd:ee:01", -60);
        r.offer(1000, "02:00:00:00:00:00", -60);
        r.offer(2000, null, -127);
        r.offer(5000, "aa:bb:cc:dd:ee:02", -50);
        assertEquals(1, r.events().size());
        // gap = spacing between the last sample on the old AP and the first on the new one (an upper bound);
        // down = the span in which samples were actually caught disconnected (a lower bound).
        assertEquals(5000, r.events().get(0).gapMs);
        assertTrue(r.events().get(0).sawOffline);
        assertEquals(0, r.events().get(0).downMs);   // a single disconnected sample proves no duration
    }

    @Test public void roamingOutageSpan() {
        Roaming r = new Roaming();
        r.offer(0, "aa:bb:cc:dd:ee:01", -60);
        r.offer(1500, null, -127);
        r.offer(3000, null, -127);
        r.offer(4500, null, -127);
        r.offer(6000, "aa:bb:cc:dd:ee:02", -50);
        assertEquals(3000, r.events().get(0).downMs);
        assertEquals(3000, r.worstDownMs());
    }

    @Test public void fmt() {
        assertEquals("1.5 MB", Fmt.size(1_500_000));
        assertEquals("1:01:05", Fmt.clock(3665));
        assertEquals("12 ms", Fmt.ms(12.4));
        assertEquals("-", Fmt.ms(-1));
    }

    private static WifiMath.Net widthOf(int freq, int code, int c0, int c1) {
        WifiMath.Net n = new WifiMath.Net();
        n.freq = freq;
        WifiMath.setWidth(n, code, c0, c1);
        return n;
    }

    @Test public void channelWidthFromScanResult() {
        WifiMath.Net n = widthOf(5180, 0, 0, 0);
        assertEquals(20, n.width);
        assertEquals(5180, n.center);
        n = widthOf(5180, 2, 5210, 0);
        assertEquals(80, n.width);
        assertEquals(5210, n.center);
        // 160 MHz as reported by most drivers: primary 80 MHz block, plus the middle of the whole channel 40 MHz away.
        n = widthOf(5180, 3, 5210, 5250);
        assertEquals(160, n.width);
        assertEquals(5250, n.center);
        assertEquals(0, n.center2);
        // The same channel signalled as 80+80 with touching blocks is still one 160 MHz channel.
        n = widthOf(5180, 4, 5210, 5290);
        assertEquals(160, n.width);
        assertEquals(5250, n.center);
        assertEquals(0, n.center2);
    }

    @Test public void trueEightyPlusEightyKeepsTwoBlocks() {
        WifiMath.Net n = widthOf(5180, 4, 5210, 5775);
        assertEquals(80, n.width);
        assertEquals(5210, n.center);
        assertEquals(5775, n.center2);
        assertEquals(5170, n.low(), 0);
        assertEquals(5250, n.high(), 0);
        assertEquals(5735, n.low2(), 0);
        // A network on the second block overlaps; one in between does not.
        WifiMath.Net onSecond = widthOf(5745, 0, 0, 0);
        WifiMath.Net between = widthOf(5500, 1, 5510, 0);
        assertEquals(20, WifiMath.overlap(n, onSecond), 0);
        assertEquals(0, WifiMath.overlap(n, between), 0);
        // Interference counts the second block too.
        onSecond.rssi = -60;
        assertTrue(WifiMath.interference(java.util.Arrays.asList(onSecond), 5735, 5815, null) > 0);
        assertEquals(0, WifiMath.interference(java.util.Arrays.asList(onSecond), 5400, 5600, null), 0);
    }
}
