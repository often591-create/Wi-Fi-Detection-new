package app.wifianalyzer.service;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.TrafficStats;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Analyzer;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.core.Judge;
import app.wifianalyzer.data.Json;
import app.wifianalyzer.data.Prefs;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.net.NetInfo;
import app.wifianalyzer.net.NetTools;
import app.wifianalyzer.net.Probe;
import app.wifianalyzer.ui.MainActivity;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** Samples the connection with a few tiny pings while the user keeps using the phone (up to 10 minutes). */
public class ObserveService extends Service {
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(app.wifianalyzer.data.Lang.wrap(base));
    }

    public static final String STOP = "app.wifianalyzer.observe.STOP";
    public static final int LIMIT_SECONDS = 600;
    public static volatile boolean running;
    /** Live line for the tools page. */
    public static volatile String live = "";
    /** Id of the last finished analysis session, -1 if none in this process. */
    public static volatile long lastSession = -1;
    private volatile boolean stop;

    public static void start(Context c) { Notify.start(c, new Intent(c, ObserveService.class)); }

    public static void finish(Context c) { c.startService(new Intent(c, ObserveService.class).setAction(STOP)); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && STOP.equals(i.getAction())) {
            stop = true;
            if (!running) stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        try {
            Notify.foreground(this, Notify.ID_OBSERVE, Notify.builder(this, Notify.OBSERVE)
                    .setContentTitle(getString(R.string.observe_running)).setContentText(getString(R.string.observe_running_text))
                    .setOngoing(true).setContentIntent(Notify.activity(this, 4, MainActivity.class))
                    .addAction(Notify.action(this, R.string.observe_finish, Notify.service(this, 5, ObserveService.class, STOP)))
                    .build(), Notify.TYPE_SPECIAL | Notify.locationIfGranted(this));
        } catch (RuntimeException e) {
            live = getString(R.string.observe_refused);
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        stop = false;
        live = getString(R.string.observe_starting);
        new Thread(this::observe, "observe").start();
        return START_NOT_STICKY;
    }

    private static long received() {
        // Everything except mobile traffic, i.e. mostly Wi-Fi.
        long all = TrafficStats.getTotalRxBytes(), mobile = TrafficStats.getMobileRxBytes();
        return all == TrafficStats.UNSUPPORTED ? 0 : all - Math.max(0, mobile);
    }

    private void observe() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        PowerManager.WakeLock wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wifianalyzer:observe");
        List<Analyzer.Sample> samples = new ArrayList<>();
        long start = SystemClock.elapsedRealtime(), lastBytes = received(), lastTime = start;
        long wall = System.currentTimeMillis();
        String target = null;
        try {
            wake.acquire((LIMIT_SECONDS + 30) * 1000L);
            while (!stop && SystemClock.elapsedRealtime() - start < LIMIT_SECONDS * 1000L) {
                SystemClock.sleep(1500);
                Analyzer.Sample s = new Analyzer.Sample();
                s.time = System.currentTimeMillis();
                String gw = NetInfo.gateway(this);
                s.wifi = gw != null;
                if (s.wifi) {
                    // ping follows the default network. If that is not this Wi-Fi (mobile data, a cable) or the phone
                    // switches network during the sample, the figures describe another network: keep them out.
                    final String route = NetInfo.route(this);
                    final boolean offWifi = NetInfo.bypassed(this);
                    Judge.Net radio = new Judge.Net();
                    Probe.radio(this, radio);
                    s.rssi = radio.rssi;
                    s.link = radio.link;
                    s.neighbours = radio.neighbours;
                    s.bssid = NetInfo.conn(this).bssid;
                    double[] g = gw.isEmpty() ? null : NetTools.probe(gw, 3);
                    if (g != null) { s.gwLoss = g[0]; s.gwMs = g[1]; }
                    if (target == null)
                        for (String t : Prefs.targets(this)) {
                            double[] r = NetTools.probe(t, 2);
                            if (r != null && r[0] < 100) { target = t; break; }
                        }
                    double[] e = NetTools.probe(target == null ? Prefs.targets(this).get(0) : target, 3);
                    if (e != null) { s.extLoss = e[0]; s.extMs = e[1]; }
                    s.invalid = offWifi || !route.equals(NetInfo.route(this));
                }
                long now = SystemClock.elapsedRealtime(), bytes = received();
                s.rx = Math.max(0, bytes - lastBytes) * 1000.0 / Math.max(1, now - lastTime);
                lastBytes = bytes;
                lastTime = now;
                s.powerSave = pm.isPowerSaveMode();
                s.thermal = Probe.thermal(this);
                samples.add(s);
                live = getString(R.string.observe_live, (now - start) / 1000, Fmt.rate(s.rx))
                        + (s.wifi ? "\n" + getString(R.string.observe_live_wifi, s.rssi, Fmt.ms(s.gwMs), Fmt.ms(s.extMs))
                        : "\n" + getString(R.string.not_connected));
            }
        } catch (Exception e) {
            live = getString(R.string.observe_error, e.getClass().getSimpleName());
        } finally {
            if (wake.isHeld()) wake.release();
        }
        int seconds = (int) ((SystemClock.elapsedRealtime() - start) / 1000);
        JSONObject summary = summary(samples, seconds);
        lastSession = Store.addSession(this, Store.OBSERVE, wall, System.currentTimeMillis(), null, summary.toString());
        running = false;
        live = "";
        Notify.background(this);
        if (Notify.allowed(this)) {
            Notification n = Notify.builder(this, Notify.DONE).setContentTitle(getString(R.string.observe_done))
                    .setContentText(getString(R.string.observe_done_text)).setAutoCancel(true)
                    .setContentIntent(Notify.activity(this, 4, MainActivity.class)).build();
            Notify.manager(this).notify(Notify.ID_OBSERVE_DONE, n);
        }
        stopSelf();
    }

    /** Language-free summary: findings by code plus the key numbers. */
    static JSONObject summary(List<Analyzer.Sample> samples, int seconds) {
        Analyzer.Summary s = new Analyzer.Summary(samples);
        JSONObject o = Json.obj();
        Json.put(o, "seconds", seconds);
        Json.put(o, "samples", samples.size());
        Json.put(o, "gatewayMeasured", s.gatewayMeasured);
        Json.put(o, "internetMeasured", s.internetMeasured);
        Json.put(o, "onlineSamples", s.online());
        Json.put(o, "complete", s.complete());
        Json.put(o, "findings", Json.findings(Analyzer.findings(samples)));
        Json.put(o, "downAvg", Analyzer.mean(s.speed));
        Json.put(o, "downPeak", s.peak);
        Json.put(o, "routerAnswers", s.routerAnswers);
        Json.put(o, "gwIdle", Analyzer.median(s.gwIdle));
        Json.put(o, "gwBusy", Analyzer.median(s.gwBusy));
        Json.put(o, "extIdle", Analyzer.median(s.extIdle));
        Json.put(o, "extBusy", Analyzer.median(s.extBusy));
        double lo = 0, hi = -127;
        for (double r : s.rssi) { lo = Math.min(lo, r); hi = Math.max(hi, r); }
        Json.put(o, "rssiMin", s.rssi.isEmpty() ? -127 : lo);
        Json.put(o, "rssiMax", s.rssi.isEmpty() ? -127 : hi);
        Json.put(o, "roams", s.roams.size());
        return o;
    }

    @Override public void onDestroy() {
        stop = true;
        super.onDestroy();
    }
}
