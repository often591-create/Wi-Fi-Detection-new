package app.wifianalyzer.core;

import java.util.ArrayList;
import java.util.List;

/** Wi-Fi channel arithmetic and channel advice. No Android dependency. */
public final class WifiMath {
    private WifiMath() { }

    public static final int BAND_24 = 0, BAND_5 = 1, BAND_6 = 2;

    public static final class Net {
        public String ssid = "", bssid = "", caps = "", standard = "";
        public int rssi, freq, center, width = 20;
        public boolean hidden;

        public double low() { return center - width / 2.0; }

        public double high() { return center + width / 2.0; }
    }

    public static int channel(int f) {
        if (f == 2484) return 14;
        if (f >= 2412 && f <= 2472) return (f - 2407) / 5;
        if (f == 5935) return 2;
        if (f >= 5955 && f <= 7115) return (f - 5950) / 5;
        if (f >= 5000 && f <= 5895) return (f - 5000) / 5;
        return 0;
    }

    /** 0 = 2.4G, 1 = 5G, 2 = 6G, -1 = other */
    public static int band(int f) {
        if (f >= 2400 && f < 2500) return BAND_24;
        if (f >= 5000 && f < 5925) return BAND_5;
        if (f >= 5925 && f <= 7125) return BAND_6;
        return -1;
    }

    public static int frequency(int band, int ch) {
        if (band == BAND_24) return ch == 14 ? 2484 : 2407 + 5 * ch;
        return band == BAND_5 ? 5000 + 5 * ch : 5950 + 5 * ch;
    }

    /** 5 GHz channels 52–144 need radar detection (DFS); some clients and routers avoid them. */
    public static boolean dfs(int ch5) { return ch5 >= 52 && ch5 <= 144; }

    /** MHz shared by the spectrum of two networks (0 if they do not overlap). */
    public static double overlap(Net a, Net b) {
        return Math.max(0, Math.min(a.high(), b.high()) - Math.max(a.low(), b.low()));
    }

    /** Linear power relative to -100 dBm, so a -60 dBm network weighs 10 000 and -90 dBm weighs 10. */
    public static double power(int rssi) { return Math.pow(10, (rssi + 100) / 10.0); }

    /**
     * Interference over [lo, hi] MHz: each network's linear power weighted by the
     * fraction of the span it covers.
     */
    public static double interference(List<Net> nets, double lo, double hi, String ignoreBssid) {
        double sum = 0, span = hi - lo;
        for (Net n : nets) {
            if (ignoreBssid != null && ignoreBssid.equalsIgnoreCase(n.bssid)) continue;
            double a = Math.max(lo, n.low()), b = Math.min(hi, n.high());
            if (b > a) sum += power(n.rssi) * (b - a) / span;
        }
        return sum;
    }

    /** Count of reasonably strong networks sharing spectrum with own. */
    public static int neighbours(List<Net> nets, Net own, int minRssi) {
        int count = 0;
        for (Net n : nets)
            if (!n.bssid.equalsIgnoreCase(own.bssid) && n.rssi >= minRssi && overlap(n, own) > 0) count++;
        return count;
    }

    /** One recommendation: primary channel, width and the span it occupies. */
    public static final class Choice {
        public final int channel, width;
        public final double score;
        public final boolean dfs;

        Choice(int channel, int width, double score, boolean dfs) {
            this.channel = channel; this.width = width; this.score = score; this.dfs = dfs;
        }
    }

    /** Valid channel blocks for a band and width, as {first channel, last channel} of each 20 MHz block. */
    static List<int[]> blocks(int band, int width, boolean allowDfs) {
        List<int[]> out = new ArrayList<>();
        if (band == BAND_24) {
            // Only 1, 6 and 11 avoid partial overlap; 40 MHz on 2.4 GHz is rarely a good idea.
            for (int c : new int[]{1, 6, 11}) out.add(new int[]{c, c});
            return out;
        }
        int step = width / 5;   // in channel numbers: 20 MHz = 4
        // Channels open in Taiwan (NCC): 5 GHz 36–64, 100–144, 149–165; 6 GHz lower band 5925–6425 MHz.
        int[][] ranges = band == BAND_5
                ? new int[][]{{36, 64}, {100, 144}, {149, 165}}
                : new int[][]{{1, 93}};
        for (int[] r : ranges) {
            for (int first = r[0]; first + step - 4 <= r[1]; first += step) {
                int last = first + step - 4;
                if (band == BAND_6 && width == 320) {
                    if ((first - 1) % 64 != 0 && (first - 33) % 64 != 0) continue;
                } else if (band == BAND_6) {
                    if ((first - 1) % step != 0) continue;
                } else {
                    int base = r[0];
                    if ((first - base) % step != 0) continue;
                }
                boolean dfsBlock = band == BAND_5 && (dfs(first) || dfs(last));
                if (dfsBlock && !allowDfs) continue;
                out.add(new int[]{first, last});
            }
        }
        return out;
    }

    /**
     * Channels for a router ordered from least to most interference.
     * For widths over 20 MHz the primary channel returned is the first of the block.
     */
    public static List<Choice> rank(List<Net> nets, int band, int width, boolean allowDfs, String ignoreBssid) {
        List<Net> inBand = new ArrayList<>();
        for (Net n : nets) if (band(n.freq) == band) inBand.add(n);
        List<Choice> out = new ArrayList<>();
        for (int[] b : blocks(band, width, allowDfs)) {
            double lo = frequency(band, b[0]) - 10, hi = frequency(band, b[1]) + 10;
            boolean dfsBlock = band == BAND_5 && (dfs(b[0]) || dfs(b[1]));
            out.add(new Choice(b[0], band == BAND_24 ? 20 : width, interference(inBand, lo, hi, ignoreBssid), dfsBlock));
        }
        // Stable insertion sort keeps lower channels first on ties.
        for (int i = 1; i < out.size(); i++)
            for (int j = i; j > 0 && out.get(j).score < out.get(j - 1).score; j--) {
                Choice t = out.get(j);
                out.set(j, out.get(j - 1));
                out.set(j - 1, t);
            }
        return out;
    }

    /** Suggested width: wider is faster but only worth it when the spectrum is quiet. */
    public static int suggestWidth(List<Net> nets, int band) {
        if (band == BAND_24) return 20;
        int strong = 0;
        for (Net n : nets) if (band(n.freq) == band && n.rssi >= -70) strong++;
        if (band == BAND_6) return strong <= 2 ? 160 : 80;
        return strong <= 3 ? 80 : strong <= 8 ? 40 : 20;
    }
}
