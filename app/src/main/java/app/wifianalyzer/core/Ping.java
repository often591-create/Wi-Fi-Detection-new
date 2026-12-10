package app.wifianalyzer.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses the output of Android's /system/bin/ping. No Android dependency. */
public final class Ping {
    private Ping() { }

    private static final Pattern LOSS = Pattern.compile("([\\d.]+)% packet loss");
    private static final Pattern RTT = Pattern.compile("= ([\\d.]+)/([\\d.]+)/([\\d.]+)/([\\d.]+) ms");
    private static final Pattern FROM = Pattern.compile("[Ff]rom ([0-9a-fA-F.:]+)[^\\n]*(?:Time to live exceeded|ttl|TTL)");
    private static final Pattern REPLY = Pattern.compile("bytes from ([0-9a-fA-F.:]+)[^\\n]*time=([\\d.]+) ms");
    private static final Pattern TOO_BIG = Pattern.compile("(?i)message too long|frag needed|mtu = \\d+");

    /** {loss %, average ms, jitter ms}; average and jitter are -1 when nothing replied. Null if unparseable. */
    public static double[] summary(String out) {
        if (out == null) return null;
        Matcher loss = LOSS.matcher(out);
        if (!loss.find()) return null;
        Matcher rtt = RTT.matcher(out);
        boolean ok = rtt.find();
        return new double[]{Double.parseDouble(loss.group(1)),
                ok ? Double.parseDouble(rtt.group(2)) : -1, ok ? Double.parseDouble(rtt.group(4)) : -1};
    }

    /** One traceroute hop from a single TTL-limited ping: {address, ms or ""}, address "" if silent. */
    public static String[] hop(String out) {
        if (out == null) return new String[]{"", ""};
        Matcher r = REPLY.matcher(out);
        if (r.find()) return new String[]{r.group(1).replaceAll(":$", ""), r.group(2)};
        Matcher f = FROM.matcher(out);
        if (f.find()) return new String[]{f.group(1).replaceAll(":$", ""), ""};
        return new String[]{"", ""};
    }

    /** True if the output says the packet was too big (message too long / fragmentation needed). */
    public static boolean rejected(String out) {
        return out != null && TOO_BIG.matcher(out).find();
    }

    /** True if at least one reply came back. */
    public static boolean answered(String out) {
        double[] s = summary(out);
        return s != null && s[0] < 100;
    }

    /** True if a ping with "do not fragment" was rejected for size, or got no reply at all. */
    public static boolean tooBig(String out) {
        if (out == null) return true;
        if (TOO_BIG.matcher(out).find()) return true;
        double[] s = summary(out);
        return s == null || s[0] >= 100;
    }
}
