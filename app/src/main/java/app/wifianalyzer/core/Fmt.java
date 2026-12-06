package app.wifianalyzer.core;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Number, size and time formatting that does not depend on the phone's language. */
public final class Fmt {
    private Fmt() { }

    public static String size(long bytes) {
        if (bytes >= 1_000_000_000L) return String.format(Locale.US, "%.2f GB", bytes / 1e9);
        if (bytes >= 1_000_000L) return String.format(Locale.US, "%.1f MB", bytes / 1e6);
        return String.format(Locale.US, "%.0f KB", bytes / 1e3);
    }

    /** Bytes per second as MB/s or KB/s. */
    public static String rate(double bytesPerSecond) {
        return bytesPerSecond >= 1e6 ? String.format(Locale.US, "%.1f MB/s", bytesPerSecond / 1e6)
                : Math.round(bytesPerSecond / 1e3) + " KB/s";
    }

    public static String mbps(double bitsPerSecond) {
        return String.format(Locale.US, bitsPerSecond >= 1e8 ? "%.0f Mbps" : "%.1f Mbps", bitsPerSecond / 1e6);
    }

    public static String ms(double v) { return v < 0 ? "-" : Math.round(v) + " ms"; }

    public static String pct(double v) { return v < 0 ? "-" : Math.round(v) + "%"; }

    public static String one(double v) { return String.format(Locale.US, "%.1f", v); }

    /** "1:05:09" or "5:09". */
    public static String clock(long seconds) {
        long h = seconds / 3600, m = seconds % 3600 / 60, s = seconds % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s) : String.format(Locale.US, "%d:%02d", m, s);
    }

    public static String time(long millis) { return pattern("HH:mm:ss", millis, null); }

    public static String dateTime(long millis) { return pattern("yyyy-MM-dd HH:mm", millis, null); }

    public static String fileStamp(long millis) { return pattern("yyyy-MM-dd_HH-mm-ss", millis, null); }

    /** ISO 8601 with offset (+0800 form; the XXX pattern needs Android 7), for CSV files read by other programs. */
    public static String iso(long millis) { return pattern("yyyy-MM-dd'T'HH:mm:ssZ", millis, null); }

    static String pattern(String p, long millis, TimeZone zone) {
        SimpleDateFormat f = new SimpleDateFormat(p, Locale.US);
        if (zone != null) f.setTimeZone(zone);
        return f.format(new Date(millis));
    }
}
