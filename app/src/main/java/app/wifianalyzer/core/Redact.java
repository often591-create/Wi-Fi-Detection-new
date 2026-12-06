package app.wifianalyzer.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Masks identifying details before a report leaves the phone. No Android dependency. */
public final class Redact {
    private Redact() { }

    private static final Pattern MAC = Pattern.compile("\\b([0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}):[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}\\b");
    private static final Pattern IPV4 = Pattern.compile("\\b((?:\\d{1,3}\\.){3})\\d{1,3}\\b");
    private static final Pattern COORD = Pattern.compile("(?<![\\d.])(-?\\d{1,3}\\.\\d{2})\\d{2,}(?![\\d.])");

    /** Keeps the vendor prefix of MAC addresses, the network part of IPs and two decimals of coordinates. */
    public static String text(String s, Iterable<String> ssids) {
        String out = MAC.matcher(s).replaceAll("$1:xx:xx:xx");
        out = IPV4.matcher(out).replaceAll("$1x");
        out = COORD.matcher(out).replaceAll("$1");
        if (ssids != null)
            for (String name : ssids)
                if (name != null && name.length() >= 2) out = out.replace(name, ssid(name));
        return out;
    }

    /** "MyHome5G" becomes "My******". */
    public static String ssid(String name) {
        int keep = Math.min(2, name.length());
        StringBuilder b = new StringBuilder(name.substring(0, keep));
        for (int i = keep; i < name.length(); i++) b.append('*');
        return b.toString();
    }

    public static boolean looksLikeMac(String s) {
        Matcher m = MAC.matcher(s);
        return m.matches();
    }
}
