package app.wifianalyzer.service;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Finding;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.core.Judge;
import app.wifianalyzer.data.Prefs;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.net.NetInfo;
import app.wifianalyzer.net.Probe;
import app.wifianalyzer.ui.MainActivity;
import app.wifianalyzer.ui.Texts;
import java.util.Collections;
import java.util.List;

/**
 * Background lag monitor. Screen on: every 15 s. Screen off: an alarm every minute that Android may
 * stretch while the phone sleeps (or a wake lock every minute when the user chose precise mode).
 * Every check is logged so gaps are visible instead of hidden.
 */
public class MonitorService extends Service {
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(app.wifianalyzer.data.Lang.wrap(base));
    }

    public static final String STOP = "app.wifianalyzer.monitor.STOP", CHECK = "app.wifianalyzer.monitor.CHECK";
    public static final long ON_INTERVAL = 15_000, OFF_INTERVAL = 60_000;

    public static volatile boolean running;
    /** Last result line for the home screen. */
    public static volatile String status = "";
    public static volatile long lastCheck;

    private HandlerThread thread;
    private Handler worker;
    private PowerManager.WakeLock wake;
    private final Judge.Gate gate = new Judge.Gate();
    private volatile boolean stopped;
    private BroadcastReceiver screen;

    private final Runnable check = new Runnable() {
        @Override public void run() {
            runCheck();
            schedule();
        }
    };

    /** One check without scheduling; storage failures remain visible while later checks can retry. */
    void runCheck() {
        if (stopped) return;
        try {
            once();
        } catch (SaveFailure e) {
            publishStatus(getString(R.string.monitor_save_failed));
        } catch (Exception e) {
            publishStatus(getString(R.string.monitor_error, e.getClass().getSimpleName()));
        }
        synchronized (this) {
            if (!stopped) try {
                Notify.manager(this).notify(Notify.ID_MONITOR, ongoing(status));
            } catch (RuntimeException ignored) {
                // A notification failure must not end the monitor's worker or its next check.
            }
        }
    }

    public static void start(Context c) {
        Prefs.monitorOn(c, true);
        Notify.start(c, new Intent(c, MonitorService.class));
    }

    public static void stop(Context c) {
        Prefs.monitorOn(c, false);
        c.stopService(new Intent(c, MonitorService.class));
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String action = i == null ? null : i.getAction();
        if (STOP.equals(action)) {
            Prefs.monitorOn(this, false);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (CHECK.equals(action) && !Prefs.monitorOn(this)) {
            stopSelf(); // Ignore any alarm delivered after the user already disabled monitoring.
            return START_NOT_STICKY;
        }
        if (thread != null) {
            // Already running: an alarm only asks for a check (entering the foreground again from the
            // background would drop the location type). A repeated foreground start must still be answered.
            if (!CHECK.equals(action)) {
                try {
                    Notify.foreground(this, Notify.ID_MONITOR, ongoing(getString(R.string.monitor_running)), Notify.TYPE_SPECIAL);
                } catch (RuntimeException ignored) {
                }
            }
            now();
            return START_STICKY;
        }
        try {
            Notify.foreground(this, Notify.ID_MONITOR, ongoing(getString(R.string.monitor_running)),
                    Notify.TYPE_SPECIAL | Notify.locationIfGranted(this));
        } catch (RuntimeException e) {
            status = getString(R.string.monitor_refused);
            stopSelf();
            return START_NOT_STICKY;
        }
        {
            running = true;
            status = getString(R.string.monitor_first);
            thread = new HandlerThread("monitor", android.os.Process.THREAD_PRIORITY_BACKGROUND);
            thread.start();
            worker = new Handler(thread.getLooper());
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wifianalyzer:monitor");
            wake.setReferenceCounted(false);
            screen = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent x) {
                    if (Intent.ACTION_SCREEN_ON.equals(x.getAction())) now();
                }
            };
            Notify.register(this, screen, new IntentFilter(Intent.ACTION_SCREEN_ON));
            now();
        }
        // If Android ends the process, it restarts the service (and the monitor stays on).
        return START_STICKY;
    }

    private synchronized void now() {
        if (stopped || worker == null) return;
        worker.removeCallbacks(check);
        // Hold the CPU only for the duration of one check.
        wake.acquire(60_000);
        worker.post(check);
    }

    private synchronized void schedule() {
        if (stopped) return;
        // One pending check at a time: a check started by "screen on" must not leave a second chain running.
        worker.removeCallbacks(check);
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            PendingIntent p = PendingIntent.getService(this, 9, new Intent(this, MonitorService.class).setAction(CHECK),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            am.cancel(p);
            if (pm.isInteractive()) {
                worker.postDelayed(check, ON_INTERVAL);
                if (wake.isHeld()) wake.release();
            } else if (Prefs.preciseOff(this)) {
                wake.acquire(OFF_INTERVAL + 60_000);
                worker.postDelayed(check, OFF_INTERVAL);
            } else {
                if (wake.isHeld()) wake.release();
                long at = SystemClock.elapsedRealtime() + OFF_INTERVAL;
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, p);
            }
        } catch (RuntimeException e) {
            status = getString(R.string.monitor_error, e.getClass().getSimpleName());
            // Retain one retry even if an OEM rejects alarm/wake operations. It may run late
            // while asleep, but the HandlerThread must remain alive for screen-on checks.
            worker.removeCallbacks(check);
            worker.postDelayed(check, OFF_INTERVAL);
        }
    }

    private void once() {
        long now = System.currentTimeMillis();
        synchronized (this) {
            if (stopped) return;
            lastCheck = now;
        }
        // Retention is independent of whether a network measurement is available. In particular,
        // the offline branch below writes a new row too, and must not bypass daily maintenance.
        pruneIfDue(now);
        if (stopped) return;
        if (DownloadService.running) {
            gate.reset();
            publishStatus(getString(R.string.monitor_paused_download));
            return;
        }
        Judge.Net n = probeNetwork();
        if (stopped) return;
        String time = Fmt.time(now);
        Store.MonitorRow row = new Store.MonitorRow();
        row.t = now;
        if (!n.wifi) {
            gate.reset();
            publishStatus(getString(R.string.monitor_no_wifi, time));
            row.rssi = -127;
            row.gw = row.ext = row.loss = -1;
            write(() -> Store.addMonitor(this, row));
            return;
        }
        if (n.invalid) {
            // The phone changed network during the check: the figures mix two networks, so record nothing.
            gate.reset();
            publishStatus(getString(R.string.monitor_switched, time));
            return;
        }
        List<Finding> f = Judge.network(n);
        Collections.sort(f);
        boolean bad = Judge.laggy(f);
        row.rssi = n.rssi;
        row.link = n.link;
        row.gw = n.gwAvg;
        row.ext = n.extAvg;
        row.loss = n.extLoss;
        row.bad = bad;
        row.bssid = NetInfo.conn(this).bssid;
        write(() -> Store.addMonitor(this, row));
        if (!publishStatus(bad ? getString(R.string.monitor_bad, time, Texts.title(this, f.get(0)))
                : getString(R.string.monitor_ok, time, Fmt.ms(n.extAvg)))) return;
        if (gate.offer(bad, SystemClock.elapsedRealtime())) {
            Finding top = f.get(0);
            String title = getString(R.string.alert_title, Texts.title(this, top));
            String body = Texts.detail(this, top) + "\n" + Texts.advice(this, top);
            Notification a = Notify.builder(this, Notify.ALERT).setContentTitle(title).setContentText(Texts.detail(this, top))
                    .setStyle(new Notification.BigTextStyle().bigText(body)).setAutoCancel(true)
                    .setContentIntent(Notify.activity(this, 0, MainActivity.class)).build();
            write(() -> Store.addAlert(this, top.code.name(), top.score, Texts.args(top), null));
            synchronized (this) {
                if (!stopped && Notify.allowed(this)) Notify.manager(this).notify(Notify.ID_ALERT, a);
            }
        }
    }

    /** A draining worker cannot overwrite the status or notification of a later service instance. */
    private synchronized boolean publishStatus(String text) {
        if (stopped) return false;
        status = text;
        return true;
    }

    /** Kept separate so offline/storage instrumentation need not depend on the emulator's network. */
    protected Judge.Net probeNetwork() { return Probe.network(this, 10, false); }

    private void pruneIfDue(long now) {
        long pruned = Prefs.get(this).getLong("prunedAt", 0);
        if (now - pruned > 24 * 3_600_000L || pruned > now) {
            write(() -> { Store.prune(this, Prefs.keepDays(this)); return true; });
            Prefs.get(this).edit().putLong("prunedAt", now).apply();
        }
    }

    private static final class SaveFailure extends RuntimeException {
        SaveFailure(RuntimeException cause) { super(cause); }
    }

    private static void write(java.util.function.BooleanSupplier action) {
        try {
            if (action.getAsBoolean()) return;
        } catch (RuntimeException e) { throw new SaveFailure(e); }
        throw new SaveFailure(null);
    }

    private Notification ongoing(String text) {
        return Notify.builder(this, Notify.MONITOR).setContentTitle(getString(R.string.monitor_title)).setContentText(text)
                .setOngoing(true).setContentIntent(Notify.activity(this, 0, MainActivity.class))
                .addAction(Notify.action(this, R.string.stop_monitor, Notify.service(this, 1, MonitorService.class, STOP)))
                .build();
    }

    @Override public synchronized void onDestroy() {
        stopped = true;
        running = false;
        status = "";
        if (screen != null) unregisterReceiver(screen);
        if (worker != null) worker.removeCallbacksAndMessages(null);
        if (thread != null) thread.quit();
        if (wake != null && wake.isHeld()) wake.release();
        AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
        am.cancel(PendingIntent.getService(this, 9, new Intent(this, MonitorService.class).setAction(CHECK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        Notify.background(this);
        super.onDestroy();
    }
}
