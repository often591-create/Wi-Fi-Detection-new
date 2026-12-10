package app.wifianalyzer.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reads Android's capability string ("[WPA2-PSK-CCMP][RSN-SAE-CCMP][ESS][WPS]") and rates it. */
public final class Security {
    private Security() { }

    public enum Kind { OPEN, OWE, OWE_TRANSITION, WEP, WPA, WPA2, WPA2_WPA3, WPA3, ENTERPRISE, UNKNOWN }

    public enum Issue {
        /** Anyone nearby can read the traffic. */
        OPEN,
        /** Broken in minutes. */
        WEP,
        /** WPA1 or TKIP only: obsolete and slow (caps 802.11n to 54 Mbps). */
        LEGACY,
        /** WPS PIN is easy to brute force on many routers. */
        WPS,
        /** WPA2-PSK only: fine, but WPA3 resists offline password guessing. */
        NO_WPA3,
        /** OWE compatibility mode also permits unencrypted connections. */
        OWE_TRANSITION,
        /** Same name with different security nearby: possibly a fake hotspot. */
        TWIN
    }

    /** 0 good, 1 note, 2 warning, 3 danger. */
    public static int severity(Issue i) {
        switch (i) {
            case OPEN: case WEP: return 3;
            case LEGACY: case TWIN: case WPS: return 2;
            default: return 1;
        }
    }

    public static Kind kind(String caps) {
        if (caps == null) return Kind.UNKNOWN;
        String c = caps.toUpperCase(Locale.US);
        if (c.contains("EAP")) return Kind.ENTERPRISE;
        // OWE is carried in an RSN element too; handle its AKM before the generic RSN fallback.
        if (c.contains("OWE_TRANSITION")) return Kind.OWE_TRANSITION;
        if (c.contains("OWE")) return Kind.OWE;
        boolean sae = c.contains("SAE"), psk = c.contains("PSK");
        if (sae && psk) return Kind.WPA2_WPA3;
        if (sae) return Kind.WPA3;
        if (c.contains("RSN") || c.contains("WPA2")) return Kind.WPA2;
        if (c.contains("WPA")) return Kind.WPA;
        if (c.contains("WEP")) return Kind.WEP;
        return Kind.OPEN;
    }

    public static List<Issue> issues(String caps) {
        List<Issue> out = new ArrayList<>();
        String c = caps == null ? "" : caps.toUpperCase(Locale.US);
        Kind k = kind(caps);
        if (k == Kind.OPEN) out.add(Issue.OPEN);
        if (k == Kind.WEP) out.add(Issue.WEP);
        // TKIP-only: no CCMP anywhere in the string.
        if (k == Kind.WPA || (c.contains("TKIP") && !c.contains("CCMP") && !c.contains("GCMP"))) out.add(Issue.LEGACY);
        if (c.contains("[WPS")) out.add(Issue.WPS);
        if (k == Kind.WPA2 && c.contains("PSK")) out.add(Issue.NO_WPA3);
        if (k == Kind.OWE_TRANSITION) out.add(Issue.OWE_TRANSITION);
        return out;
    }

    /** SSIDs broadcast nearby with more than one kind of security (open vs protected counts most). */
    public static Map<String, Boolean> twins(List<WifiMath.Net> nets) {
        Map<String, Kind> first = new HashMap<>();
        Map<String, Boolean> twin = new HashMap<>();
        for (WifiMath.Net n : nets) {
            if (n.hidden || n.ssid.isEmpty()) continue;
            Kind k = kind(n.caps);
            Kind seen = first.get(n.ssid);
            if (seen == null) first.put(n.ssid, k);
            else if (protectedKind(seen) != protectedKind(k)) twin.put(n.ssid, true);
        }
        return twin;
    }

    private static boolean protectedKind(Kind k) { return k != Kind.OPEN && k != Kind.OWE && k != Kind.OWE_TRANSITION; }

    public static int worst(List<Issue> issues) {
        int w = 0;
        for (Issue i : issues) w = Math.max(w, severity(i));
        return w;
    }
}
