package app.wifianalyzer.core;

/** Identity of a network for the device list. No Android dependency. */
public final class NetKey {
    private NetKey() { }

    /**
     * Name + router address + address range. The first bytes of the access point's MAC only name its maker, so two
     * different networks built from the same brand and the same default router address would otherwise share a list.
     * The access point address is used only when the network name is hidden.
     */
    public static String of(String ssid, String bssid, String gateway, String ip) {
        String name = ssid == null ? "" : ssid;
        if (name.isEmpty() || name.equals("<unknown ssid>"))
            name = bssid != null && bssid.length() >= 8 ? bssid.substring(0, 8) : "?";
        String gw = gateway == null || gateway.isEmpty() ? "?" : gateway;
        String range = ip == null || ip.lastIndexOf('.') < 0 ? "?" : ip.substring(0, ip.lastIndexOf('.'));
        return name + "/" + gw + "/" + range;
    }

    /** The key used before version 4.2.3 (maker prefix of the access point + router address). */
    public static String legacy(String ssid, String bssid, String gateway) {
        String gw = gateway == null || gateway.isEmpty() ? "?" : gateway;
        String name = bssid != null && bssid.length() >= 8 ? bssid.substring(0, 8) : ssid == null ? "" : ssid;
        return name + "/" + gw;
    }
}
