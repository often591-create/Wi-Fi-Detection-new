package app.wifianalyzer.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Wired against Wi-Fi on the same router. The cable takes Wi-Fi out of the picture, so the
 * difference between the two legs shows whether a problem is the Wi-Fi or the line behind the router.
 */
public final class Compare {
    private Compare() { }

    /** One leg's measurements; -1 means not measured. */
    public static final class Leg {
        public boolean ok;
        public double gwLoss = -1, gwMs = -1, gwJitter = -1;
        public double extLoss = -1, extMs = -1, extJitter = -1;
        public double down = -1, up = -1, idleMs = -1, loadedMs = -1;
    }

    public enum Verdict {
        BOTH_DOWN, WIRED_DOWN, WIFI_DOWN, WIFI_SLOWER, WIFI_LAGGY, WIRED_SLOWER, WIRED_100M,
        LINE_SLOW, LINE_LAGGY, BLOAT, INCOMPLETE, BOTH_GOOD
    }

    /**
     * Verdicts, most important first. {@code planMbps} is the subscribed download speed, 0 if unknown.
     */
    public static List<Verdict> judge(Leg wired, Leg wifi, double planMbps) {
        List<Verdict> v = new ArrayList<>();
        if (!wired.ok && !wifi.ok) { v.add(Verdict.BOTH_DOWN); return v; }
        if (!wired.ok) { v.add(Verdict.WIRED_DOWN); return v; }
        if (!wifi.ok) { v.add(Verdict.WIFI_DOWN); return v; }
        // A reachable TCP target does not prove that either speed test completed.
        if (!measured(wired) || !measured(wifi)) v.add(Verdict.INCOMPLETE);
        boolean speeds = wired.down > 0 && wifi.down > 0;
        if (speeds && wifi.down < wired.down * 0.5 && wired.down - wifi.down > 20) v.add(Verdict.WIFI_SLOWER);
        boolean wifiLeg = wifi.gwMs >= 0 && wired.gwMs >= 0 && (wifi.gwMs - wired.gwMs > 15
                || wifi.gwLoss >= 5 && wired.gwLoss < 2 || wifi.gwJitter - wired.gwJitter > 15);
        if (wifiLeg) v.add(Verdict.WIFI_LAGGY);
        if (speeds && wired.down < wifi.down * 0.6) v.add(Verdict.WIRED_SLOWER);
        if (wired.down >= 80 && wired.down <= 96 && (wifi.down > 100 || planMbps > 100)) v.add(Verdict.WIRED_100M);
        boolean lineLag = wired.extLoss >= 3 || wired.extMs >= 100 || wired.extJitter >= 30;
        if (lineLag) v.add(Verdict.LINE_LAGGY);
        if (planMbps > 0 && speeds && wired.down < planMbps * 0.5 && wifi.down < planMbps * 0.5
                && !v.contains(Verdict.WIRED_100M))
            v.add(Verdict.LINE_SLOW);
        if (wired.loadedMs > 0 && wired.idleMs > 0 && wired.loadedMs - wired.idleMs > 100) v.add(Verdict.BLOAT);
        if (v.isEmpty()) v.add(Verdict.BOTH_GOOD);
        return v;
    }

    private static boolean measured(Leg l) {
        return positive(l.down) && positive(l.up) && loss(l.gwLoss) && loss(l.extLoss)
                && (l.gwLoss == 100 || nonnegative(l.gwMs))
                && (l.extLoss == 100 || nonnegative(l.extMs));
    }

    private static boolean positive(double n) { return Double.isFinite(n) && n > 0; }
    private static boolean nonnegative(double n) { return Double.isFinite(n) && n >= 0; }
    private static boolean loss(double n) { return nonnegative(n) && n <= 100; }
}
