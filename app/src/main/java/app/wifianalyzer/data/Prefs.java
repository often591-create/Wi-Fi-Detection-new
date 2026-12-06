package app.wifianalyzer.data;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;

/** User settings, with defaults suited to Taiwan. */
public final class Prefs {
    private Prefs() { }

    public static final String DEFAULT_TARGETS = "168.95.1.1,1.1.1.1,8.8.8.8";
    public static final String DEFAULT_DNS_HOSTS = "www.google.com,www.cloudflare.com,www.hinet.net";
    public static final String DEFAULT_SPEED_SERVER = "https://speed.cloudflare.com";

    public static SharedPreferences get(Context c) {
        return c.getApplicationContext().getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    private static List<String> list(Context c, String key, String def) {
        List<String> out = new ArrayList<>();
        for (String s : get(c).getString(key, def).split("[,\\s]+")) if (!s.isEmpty()) out.add(s.trim());
        if (out.isEmpty()) for (String s : def.split(",")) out.add(s);
        return out;
    }

    /** Hosts used to judge the internet leg; the first that answers is used. */
    public static List<String> targets(Context c) { return list(c, "targets", DEFAULT_TARGETS); }

    public static List<String> dnsHosts(Context c) { return list(c, "dnsHosts", DEFAULT_DNS_HOSTS); }

    public static String speedServer(Context c) {
        String s = get(c).getString("speedServer", DEFAULT_SPEED_SERVER).trim();
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    public static boolean monitorOn(Context c) { return get(c).getBoolean("monitor", false); }

    public static void monitorOn(Context c, boolean on) { get(c).edit().putBoolean("monitor", on).apply(); }

    /** Keep checking every minute with the screen off (costs battery) instead of letting the system space checks out. */
    public static boolean preciseOff(Context c) { return get(c).getBoolean("preciseOff", false); }

    /** Professional mode shows the survey tab, all network tools and raw measurements. */
    public static boolean pro(Context c) { return get(c).getBoolean("pro", true); }

    /** dB added to this phone's Wi-Fi readings in surveys so they match a reference device; 0 = not calibrated. */
    public static int calibration(Context c) { return get(c).getInt("calib", 0); }

    /** Settings that belong to the user rather than the phone, carried in backups. */
    public static final String[] PORTABLE = {"rCompany", "rTech", "rContact", "rLogo", "pro"};

    public static boolean modeChosen(Context c) { return get(c).contains("pro"); }

    public static boolean lowLatency(Context c) { return get(c).getBoolean("lowLatency", false); }

    /** Mask MAC, IP, network names and coordinates when sharing. */
    public static boolean redact(Context c) { return get(c).getBoolean("redact", true); }

    public static int keepDays(Context c) { return get(c).getInt("keepDays", 30); }

    public static void put(Context c, String key, Object v) {
        SharedPreferences.Editor e = get(c).edit();
        if (v instanceof Boolean) e.putBoolean(key, (Boolean) v);
        else if (v instanceof Integer) e.putInt(key, (Integer) v);
        else if (v instanceof Long) e.putLong(key, (Long) v);
        else e.putString(key, String.valueOf(v));
        e.apply();
    }
}
