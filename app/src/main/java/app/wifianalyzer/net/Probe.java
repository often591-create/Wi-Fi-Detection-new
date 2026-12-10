package app.wifianalyzer.net;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Network;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import app.wifianalyzer.core.Compare;
import app.wifianalyzer.core.Judge;
import app.wifianalyzer.core.WifiMath;
import app.wifianalyzer.data.Prefs;
import java.io.BufferedReader;
import java.io.FileReader;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/** Takes measurements for the diagnosis and the monitor. All methods block: call from a background thread. */
public final class Probe {
    private Probe() { }

    private static final int[] speeds = new int[20];
    private static int speedCount, speedNext;
    private static String speedBssid = "";
    static final long SCAN_MAX_AGE_MS = 600_000;
    private static final NeighbourCache scanCache = new NeighbourCache();
    /** Routers that answered ping at least once, so silence later means loss rather than a ping filter. */
    private static final Set<String> answered = Collections.synchronizedSet(new HashSet<>());

    /** Signal, link speed (with a per-access-point baseline) and nearby overlapping networks. */
    public static synchronized void radio(Context c, Judge.Net out) {
        NetInfo.Conn k = NetInfo.conn(c);
        if (!k.connected) return;
        out.rssi = k.rssi;
        out.link = k.link;
        String bssid = k.bssid;
        if (!bssid.equals(speedBssid)) { speedBssid = bssid; speedCount = speedNext = 0; }
        if (speedCount >= 4) {
            int[] copy = Arrays.copyOf(speeds, speedCount);
            Arrays.sort(copy);
            out.linkBaseline = copy[speedCount / 2];
        }
        if (out.link > 0) {
            speeds[speedNext] = out.link;
            speedNext = (speedNext + 1) % speeds.length;
            speedCount = Math.min(speeds.length, speedCount + 1);
        }
        // Re-reading Android's scan cache does not make its observations newer.
        long now = SystemClock.elapsedRealtime();
        List<WifiMath.Net> nets = Scanner.results(c);
        out.neighbours = scanCache.read(bssid, nets, now);
        if (k.freq > 0 && k.freq < 3000 && !k.ssid.isEmpty()) {
            out.on24 = true;
            for (WifiMath.Net n : nets)
                if (Scanner.fresh(n.seenAtMs, now, SCAN_MAX_AGE_MS) && n.freq >= 4900 && k.ssid.equals(n.ssid))
                    out.otherBandRssi = Math.max(out.otherBandRssi, n.rssi);
        }
    }

    /** Keeps the last usable scan for this AP, expiring from the observation time, not the read time. */
    static final class NeighbourCache {
        private String bssid = "";
        private long seenAtMs = -1;
        private int count = -1;

        int read(String currentBssid, List<WifiMath.Net> scanned, long nowMs) {
            if (currentBssid.isEmpty()) return -1;
            List<WifiMath.Net> recent = Scanner.recent(scanned, nowMs, SCAN_MAX_AGE_MS);
            for (WifiMath.Net own : recent) {
                if (!currentBssid.equalsIgnoreCase(own.bssid)) continue;
                if (!currentBssid.equalsIgnoreCase(bssid) || own.seenAtMs >= seenAtMs) {
                    count = WifiMath.neighbours(recent, own, -75);
                    seenAtMs = own.seenAtMs;
                    bssid = currentBssid;
                }
                break;
            }
            return currentBssid.equalsIgnoreCase(bssid) && Scanner.fresh(seenAtMs, nowMs, SCAN_MAX_AGE_MS)
                    ? count : -1;
        }
    }

    /** Router and internet reachability, tested in parallel; optionally DNS. */
    public static Judge.Net network(Context c, int count, boolean dns) {
        Judge.Net out = new Judge.Net();
        String found = NetInfo.gateway(c);
        Network wifi = NetInfo.wifiNetwork(c);
        if (found == null) {
            // No Wi-Fi: test the cable if one is plugged in.
            wifi = NetInfo.ethernetNetwork(c);
            if (wifi != null) {
                NetInfo.Link l = NetInfo.link(c, wifi);
                found = l == null || l.gateway == null ? "" : l.gateway;
                out.wired = true;
            }
        }
        final String gw = found;
        out.wifi = gw != null;
        if (!out.wifi) return out;
        final String routeBefore = NetInfo.route(c);
        if (!out.wired) radio(c, out);
        out.captive = NetInfo.captive(c, wifi);
        // When the cable or mobile data carries the default traffic, test with sockets bound to this network.
        boolean bind = out.wired ? !wifi.equals(NetInfo.cm(c).getActiveNetwork()) : NetInfo.bypassed(c);
        out.bypassed = !out.wired && NetInfo.bypassed(c) && !NetInfo.defaultIsWired(c);
        final Network measuredNetwork = wifi;
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<GatewayResult> router = gw.isEmpty() ? null : pool.submit(() -> {
            // The same private gateway address can belong to two connected networks. An unbound
            // ping would measure the default interface, even though the external leg is bound.
            if (bind && measuredNetwork == null) return null;
            return gateway(bind, count, () -> NetTools.probe(gw, count),
                    port -> NetTools.tcpMeasurements(measuredNetwork, gw, port, count));
        });
        // ping follows the default network, so a bypassed Wi-Fi is tested with sockets bound to it instead.
        double[] ext = null;
        int extSamples = 0;
        int replies = 0;
        List<String> targets = Prefs.targets(c);
        for (String t : targets) {
            NetTools.TcpResult tcp = bind ? NetTools.tcpMeasurements(wifi, t, 443, 8) : null;
            double[] r = tcp == null ? NetTools.probe(t, count) : tcp.values;
            out.extTargets++;
            if (r == null || r[0] >= 100) { out.extSilent++; continue; }
            double[] best = Judge.better(ext, r);
            if (best == r) extSamples = tcp == null ? count : tcp.attempted;
            ext = best;
            // One slow or lossy target is not proof: confirm with a second one.
            if (!Judge.poor(ext) || ++replies >= 2) break;
        }
        if (ext != null) {
            out.extLoss = ext[0];
            out.extAvg = ext[1];
            out.extJitter = ext[2];
            out.extSamples = extSamples;
            out.extTcp = bind;
        } else if (bind) {
            out.internet = false;
        } else {
            // ping may be filtered on the way: fall back to TCP connections.
            long best = -1;
            for (String t : targets) {
                best = NetTools.tcp(wifi, t, 443, 3000, false);
                if (best >= 0) break;
            }
            out.internet = best >= 0;
            out.extAvg = best;
            out.extTcp = true;
            if (best >= 0) out.extSamples = 1;
        }
        try {
            GatewayResult g = router == null ? null : router.get(20, TimeUnit.SECONDS);
            if (g != null) {
                g.applyTo(out);
                if (!g.tcp) {
                    if (g.values[0] < 100) answered.add(gw);
                    else out.gwSilent = !answered.contains(gw);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        } finally {
            if (router != null && !router.isDone()) router.cancel(true);
            pool.shutdownNow();
        }
        // Routers often answer ping last; check the leg with TCP before blaming Wi-Fi.
        if (needsRouterTcpCheck(out)) out.gwTcp = routerTcp(wifi, gw);
        if (dns) dns(c, out, bind ? wifi : null);
        if (dns && !bind && out.internet) nat(out, gw);
        // The phone may have moved to another network while the test ran (Wi-Fi to mobile data, another Wi-Fi).
        out.invalid = !routeBefore.equals(NetInfo.route(c));
        return out;
    }

    /** A single method's gateway result and the sample count that produced it. */
    static final class GatewayResult {
        final double[] values;
        final int samples;
        final boolean tcp;

        GatewayResult(double[] values, int samples, boolean tcp) {
            this.values = values;
            this.samples = samples;
            this.tcp = tcp;
        }

        void applyTo(Judge.Net out) {
            out.gwLoss = values[0];
            out.gwAvg = values[1];
            out.gwJitter = values[2];
            out.gwSamples = samples;
            out.gwTcpMethod = tcp;
        }
    }

    /** No response on common TCP ports means unknown; never replace it with another network's ping. */
    static GatewayResult gateway(boolean bound, int count, Supplier<double[]> ping,
                                 IntFunction<NetTools.TcpResult> tcp) {
        if (!bound) {
            double[] r = ping.get();
            return r == null ? null : new GatewayResult(r, count, false);
        }
        for (int port : new int[]{80, 443, 53}) {
            if (Thread.currentThread().isInterrupted()) return null;
            NetTools.TcpResult r = tcp.apply(port);
            if (r.values[1] >= 0) return new GatewayResult(r.values, r.attempted, true);
        }
        return null;
    }

    static boolean needsRouterTcpCheck(Judge.Net n) {
        return !n.gwTcpMethod && (n.gwLoss >= 10 || n.gwAvg >= 30 || n.gwJitter >= 30);
    }

    /** One leg of the wired / Wi-Fi comparison: router, internet, then a speed test, all over network {@code n}. */
    public static Compare.Leg leg(Context c, Network n, SpeedTest.Listener l, AtomicBoolean cancel) {
        Compare.Leg leg = new Compare.Leg();
        if (n == null) return leg;
        NetInfo.Link link = NetInfo.link(c, n);
        String gw = link == null ? null : link.gateway;
        if (gw != null)
            for (int port : new int[]{80, 443, 53}) {
                double[] r = NetTools.tcpSeries(n, gw, port, 10);
                if (r[1] >= 0) { leg.gwLoss = r[0]; leg.gwMs = r[1]; leg.gwJitter = r[2]; break; }
            }
        for (String t : Prefs.targets(c)) {
            if (cancel.get()) return leg;
            double[] r = NetTools.tcpSeries(n, t, 443, 10);
            if (r[1] >= 0) { leg.extLoss = r[0]; leg.extMs = r[1]; leg.extJitter = r[2]; leg.ok = true; break; }
        }
        if (!leg.ok || cancel.get()) return leg;
        SpeedTest.Result r = SpeedTest.run(Prefs.speedServer(c), n, l, cancel);
        if (r.error == null) {
            leg.down = r.downMbps;
            leg.up = r.upMbps;
            leg.idleMs = r.idleMs;
            leg.loadedMs = r.downLoadedMs;
        }
        return leg;
    }

    /** Median TCP handshake time to the router's usual ports, -1 if none answers. */
    static double routerTcp(Network wifi, String gw) {
        if (gw == null || gw.isEmpty()) return -1;
        for (int port : new int[]{80, 443, 53}) {
            double[] r = NetTools.tcpSeries(wifi, gw, port, 5);
            if (r[1] >= 0) return r[1];
        }
        return -1;
    }

    /** Looks at the second and third hop: a home-router address there means two routers, 100.64/10 carrier NAT. */
    private static void nat(Judge.Net out, String gw) {
        for (int ttl = 2; ttl <= 3; ttl++) {
            String raw = NetTools.run("/system/bin/ping", "-c", "1", "-W", "1", "-t", String.valueOf(ttl), "8.8.8.8");
            if (raw == null) return;
            String hop = app.wifianalyzer.core.Ping.hop(raw)[0];
            int kind = app.wifianalyzer.core.Addr.kind(hop);
            // 10.x and 172.16/12 also appear inside operators' own networks; only 192.168/16 means a home router.
            if (ttl == 2 && kind == app.wifianalyzer.core.Addr.PRIVATE && !hop.equals(gw) && hop.startsWith("192.168."))
                out.doubleNat = true;
            if (kind == app.wifianalyzer.core.Addr.CGNAT) out.cgnat = true;
        }
    }

    private static void dns(Context c, Judge.Net out, Network over) {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        long total = 0;
        int ok = 0;
        for (final String host : Prefs.dnsHosts(c)) {
            long t = System.nanoTime();
            Future<?> f = pool.submit(() -> over == null ? InetAddress.getByName(host) : over.getByName(host));
            try {
                f.get(4, TimeUnit.SECONDS);
                total += (System.nanoTime() - t) / 1_000_000;
                ok++;
            } catch (Exception ignored) {
            }
        }
        pool.shutdownNow();
        out.dnsOk = ok > 0;
        if (ok > 0) out.dns = total / ok;
    }

    public static int thermal(Context c) {
        if (Build.VERSION.SDK_INT < 29) return -1;
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        return pm == null ? -1 : pm.getCurrentThermalStatus();
    }

    public static Judge.Phone phone(Context c) {
        Judge.Phone p = new Judge.Phone();
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        p.powerSave = pm != null && pm.isPowerSaveMode();
        p.thermal = thermal(c);
        IntentFilter battery = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        Intent b = Build.VERSION.SDK_INT >= 33
                ? c.getApplicationContext().registerReceiver(null, battery, Context.RECEIVER_NOT_EXPORTED)
                : c.getApplicationContext().registerReceiver(null, battery);
        if (b != null) {
            int t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            if (t > 0) p.batteryTemp = t / 10.0;
        }
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(m);
        p.lowMemory = m.lowMemory;
        p.freeMemory = m.availMem * 100.0 / m.totalMem;
        StatFs s = new StatFs(Environment.getDataDirectory().getPath());
        p.freeStorage = s.getAvailableBytes() * 100.0 / s.getTotalBytes();
        p.freeStorageGb = s.getAvailableBytes() / 1e9;
        p.cpuCap = cpuCap();
        return p;
    }

    /** Allowed maximum CPU frequency as % of the hardware maximum, -1 if the system hides it. */
    private static double cpuCap() {
        long allowed = 0, hardware = 0;
        for (int i = 0; i < Runtime.getRuntime().availableProcessors(); i++) {
            String dir = "/sys/devices/system/cpu/cpu" + i + "/cpufreq/";
            long a = read(dir + "scaling_max_freq"), h = read(dir + "cpuinfo_max_freq");
            if (a > 0 && h > 0) { allowed += a; hardware += h; }
        }
        return hardware == 0 ? -1 : allowed * 100.0 / hardware;
    }

    private static long read(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            return Long.parseLong(r.readLine().trim());
        } catch (Exception e) {
            return -1;
        }
    }
}
