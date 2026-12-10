package app.wifianalyzer.net;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

/** What the phone knows about its Wi-Fi connection right now. All calls are cheap. */
public final class NetInfo {
    private NetInfo() { }

    public static WifiManager wifi(Context c) {
        return (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }

    public static ConnectivityManager cm(Context c) {
        return (ConnectivityManager) c.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    /** The Wi-Fi network itself (not a VPN running over it), or null. */
    public static Network wifiNetwork(Context c) {
        ConnectivityManager cm = cm(c);
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities k = cm.getNetworkCapabilities(n);
            if (k != null && k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && !k.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return n;
        }
        return null;
    }

    /** The network cable (USB Ethernet adapter), or null. */
    public static Network ethernetNetwork(Context c) {
        ConnectivityManager cm = cm(c);
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities k = cm.getNetworkCapabilities(n);
            if (k != null && k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    && !k.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return n;
        }
        return null;
    }

    /** True when the phone's traffic goes over the cable by default. */
    public static boolean defaultIsWired(Context c) {
        Network a = cm(c).getActiveNetwork();
        NetworkCapabilities k = a == null ? null : cm(c).getNetworkCapabilities(a);
        return k != null && k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
    }

    public static boolean captive(Context c, Network n) {
        NetworkCapabilities k = n == null ? null : cm(c).getNetworkCapabilities(n);
        return k != null && k.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL);
    }

    public static final class Wired {
        public Network net;
        public String iface = "";
        public Link link;
        /** Negotiated speed in Mbps, -1 when the phone does not show it. */
        public int mbps = -1;
        public boolean validated;
    }

    /** The cable connection, or null when none is plugged in. */
    public static Wired wired(Context c) {
        Network n = ethernetNetwork(c);
        if (n == null) return null;
        Wired w = new Wired();
        w.net = n;
        LinkProperties p = cm(c).getLinkProperties(n);
        if (p != null && p.getInterfaceName() != null) w.iface = p.getInterfaceName();
        w.link = link(c, n);
        NetworkCapabilities k = cm(c).getNetworkCapabilities(n);
        w.validated = k != null && k.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        if (!w.iface.isEmpty()) {
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/sys/class/net/" + w.iface + "/speed"))) {
                int s = Integer.parseInt(r.readLine().trim());
                if (s > 0 && s < 1_000_000) w.mbps = s;
            } catch (Exception ignored) {
            }
        }
        return w;
    }

    public static final class Link {
        public String ip, prefix = "24", gateway, dns = "", ipv6 = "";
        public boolean ipv6Global;
    }

    /** Addresses of the Wi-Fi network, or null when Wi-Fi is not connected. */
    public static Link link(Context c) { return link(c, wifiNetwork(c)); }

    /** Addresses of a given network, or null. */
    public static Link link(Context c, Network n) {
        if (n == null) return null;
        LinkProperties p = cm(c).getLinkProperties(n);
        if (p == null) return null;
        Link l = new Link();
        for (LinkAddress a : p.getLinkAddresses()) {
            InetAddress x = a.getAddress();
            if (x instanceof Inet4Address) {
                l.ip = x.getHostAddress();
                l.prefix = String.valueOf(a.getPrefixLength());
            } else if (x instanceof Inet6Address && !x.isLinkLocalAddress()) {
                l.ipv6 = strip(x.getHostAddress());
                l.ipv6Global = true;
            }
        }
        for (RouteInfo r : p.getRoutes())
            if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) l.gateway = r.getGateway().getHostAddress();
        StringBuilder dns = new StringBuilder();
        for (InetAddress a : p.getDnsServers()) dns.append(dns.length() == 0 ? "" : " ").append(strip(a.getHostAddress()));
        l.dns = dns.toString();
        return l.ip == null && l.ipv6.isEmpty() ? null : l;
    }

    private static String strip(String a) {
        int i = a.indexOf('%');
        return i < 0 ? a : a.substring(0, i);
    }

    /** Router address of the Wi-Fi network: "" if unknown, null if Wi-Fi is not connected. */
    public static String gateway(Context c) {
        Link l = link(c);
        if (l == null) return wifiNetwork(c) == null ? null : "";
        return l.gateway == null ? "" : l.gateway;
    }

    /** True when the default network is neither this Wi-Fi nor a VPN (Android moved traffic elsewhere). */
    public static boolean bypassed(Context c) {
        ConnectivityManager cm = cm(c);
        Network wifi = wifiNetwork(c), active = cm.getActiveNetwork();
        if (wifi == null || active == null || wifi.equals(active)) return false;
        NetworkCapabilities k = cm.getNetworkCapabilities(active);
        return k == null || !k.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
    }

    /**
     * A fingerprint of which network carries the default traffic, which one is the Wi-Fi and where its router is.
     * Two different values around a test mean the phone switched network while it ran, so the figures are not
     * about one network. Moving to another access point of the same Wi-Fi does not change it.
     */
    public static String route(Context c) {
        Network a = cm(c).getActiveNetwork(), w = wifiNetwork(c);
        return (a == null ? "-" : a.toString()) + "|" + (w == null ? "-" : w.toString()) + "|" + gateway(c);
    }

    public static boolean metered(Context c) { return cm(c).isActiveNetworkMetered(); }

    public static final int VIA_NONE = 0, VIA_WIFI = 1, VIA_CELL = 2, VIA_ETHERNET = 3, VIA_OTHER = 4;

    /** Which kind of network carries the default traffic, i.e. what a speed test without an explicit network measures. */
    public static int via(Context c) {
        ConnectivityManager cm = cm(c);
        Network n = cm.getActiveNetwork();
        if (n == null) return VIA_NONE;
        NetworkCapabilities k = cm.getNetworkCapabilities(n);
        if (k == null) return VIA_OTHER;
        if (k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return VIA_WIFI;
        if (k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return VIA_ETHERNET;
        if (k.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return VIA_CELL;
        return VIA_OTHER;
    }

    public static final class Conn {
        public boolean connected;
        public String ssid = "", bssid = "";
        public int rssi = -127, link = -1, tx = -1, rx = -1, freq, standard = -1;
        /** The system hid the network name and MAC (no location access). */
        public boolean hidden;
    }

    @SuppressWarnings("deprecation")
    public static Conn conn(Context c) {
        Conn x = new Conn();
        WifiInfo i = wifi(c).getConnectionInfo();
        if (i == null || wifiNetwork(c) == null) return x;
        x.rssi = i.getRssi();
        if (x.rssi <= -127 || x.rssi >= 0) { x.rssi = -127; return x; }
        x.connected = true;
        x.link = i.getLinkSpeed();
        x.freq = i.getFrequency();
        String s = i.getSSID();
        if (s != null && s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
        x.hidden = s == null || "<unknown ssid>".equals(s);
        x.ssid = x.hidden ? "" : s;
        x.bssid = i.getBSSID() == null ? "" : i.getBSSID();
        if ("02:00:00:00:00:00".equals(x.bssid)) { x.bssid = ""; x.hidden = true; }
        if (Build.VERSION.SDK_INT >= 29) {
            x.tx = i.getTxLinkSpeedMbps();
            x.rx = i.getRxLinkSpeedMbps();
        }
        if (Build.VERSION.SDK_INT >= 30) x.standard = i.getWifiStandard();
        return x;
    }

    /** Wi-Fi generation from Android's standard constants: 4, 5, 6, 7 or 0 if unknown. */
    public static int generation(int standard) {
        switch (standard) {
            case 4: return 4;   // 802.11n
            case 5: return 5;   // 802.11ac
            case 6: return 6;   // 802.11ax
            case 8: return 7;   // 802.11be
            default: return 0;
        }
    }

    /** Network identity for the device list: name, router address and address range. */
    public static String networkKey(Context c) {
        Conn k = conn(c);
        Link l = link(c);
        return app.wifianalyzer.core.NetKey.of(k.ssid, k.bssid, l == null ? null : l.gateway, l == null ? null : l.ip);
    }

    /** The key older versions used; kept only to carry existing device lists over. */
    public static String legacyNetworkKey(Context c) {
        Conn k = conn(c);
        Link l = link(c);
        return app.wifianalyzer.core.NetKey.legacy(k.ssid, k.bssid, l == null ? null : l.gateway);
    }
}
