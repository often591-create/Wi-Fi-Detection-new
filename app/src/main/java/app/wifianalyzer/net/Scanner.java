package app.wifianalyzer.net;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;
import app.wifianalyzer.core.WifiMath;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Wi-Fi scanning within Android's limits: a foreground app may scan 4 times per 2 minutes,
 * background apps far less. Where the limit is off (Android 8 and older, or switched off in
 * developer options) the Wi-Fi page scans continuously.
 */
public final class Scanner {
    private Scanner() { }

    public static final long WINDOW = 120_000;
    public static final int QUOTA = 4;
    public static final long FRESH = 30_000;
    /** Time between automatic scans on screen without and with the system limit. */
    public static final long LIVE_EVERY = 1_000;
    /** Without the limit, the next scan waits for the last one to answer, but no longer than this. */
    public static final long LIVE_PATIENCE = 4_000;
    public static final long LIMITED_EVERY = WINDOW / QUOTA;
    private static final ArrayDeque<Long> requests = new ArrayDeque<>();

    public enum Blocked { NONE, PERMISSION, WIFI_OFF, LOCATION_OFF, THROTTLED }

    public static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean locationOn(Context c) {
        LocationManager l = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (l == null) return false;
        if (Build.VERSION.SDK_INT >= 28) return l.isLocationEnabled();
        return l.isProviderEnabled(LocationManager.GPS_PROVIDER) || l.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
    }

    private static synchronized void trim() {
        long now = SystemClock.elapsedRealtime();
        while (!requests.isEmpty() && now - requests.peekFirst() > WINDOW) requests.pollFirst();
    }

    /** True when the system does not limit how often a foreground app scans. */
    public static boolean unlimited(Context c) {
        if (Build.VERSION.SDK_INT < 28) return true;
        return Build.VERSION.SDK_INT >= 30 && !NetInfo.wifi(c).isScanThrottleEnabled();
    }

    /** Milliseconds until another scan fits in the quota, 0 if one can start now. */
    public static synchronized long waitMs(Context c) {
        if (unlimited(c)) return 0;
        trim();
        if (requests.size() < QUOTA) return 0;
        return Math.max(0, WINDOW - (SystemClock.elapsedRealtime() - requests.peekFirst()));
    }

    /** Age of the newest scan result in ms, or Long.MAX_VALUE when there are none. */
    @SuppressLint("MissingPermission")
    public static long age(Context c) {
        if (!permitted(c)) return Long.MAX_VALUE;
        try {
            long newest = 0;
            for (ScanResult s : NetInfo.wifi(c).getScanResults()) newest = Math.max(newest, s.timestamp);
            return newest == 0 ? Long.MAX_VALUE : SystemClock.elapsedRealtime() - newest / 1000;
        } catch (SecurityException e) {
            return Long.MAX_VALUE;
        }
    }

    /** Asks for a scan unless results are fresh (or force) and quota allows. */
    @SuppressWarnings("deprecation")
    @SuppressLint("MissingPermission")
    public static Blocked request(Context c, boolean force) {
        if (!permitted(c)) return Blocked.PERMISSION;
        WifiManager w = NetInfo.wifi(c);
        if (!w.isWifiEnabled()) return Blocked.WIFI_OFF;
        if (!locationOn(c)) return Blocked.LOCATION_OFF;
        if (!force && age(c) < FRESH) return Blocked.NONE;
        if (waitMs(c) > 0) return Blocked.THROTTLED;
        synchronized (Scanner.class) {
            requests.addLast(SystemClock.elapsedRealtime());
        }
        return w.startScan() ? Blocked.NONE : Blocked.THROTTLED;
    }

    /** Latest scan results, strongest first. Empty without permission. */
    @SuppressWarnings("deprecation")
    @SuppressLint("MissingPermission")
    public static List<WifiMath.Net> results(Context c) {
        List<WifiMath.Net> out = new ArrayList<>();
        if (!permitted(c)) return out;
        List<ScanResult> raw;
        try {
            raw = NetInfo.wifi(c).getScanResults();
        } catch (SecurityException e) {
            return out;
        }
        for (ScanResult s : raw) {
            WifiMath.Net n = new WifiMath.Net();
            n.hidden = s.SSID == null || s.SSID.isEmpty();
            n.ssid = n.hidden ? "" : s.SSID;
            n.bssid = s.BSSID == null ? "" : s.BSSID;
            n.caps = s.capabilities == null ? "" : s.capabilities;
            n.rssi = s.level;
            n.freq = s.frequency;
            n.seenAtMs = s.timestamp > 0 ? s.timestamp / 1000 : -1;
            WifiMath.setWidth(n, s.channelWidth, s.centerFreq0, s.centerFreq1);
            if (Build.VERSION.SDK_INT >= 30) n.standard = String.valueOf(NetInfo.generation(s.getWifiStandard()));
            out.add(n);
        }
        Collections.sort(out, (a, b) -> b.rssi - a.rssi);
        return out;
    }

    /** A cached result keeps its original observation time when it is read again. */
    static boolean fresh(long seenAtMs, long nowMs, long maxAgeMs) {
        return seenAtMs >= 0 && seenAtMs <= nowMs && nowMs - seenAtMs < maxAgeMs;
    }

    static List<WifiMath.Net> recent(List<WifiMath.Net> nets, long nowMs, long maxAgeMs) {
        List<WifiMath.Net> out = new ArrayList<>();
        for (WifiMath.Net n : nets) if (fresh(n.seenAtMs, nowMs, maxAgeMs)) out.add(n);
        return out;
    }
}
