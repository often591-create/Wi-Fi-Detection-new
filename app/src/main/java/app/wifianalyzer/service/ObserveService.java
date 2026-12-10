package app.wifianalyzer.service;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.TrafficStats;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Analyzer;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.core.Judge;
import app.wifianalyzer.data.Json;
import app.wifianalyzer.data.PendingObservation;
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

    public static final String STOP = "app.wifianalyzer.observe.STOP", RETRY = "app.wifianalyzer.observe.RETRY";
    public static final int LIMIT_SECONDS = 600;
    public static volatile boolean running;
    public static volatile boolean saving;
    /** Live line for the tools page. */
    public static volatile String live = "";
    /** Id of the last finished analysis session, -1 if none in this process. */
    public static volatile long lastSession = -1;
    private static volatile ObserveService active;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stop;
    private boolean working;
    private int latestStartId;

    public static void start(Context c) { Notify.start(c, new Intent(c, ObserveService.class)); }

    public static void finish(Context c) { c.startService(new Intent(c, ObserveService.class).setAction(STOP)); }

    public static boolean hasPending(Context c) { return PendingObservation.get(c) != null; }

    public static String pendingSummary(Context c) {
        PendingObservation.Result r = PendingObservation.get(c);
        return r == null ? "" : r.summary;
    }

    public static boolean pendingDurable(Context c) {
        PendingObservation.Result r = PendingObservation.get(c);
        return r != null && r.durable;
    }

    public static void retrySave(Context c) { Notify.start(c, new Intent(c, ObserveService.class).setAction(RETRY)); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        latestStartId = id;
        if (i != null && STOP.equals(i.getAction())) {
            stop = true;
            if (active != null) active.stop = true;
            if (!working) stopSelfResult(id);
            return START_NOT_STICKY;
        }
        boolean retry;
        try {
            retry = hasPending(this);
            Notify.foreground(this, Notify.ID_OBSERVE, Notify.builder(this, Notify.OBSERVE)
                    .setContentTitle(getString(R.string.observe_card))
                    .setContentText(getString(retry || saving ? R.string.observe_saving : R.string.observe_running_text))
                    .setOngoing(true).setContentIntent(Notify.activity(this, 4, MainActivity.class))
                    .addAction(Notify.action(this, R.string.observe_finish, Notify.service(this, 5, ObserveService.class, STOP)))
                    .build(), Notify.TYPE_SPECIAL | (retry || saving ? 0 : Notify.locationIfGranted(this)));
        } catch (RuntimeException e) {
            live = getString(R.string.observe_refused);
            if (!working) stopSelfResult(id);
            return START_NOT_STICKY;
        }
        // Repeated starts must acknowledge startForegroundService, but must not create another worker.
        if (working) return START_NOT_STICKY;
        if (active != null && active != this && running) {
            // An earlier instance is still draining after onDestroy. Its result must be saved first.
            stopSelfResult(id);
            return START_NOT_STICKY;
        }
        if (!retry && i != null && RETRY.equals(i.getAction())) {
            stopSelfResult(id); // Duplicate retry after a successful save: do not start a new analysis.
            return START_NOT_STICKY;
        }
        if (!Store.beginObservation()) { stopSelfResult(id); return START_NOT_STICKY; }
        working = true;
        active = this;
        running = true;
        saving = retry;
        stop = false;
        lastSession = -1;
        live = getString(retry ? R.string.observe_saving : R.string.observe_starting);
        Notify.manager(this).cancel(Notify.ID_OBSERVE_DONE);
        new Thread(retry ? this::saveAndFinish : this::observe, "observe").start();
        return START_NOT_STICKY;
    }

    private static long received() {
        // Everything except mobile traffic, i.e. mostly Wi-Fi.
        long all = TrafficStats.getTotalRxBytes(), mobile = TrafficStats.getMobileRxBytes();
        return all == TrafficStats.UNSUPPORTED ? 0 : all - Math.max(0, mobile);
    }

    private void observe() {
        PowerManager.WakeLock wake = null;
        List<Analyzer.Sample> samples = new ArrayList<>();
        long start = SystemClock.elapsedRealtime(), lastBytes = received(), lastTime = start;
        long wall = System.currentTimeMillis();
        String target = null;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wifianalyzer:observe");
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
            try { if (wake != null && wake.isHeld()) wake.release(); }
            catch (RuntimeException ignored) { } // Keep the finished summary even if wake cleanup fails.
        }
        int seconds = (int) ((SystemClock.elapsedRealtime() - start) / 1000);
        try {
            PendingObservation.retain(this, wall, System.currentTimeMillis(), summary(samples, seconds));
            saving = true;
            live = getString(R.string.observe_saving);
            saveAndFinish();
        } catch (RuntimeException e) {
            main.post(() -> complete(-1));
        }
    }

    private void saveAndFinish() {
        long saved;
        try { saved = PendingObservation.save(this); }
        catch (RuntimeException e) { saved = -1; }
        final long id = saved;
        main.post(() -> complete(id));
    }

    /** Main-thread completion cannot interleave with onStartCommand and clear a newer run's state. */
    private void complete(long id) {
        try {
            if (active != this) return;
            lastSession = id;
            live = id >= 0 ? "" : getString(pendingDurable(this)
                    ? R.string.observe_save_failed : R.string.observe_save_failed_memory);
            Notify.background(this);
            if (Notify.allowed(this)) {
                String text = id >= 0 ? getString(R.string.observe_done_text) : live;
                Notification n = Notify.builder(this, Notify.DONE)
                        .setContentTitle(getString(id >= 0 ? R.string.observe_done : R.string.observe_card))
                        .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
                        .setContentIntent(Notify.activity(this, 4, MainActivity.class)).build();
                Notify.manager(this).notify(Notify.ID_OBSERVE_DONE, n);
            }
        } catch (RuntimeException ignored) {
            // Notification delivery is independent of whether the result was committed.
        } finally {
            working = false;
            if (active == this) {
                Store.endObservation();
                active = null;
                running = false;
                saving = false;
            }
            stopSelfResult(latestStartId);
        }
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
        Notify.background(this);
        super.onDestroy();
    }
}
