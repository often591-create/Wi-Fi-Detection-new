package app.wifianalyzer.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Turns samples taken during normal use into findings. No Android dependency. */
public final class Analyzer {
    private Analyzer() { }

    /** Download rate above which the phone counts as busy (bytes per second). */
    public static final double BUSY = 250000;
    /** Fewer samples than this cannot support a conclusion. */
    public static final int MIN_SAMPLES = 8;

    public static final class Sample {
        public long time;
        public boolean wifi = true, powerSave;
        public String bssid = "";
        public double rx, gwLoss = -1, gwMs = -1, extLoss = -1, extMs = -1;
        public int rssi = -127, link = -1, neighbours = -1, thermal = -1;
        /** The phone changed network while this sample was measured, so its figures are not trusted. */
        public boolean invalid;
    }

    /** Aggregates; medians and means are -1 when there is no data. */
    public static final class Summary {
        public final List<Double> gwIdle = new ArrayList<>(), gwBusy = new ArrayList<>(),
                extIdle = new ArrayList<>(), extBusy = new ArrayList<>(),
                gwLoss = new ArrayList<>(), extLoss = new ArrayList<>(),
                speed = new ArrayList<>(), link = new ArrayList<>(),
                near = new ArrayList<>(), rssi = new ArrayList<>();
        public int total, offline, weak, hot, saving, unreliable, gatewayMeasured, internetMeasured;
        public double peak;
        public boolean routerAnswers;
        public final List<Roaming.Event> roams;

        public Summary(List<Sample> samples) {
            for (Sample s : samples) {
                total++;
                if (s.thermal >= 2) hot++;
                if (s.powerSave) saving++;
                if (!s.wifi) { offline++; continue; }
                if (s.invalid) { unreliable++; continue; }
                boolean busy = s.rx >= BUSY;
                if (busy) speed.add(s.rx);
                peak = Math.max(peak, s.rx);
                if (s.rssi > -127) {
                    rssi.add((double) s.rssi);
                    if (s.rssi <= -72) weak++;
                }
                if (s.link > 0) link.add((double) s.link);
                if (s.neighbours >= 0) near.add((double) s.neighbours);
                if (Double.isFinite(s.gwLoss) && s.gwLoss >= 0 && s.gwLoss <= 100) {
                    gatewayMeasured++;
                    gwLoss.add(s.gwLoss);
                    if (s.gwLoss < 100) routerAnswers = true;
                }
                if (Double.isFinite(s.extLoss) && s.extLoss >= 0 && s.extLoss <= 100) {
                    internetMeasured++;
                    extLoss.add(s.extLoss);
                }
                if (s.gwMs >= 0) (busy ? gwBusy : gwIdle).add(s.gwMs);
                if (s.extMs >= 0) (busy ? extBusy : extIdle).add(s.extMs);
            }
            Roaming r = new Roaming();
            for (Sample s : samples) r.offer(s.time, s.wifi ? s.bssid : null, s.rssi);
            roams = r.events();
        }

        /** Samples that were connected and measured reliably. */
        public int online() { return total - offline - unreliable; }

        /** Missing probes are unknown, while a completed probe with 100% loss is evidence. */
        public boolean complete() {
            return online() >= MIN_SAMPLES && gatewayMeasured == online() && internetMeasured == online();
        }
    }

    public static double median(List<Double> v) {
        if (v.isEmpty()) return -1;
        List<Double> c = new ArrayList<>(v);
        Collections.sort(c);
        int n = c.size();
        return n % 2 == 1 ? c.get(n / 2) : (c.get(n / 2 - 1) + c.get(n / 2)) / 2;
    }

    public static double mean(List<Double> v) {
        if (v.isEmpty()) return -1;
        double s = 0;
        for (double x : v) s += x;
        return s / v.size();
    }

    public static List<Finding> findings(List<Sample> samples) {
        List<Finding> f = new ArrayList<>();
        if (samples.size() < MIN_SAMPLES) {
            f.add(new Finding(Finding.Code.TOO_SHORT, 40, true, samples.size()));
            return f;
        }
        Summary s = new Summary(samples);
        int online = s.online();
        if (s.offline > 0) f.add(new Finding(Finding.Code.DROPPED, 92, true, s.total, s.offline));
        // Samples taken while Android switched networks are left out; say how many so the verdict is not over-read.
        if (s.unreliable > 0 && s.unreliable * 4 >= s.total) f.add(new Finding(Finding.Code.NO_DATA, 35, true, 2, s.unreliable, s.total));
        if (online == 0) return f;
        if (!s.complete()) f.add(new Finding(Finding.Code.NO_DATA, 35, true, 3,
                s.gatewayMeasured, s.internetMeasured, online));
        double gwLoss = s.routerAnswers ? mean(s.gwLoss) : -1;
        double gwBusy = s.routerAnswers ? median(s.gwBusy) : -1;
        double gwIdle = s.routerAnswers ? median(s.gwIdle) : -1;
        boolean routerBad = gwLoss >= 5 || gwBusy >= 60 || gwIdle >= 30;
        double extLoss = mean(s.extLoss);
        double extIdle = median(s.extIdle);
        double extBusy = median(s.extBusy);
        boolean weak = s.weak * 10 >= online * 3;
        if (weak) f.add(new Finding(Finding.Code.WEAK_TIME, 76, true, s.weak * 100.0 / online));
        if (routerBad) f.add(new Finding(Finding.Code.ROUTER_LEG, 85, true, Math.max(0, gwLoss), gwIdle, gwBusy));
        if (!routerBad && extLoss >= 5) f.add(new Finding(Finding.Code.EXT_LOSS, extLoss >= 50 ? 90 : 78, true, extLoss));
        if (!routerBad && extIdle >= 150) f.add(new Finding(Finding.Code.EXT_HIGH, 68, true, extIdle));
        if (!routerBad && s.extBusy.size() >= 3 && extIdle >= 0 && extBusy - extIdle >= 100)
            f.add(new Finding(Finding.Code.BUFFERBLOAT, 74, true, extIdle, extBusy));
        double link = median(s.link);
        if (link > 0 && link < 50) f.add(new Finding(Finding.Code.LOW_LINK, 62, true, link));
        double speed = mean(s.speed);
        if (s.speed.size() >= 5 && !weak && !routerBad && extLoss >= 0 && extLoss < 5 && extBusy >= 0 && extIdle >= 0
                && extBusy - extIdle < 50 && link > 0 && speed * 8 / 1e6 < link * 0.15)
            f.add(new Finding(Finding.Code.SOURCE_LIMIT, 60, true, speed));
        double near = median(s.near);
        if (near >= 5) f.add(new Finding(Finding.Code.CROWDED_TIME, 50, true, near));
        // Only an outage that was actually seen counts; the time between two samples proves nothing.
        long worstGap = 0;
        for (Roaming.Event e : s.roams) worstGap = Math.max(worstGap, e.downMs);
        if (worstGap >= 3000) f.add(new Finding(Finding.Code.ROAMING_GAP, worstGap >= 10000 ? 80 : 64, true,
                s.roams.size(), worstGap / 1000.0));
        if (s.hot * 5 >= s.total) f.add(new Finding(Finding.Code.HOT_TIME, 72, false));
        if (s.saving * 2 >= s.total) f.add(new Finding(Finding.Code.SAVING_TIME, 55, false));
        if (s.speed.isEmpty()) f.add(new Finding(Finding.Code.NO_DOWNLOAD, 35, true));
        Collections.sort(f);
        return f;
    }
}
