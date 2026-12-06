package app.wifianalyzer.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Detects access-point changes (roaming between Mesh nodes or bands) in a stream of samples.
 * The gap is the time from the last sample on the old access point to the first on the new one,
 * so it includes any time spent disconnected in between.
 */
public final class Roaming {
    public static final class Event {
        public final long time, gapMs;
        public final String from, to;
        public final int rssiBefore, rssiAfter;

        Event(long time, long gapMs, String from, String to, int rssiBefore, int rssiAfter) {
            this.time = time; this.gapMs = gapMs; this.from = from; this.to = to;
            this.rssiBefore = rssiBefore; this.rssiAfter = rssiAfter;
        }
    }

    private final List<Event> events = new ArrayList<>();
    private String last;
    private long lastTime;
    private int lastRssi = -127;

    /** @param bssid null when disconnected; empty or redacted values are ignored. */
    public void offer(long time, String bssid, int rssi) {
        if (bssid == null || !valid(bssid)) return;
        if (last != null && !last.equalsIgnoreCase(bssid))
            events.add(new Event(time, Math.max(0, time - lastTime), last, bssid, lastRssi, rssi));
        last = bssid;
        lastTime = time;
        lastRssi = rssi;
    }

    public List<Event> events() { return events; }

    /** Android hides the BSSID without location access and reports this placeholder instead. */
    public static boolean valid(String bssid) {
        return bssid.length() >= 17 && !bssid.equals("02:00:00:00:00:00") && !bssid.equals("00:00:00:00:00:00");
    }
}
