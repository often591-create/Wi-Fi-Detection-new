package app.wifianalyzer.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Detects access-point changes (roaming between Mesh nodes or bands) in a stream of samples.
 *
 * <p>Two different times are kept, because samples are seconds apart and a switch between two samples does not
 * say how long traffic was really cut:
 * <ul>
 * <li>{@link Event#gapMs}: the time between the last sample on the old access point and the first on the new one.
 * This is only an upper bound of the interruption; it also contains the normal spacing of the samples.</li>
 * <li>{@link Event#downMs}: the time between the first and the last sample that were caught disconnected in
 * between. This is a lower bound of the interruption, and 0 when no sample was caught disconnected.</li>
 * </ul>
 * Only the lower bound is evidence of an outage; a switch with no disconnected sample is reported as a switch.
 */
public final class Roaming {
    public static final class Event {
        public final long time, gapMs, downMs;
        public final boolean sawOffline;
        public final String from, to;
        public final int rssiBefore, rssiAfter;

        Event(long time, long gapMs, long downMs, boolean sawOffline, String from, String to, int rssiBefore, int rssiAfter) {
            this.time = time; this.gapMs = gapMs; this.downMs = downMs; this.sawOffline = sawOffline;
            this.from = from; this.to = to; this.rssiBefore = rssiBefore; this.rssiAfter = rssiAfter;
        }
    }

    private final List<Event> events = new ArrayList<>();
    private String last;
    private long lastTime;
    private int lastRssi = -127;
    private long firstOffline = -1, lastOffline = -1;

    /** @param bssid null when disconnected; placeholder values are ignored. */
    public void offer(long time, String bssid, int rssi) {
        if (bssid == null) {
            if (last != null) {
                if (firstOffline < 0) firstOffline = time;
                lastOffline = time;
            }
            return;
        }
        if (!valid(bssid)) return;
        if (last != null && !last.equalsIgnoreCase(bssid)) {
            boolean saw = firstOffline >= 0;
            long down = saw ? Math.max(0, lastOffline - firstOffline) : 0;
            events.add(new Event(time, Math.max(0, time - lastTime), down, saw, last, bssid, lastRssi, rssi));
        }
        last = bssid;
        lastTime = time;
        lastRssi = rssi;
        firstOffline = lastOffline = -1;
    }

    public List<Event> events() { return events; }

    /** The longest outage seen at a switch (lower bound), in ms. */
    public long worstDownMs() {
        long w = 0;
        for (Event e : events) w = Math.max(w, e.downMs);
        return w;
    }

    /** Android hides the BSSID without location access and reports this placeholder instead. */
    public static boolean valid(String bssid) {
        return bssid.length() >= 17 && !bssid.equals("02:00:00:00:00:00") && !bssid.equals("00:00:00:00:00:00");
    }
}
