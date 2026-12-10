package app.wifianalyzer.core;

import java.util.ArrayList;
import java.util.List;

/** Lag criteria, alert debounce and diagnosis ranking. No Android dependency. */
public final class Judge {
    private Judge() { }

    /** One network measurement. Negative / -127 values mean "not measured". */
    public static final class Net {
        public boolean wifi = true;
        public int rssi = -127, link = -1, linkBaseline = -1, neighbours = -1;
        public double gwLoss = -1, gwAvg = -1, gwJitter = -1;
        /** TCP connect time to the router in ms, measured when ping looks bad; -1 if not measured or refused. */
        public double gwTcp = -1;
        public double extLoss = -1, extAvg = -1, extJitter = -1;
        public boolean internet = true;
        /** The router has never answered ping, so its leg cannot be judged by ping. */
        public boolean gwSilent;
        /** Android moved traffic off this Wi-Fi (usually because it has no internet). */
        public boolean bypassed;
        public long dns = -1;
        public boolean dnsOk = true;
        /** Number of samples behind the external figures, for the confidence line. */
        public int extSamples, gwSamples;
        /** External timings/failures came from TCP connections rather than ICMP packets. */
        public boolean extTcp;
        /** Gateway timings/failures came from TCP replies rather than ICMP packets. */
        public boolean gwTcpMethod;
        /** Test targets tried and how many of them did not answer at all. */
        public int extTargets, extSilent;
        /** The default network or the Wi-Fi changed while the test ran, so the figures mix different networks. */
        public boolean invalid;
        /** Measured over a network cable instead of Wi-Fi. */
        public boolean wired;
        /** The network wants a sign-in page before it lets traffic through. */
        public boolean captive;
        /** Connected on 2.4 GHz while the same network name is heard on 5/6 GHz at this strength; -127 if not. */
        public boolean on24;
        public int otherBandRssi = -127;
        /** A second private router between this one and the internet; carrier-grade NAT. */
        public boolean doubleNat, cgnat;
    }

    public static final class Phone {
        public int thermal = -1;
        public double batteryTemp = -1, cpuCap = -1, freeMemory = -1, freeStorage = -1, freeStorageGb = -1;
        public boolean lowMemory, powerSave;
    }

    public static List<Finding> network(Net n) {
        List<Finding> f = new ArrayList<>();
        if (!n.wifi) {
            f.add(new Finding(Finding.Code.NO_WIFI, 65, true));
            return f;
        }
        if (n.invalid) {
            f.add(new Finding(Finding.Code.NO_DATA, 0, true, 1));
            return f;
        }
        // A router that never answers ping while the internet works simply blocks ping.
        boolean gwKnown = n.gwLoss >= 0 && !n.gwSilent && !(n.gwLoss >= 100 && n.internet);
        boolean pingBad = gwKnown && (n.gwLoss >= 10 || n.gwAvg >= 30 || n.gwJitter >= 30);
        // Many routers answer ping last; a fast TCP handshake shows the Wi-Fi leg itself is fine.
        boolean tcpFine = n.gwTcp >= 0 && n.gwTcp < 30;
        boolean gwBad = pingBad && !tcpFine;
        if (n.rssi > -127 && n.rssi <= -72)
            f.add(new Finding(Finding.Code.WEAK_SIGNAL, n.rssi <= -80 ? 85 : 62, true, n.rssi));
        if (gwBad) {
            boolean severe = n.gwLoss >= 20 || n.gwAvg >= 100;
            f.add(new Finding(Finding.Code.ROUTER_UNSTABLE, severe ? 90 : 68, true,
                    n.gwLoss, n.gwAvg, n.gwJitter, n.gwTcpMethod ? 1 : 0));
        } else if (pingBad) {
            f.add(new Finding(Finding.Code.ROUTER_SLOW_PING, 30, true, n.gwLoss, n.gwAvg, n.gwTcp));
        }
        if (n.captive) {
            f.add(new Finding(Finding.Code.CAPTIVE, 92, true));
        } else if (!n.internet) {
            Finding.Code c = !gwKnown ? Finding.Code.NO_INTERNET_UNKNOWN
                    : gwBad ? Finding.Code.NO_INTERNET_ROUTER_BAD : Finding.Code.NO_INTERNET_ISP;
            f.add(new Finding(c, gwBad ? 70 : 95, true));
        } else if (n.extLoss >= 10 || n.extAvg >= 150 || n.extJitter >= 40) {
            boolean severe = n.extLoss >= 20 || n.extAvg >= 300;
            f.add(new Finding(Finding.Code.EXT_SLOW, (severe ? 82 : 64) - (gwBad ? 20 : 0), true,
                    n.extLoss, n.extAvg, n.extJitter, n.extTcp ? 1 : 0));
        }
        // Some targets answered, others did not: one route or one service is down, not the whole internet.
        if (n.internet && n.extTargets >= 2 && n.extSilent >= 1 && n.extSilent < n.extTargets)
            f.add(new Finding(Finding.Code.EXT_PARTIAL, 42, true, n.extSilent, n.extTargets));
        if (n.bypassed && n.internet) f.add(new Finding(Finding.Code.BYPASSED, 46, true));
        if (!n.dnsOk) f.add(new Finding(Finding.Code.DNS_FAIL, n.internet ? 80 : 40, true));
        else if (n.dns >= 300) f.add(new Finding(Finding.Code.DNS_SLOW, n.dns >= 1000 ? 66 : 45, true, n.dns));
        if (n.link > 0 && n.linkBaseline > 0 && n.link < n.linkBaseline * 0.4)
            f.add(new Finding(Finding.Code.LINK_DROP, 58, true, n.link, n.linkBaseline));
        if (n.on24 && n.otherBandRssi >= -70)
            f.add(new Finding(Finding.Code.BAND_HINT, 48, true, n.otherBandRssi));
        if (n.doubleNat) f.add(new Finding(Finding.Code.DOUBLE_NAT, 35, true));
        if (n.neighbours >= 4)
            f.add(new Finding(Finding.Code.CROWDED, n.neighbours >= 8 ? 61 : 50, true, n.neighbours));
        // No figure from the router or the internet at all: say so instead of letting an empty list read as healthy.
        boolean measured = n.gwLoss >= 0 || n.gwTcp >= 0 || n.extLoss >= 0 || n.extAvg >= 0 || !n.internet || n.captive;
        if (!measured) f.add(new Finding(Finding.Code.NO_DATA, 0, true, 0));
        return f;
    }

    /** True when the verdict is "cannot tell": no serious cause and a NO_DATA finding. */
    public static boolean noData(List<Finding> f) {
        boolean none = false;
        for (Finding x : f) {
            if (x.serious()) return false;
            if (x.code == Finding.Code.NO_DATA) none = true;
        }
        return none;
    }

    /** Whether a {loss, avg, jitter} result is poor enough to confirm with a second target. */
    public static boolean poor(double[] r) {
        return r == null || r[0] >= 10 || r[1] >= 150 || r[2] >= 40;
    }

    /** The better of two results: less loss first, then lower latency. */
    public static double[] better(double[] a, double[] b) {
        if (a == null) return b;
        if (b == null) return a;
        if (a[0] != b[0]) return a[0] < b[0] ? a : b;
        return a[1] <= b[1] ? a : b;
    }

    public static List<Finding> phone(Phone p) {
        List<Finding> f = new ArrayList<>();
        if (p.thermal >= 2 || p.batteryTemp >= 43)
            f.add(new Finding(Finding.Code.HOT, p.thermal >= 3 || p.batteryTemp >= 46 ? 92 : 75, false,
                    p.batteryTemp, p.thermal));
        if (p.lowMemory || p.freeMemory >= 0 && p.freeMemory < 10)
            f.add(new Finding(Finding.Code.LOW_MEMORY, p.lowMemory ? 84 : 63, false, p.freeMemory));
        if (p.freeStorage >= 0 && (p.freeStorage < 5 || p.freeStorageGb < 3))
            f.add(new Finding(Finding.Code.LOW_STORAGE, 76, false, p.freeStorageGb));
        if (p.powerSave) f.add(new Finding(Finding.Code.POWER_SAVE, 60, false));
        if (p.cpuCap >= 0 && p.cpuCap < 70) f.add(new Finding(Finding.Code.CPU_CAP, 55, false, p.cpuCap));
        return f;
    }

    /** Lag judgement for monitoring: one serious finding, or two hints together. */
    public static boolean laggy(List<Finding> f) {
        int hints = 0;
        for (Finding x : f) {
            if (x.serious()) return true;
            if (x.score >= 45) hints++;
        }
        return hints >= 2;
    }

    /** Health score 5–100: the worst finding weighs most, the rest a little. */
    public static int health(List<Finding> f) {
        int worst = 0, rest = 0;
        for (Finding x : f) {
            if (x.score > worst) { rest += worst; worst = x.score; } else rest += x.score;
        }
        return Math.max(5, 100 - worst * 7 / 10 - rest / 10);
    }

    /** Alert only when 2 of the last 3 samples are bad, at most once per cooldown. */
    public static final class Gate {
        public static final long COOLDOWN = 180000;
        private int history;
        private long last = -COOLDOWN;

        public boolean offer(boolean bad, long now) {
            history = ((history << 1) | (bad ? 1 : 0)) & 7;
            if (!bad || Integer.bitCount(history) < 2 || now - last < COOLDOWN) return false;
            last = now;
            return true;
        }

        public void reset() { history = 0; }
    }
}
