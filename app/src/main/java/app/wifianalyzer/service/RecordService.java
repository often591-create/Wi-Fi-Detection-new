package app.wifianalyzer.service;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.Toast;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.core.Roaming;
import app.wifianalyzer.data.Prefs;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.net.CellReader;
import app.wifianalyzer.net.NetInfo;
import app.wifianalyzer.ui.MainActivity;
import java.util.ArrayList;
import java.util.List;

/**
 * Records Wi-Fi and/or one SIM slot every second into a history session, also with the screen off
 * or another app in front. The UI reads the live fields; marks are added with {@link #mark}.
 */
public class RecordService extends Service {
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(app.wifianalyzer.data.Lang.wrap(base));
    }

    public static final String STOP = "app.wifianalyzer.record.STOP";
    private static final String KIND = "kind", TITLE = "title", SITE = "site", PLAN = "plan", SLOT = "slot",
            SCALE = "scale", BEFORE = "before";
    /** A forgotten recording stops itself after this long. */
    public static final long LIMIT = 12 * 3_600_000L;

    public static volatile boolean running;
    public static volatile boolean saveFailed;
    private static volatile RecordService active;
    public static volatile long session = -1, started;
    public static volatile String kind = "";
    public static volatile int slot = -1;
    public static volatile int lastRssi = -127, count, min = 0, max = -127;
    private static long sum;
    /** Recent values for the live chart: Wi-Fi dBm, or RSRP for cell sessions (-999 = none). */
    public static final List<Integer> recent = new ArrayList<>();
    public static final List<Roaming.Event> roams = new ArrayList<>();
    public static volatile CellReader.Snapshot lastCell;

    private HandlerThread thread;
    private Handler worker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wake;
    private final Roaming roaming = new Roaming();
    private volatile boolean stopped;
    private volatile boolean failed;
    private long recordingId = -1, recordingStarted;
    private String recordingKind;
    private int recordingSlot;
    private int tick;
    private static final int ID_SAVE_ERROR = 70;

    public static void start(Context c, String kind, String title, String site, String plan, int slot) {
        start(c, kind, title, site, plan, slot, 0, 0);
    }

    /** {@code scale}: plan width in metres or 0; {@code before}: the survey this one re-measures, or 0. */
    public static void start(Context c, String kind, String title, String site, String plan, int slot, double scale, long before) {
        Intent i = new Intent(c, RecordService.class).putExtra(KIND, kind).putExtra(TITLE, title).putExtra(SITE, site)
                .putExtra(PLAN, plan).putExtra(SLOT, slot).putExtra(SCALE, scale).putExtra(BEFORE, before);
        Notify.start(c, i);
    }

    public static void stop(Context c) {
        c.startService(new Intent(c, RecordService.class).setAction(STOP));
    }

    public static synchronized int average() { return count == 0 ? -127 : (int) Math.round(sum / (double) count); }

    /** One reading captured before a naming dialog. The saved row is also the row displayed on the map. */
    public static final class MarkSnapshot {
        public final long session;
        public final Store.WifiRow wifi;
        private final Store.CellRow cell;
        private MarkSnapshot(long session, Store.WifiRow wifi, Store.CellRow cell) {
            this.session = session;
            this.wifi = wifi;
            this.cell = cell;
        }
    }

    public interface MarkCallback { void saved(Store.WifiRow row, boolean success); }

    public static MarkSnapshot captureMark(Context c, long expectedSession) {
        RecordService service = active;
        if (service == null || service.stopped || service.recordingId != expectedSession) return null;
        MarkSnapshot point;
        if (Store.WIFI.equals(service.recordingKind)) {
            Store.WifiRow r = new Store.WifiRow();
            r.t = System.currentTimeMillis();
            r.rssi = recentAverage(5);
            NetInfo.Conn k = NetInfo.conn(c.getApplicationContext());
            r.link = k.link;
            r.freq = k.freq;
            r.bssid = k.bssid;
            r.ssid = k.ssid;
            point = new MarkSnapshot(expectedSession, r, null);
        } else {
            point = new MarkSnapshot(expectedSession, null, cellRow(lastCell));
        }
        return active == service && !service.stopped ? point : null;
    }

    /** Queue the captured point with the samples; a stopped or replaced recording never receives it. */
    public static void saveMark(Context c, MarkSnapshot point, String label, double x, double y, MarkCallback callback) {
        RecordService service = active;
        if (point == null || service == null) {
            markFinished(c, point, false, callback);
            return;
        }
        synchronized (service) {
            if (service.stopped || active != service || service.recordingId != point.session) {
                markFinished(c, point, false, callback);
                return;
            }
            if (point.wifi != null) {
                point.wifi.mark = label;
                point.wifi.x = x;
                point.wifi.y = y;
            } else point.cell.mark = label;
            boolean queued = service.worker.post(() -> {
                boolean ok = !service.failed && (point.wifi != null ? service.saveWifi(point.wifi) : service.saveCell(point.cell));
                markFinished(c, point, ok, callback);
            });
            if (!queued) markFinished(c, point, false, callback);
        }
    }

    private static void markFinished(Context c, MarkSnapshot point, boolean ok, MarkCallback callback) {
        new Handler(Looper.getMainLooper()).post(() -> {
            if (callback != null) callback.saved(point == null ? null : point.wifi, ok);
            else if (!ok) Toast.makeText(c.getApplicationContext(), R.string.data_mark_not_saved, Toast.LENGTH_LONG).show();
        });
    }

    /** Adds a named point immediately. x/y are plan fractions or -1. */
    public static void mark(Context c, String label, double x, double y) {
        saveMark(c, captureMark(c, session), label, x, y, null);
    }

    public static synchronized int recentAverage(int n) {
        int total = 0, used = 0;
        for (int i = recent.size() - 1; i >= 0 && used < n; i--) {
            int v = recent.get(i);
            if (v > -900 && v > -127) { total += v; used++; }
        }
        return used == 0 ? -127 : Math.round(total / (float) used);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && STOP.equals(i.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running || i == null) {
            if (!running) stopSelf();
            return START_NOT_STICKY;
        }
        try {
            Notify.foreground(this, Notify.ID_RECORD, notification(getString(R.string.record_starting)),
                    Notify.TYPE_SPECIAL | Notify.locationIfGranted(this));
        } catch (RuntimeException e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        stopped = false;
        failed = false;
        saveFailed = false;
        kind = recordingKind = i.getStringExtra(KIND) == null ? Store.WIFI : i.getStringExtra(KIND);
        slot = recordingSlot = i.getIntExtra(SLOT, -1);
        boolean wifiSurvey = Store.WIFI.equals(kind);
        try {
            recordingId = Store.newRecording(this, kind, i.getStringExtra(TITLE), i.getStringExtra(SITE), i.getStringExtra(PLAN),
                    i.getDoubleExtra(SCALE, 0), android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL,
                    wifiSurvey ? Prefs.calibration(this) : 0, i.getLongExtra(BEFORE, 0));
        } catch (RuntimeException e) {
            recordingId = -1;
        }
        if (recordingId < 0) { failSaving(); return START_NOT_STICKY; }
        session = recordingId;
        started = recordingStarted = System.currentTimeMillis();
        synchronized (RecordService.class) {
            recent.clear();
            roams.clear();
            count = 0;
            sum = 0;
            min = 0;
            max = -127;
        }
        lastCell = null;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wifianalyzer:record");
        wake.acquire(LIMIT + 60_000);
        thread = new HandlerThread("record");
        thread.start();
        worker = new Handler(thread.getLooper());
        active = this;
        running = true;
        Notify.manager(this).cancel(ID_SAVE_ERROR);
        worker.post(sample);
        return START_NOT_STICKY;
    }

    private final Runnable sample = new Runnable() {
        @Override public void run() {
            if (stopped) return;
            long now = System.currentTimeMillis();
            if (now - recordingStarted > LIMIT) { stopSelf(); return; }
            if (recordingKind.equals(Store.WIFI) && !wifi(now)) return;
            if (recordingSlot >= 0 && tick % 2 == 0) cell();
            if (stopped) return;
            if (tick % 5 == 0) {
                long secs = (now - recordingStarted) / 1000;
                Notify.manager(RecordService.this).notify(Notify.ID_RECORD, notification(getString(R.string.record_progress,
                        Fmt.clock(secs), recordingKind.equals(Store.WIFI) ? lastRssi + " dBm" : rsrpText())));
            }
            tick++;
            worker.postDelayed(this, 1000);
        }
    };

    private String rsrpText() {
        CellReader.Snapshot s = lastCell;
        return s == null || s.rsrp == null ? "-" : "RSRP " + s.rsrp;
    }

    private boolean wifi(long now) {
        NetInfo.Conn k = NetInfo.conn(this);
        Store.WifiRow r = new Store.WifiRow();
        r.t = now;
        r.rssi = k.connected ? k.rssi : -127;
        r.link = k.link;
        r.freq = k.freq;
        r.bssid = k.bssid;
        r.ssid = k.ssid;
        if (!saveWifi(r)) return false;
        if (active != this) return true;
        roaming.offer(now, k.connected ? k.bssid : null, k.rssi);
        synchronized (RecordService.class) {
            if (active != this) return true;
            lastRssi = r.rssi;
            push(r.rssi);
            if (r.rssi > -127) {
                if (count == 0) { min = r.rssi; max = r.rssi; }
                min = Math.min(min, r.rssi);
                max = Math.max(max, r.rssi);
                sum += r.rssi;
                count++;
            }
            if (roaming.events().size() > roams.size()) roams.add(roaming.events().get(roaming.events().size() - 1));
        }
        return true;
    }

    private void cell() {
        CellReader.read(this, recordingSlot, s -> {
            if (stopped) return;
            final Store.CellRow r = cellRow(s);
            if (worker != null) worker.post(() -> {
                if (stopped || !saveCell(r) || active != RecordService.this) return;
                lastCell = s;
                if (!recordingKind.equals(Store.WIFI)) synchronized (RecordService.class) {
                    if (active == RecordService.this) push(s.rsrp == null ? -999 : s.rsrp);
                }
            });
        });
    }

    private boolean saveWifi(Store.WifiRow row) {
        try { if (Store.addWifi(this, recordingId, row) >= 0) return true; } catch (RuntimeException ignored) { }
        failSaving();
        return false;
    }

    private boolean saveCell(Store.CellRow row) {
        try { if (Store.addCell(this, recordingId, row) >= 0) return true; } catch (RuntimeException ignored) { }
        failSaving();
        return false;
    }

    private synchronized void failSaving() {
        if (failed) return;
        failed = true;
        stopped = true;
        if (worker != null) worker.removeCallbacks(sample);
        main.post(() -> {
            reportSaveFailure();
            stopSelf();
        });
    }

    private void reportSaveFailure() {
        saveFailed = true;
        Toast.makeText(getApplicationContext(), R.string.data_record_save_failed, Toast.LENGTH_LONG).show();
        if (Notify.allowed(this)) {
            try {
                Notify.manager(this).notify(ID_SAVE_ERROR, Notify.builder(this, Notify.DONE)
                        .setContentTitle(getString(R.string.record_title)).setContentText(getString(R.string.data_record_save_failed))
                        .setStyle(new Notification.BigTextStyle().bigText(getString(R.string.data_record_save_failed)))
                        .setAutoCancel(true).setContentIntent(Notify.activity(this, ID_SAVE_ERROR, MainActivity.class)).build());
            } catch (RuntimeException ignored) { }
        }
    }

    static Store.CellRow cellRow(CellReader.Snapshot s) {
        Store.CellRow r = new Store.CellRow();
        r.t = System.currentTimeMillis();
        if (s == null || s.problem != null) return r;
        r.type = s.type;
        if (s.rsrp != null) r.rsrp = s.rsrp;
        if (s.rsrq != null) r.rsrq = s.rsrq;
        if (s.sinr != null) r.sinr = s.sinr;
        if (s.pci != null) r.pci = s.pci;
        if (s.channel != null) r.channel = s.channel;
        if (s.area != null) r.area = s.area;
        r.band = s.band;
        r.cell = s.cellId;
        r.plmn = s.plmn;
        if (s.locationAgeMs >= 0 && s.locationAgeMs < 120_000) { r.lat = s.lat; r.lon = s.lon; }
        return r;
    }

    private static void push(int v) {
        recent.add(v);
        if (recent.size() > 1800) recent.remove(0);
    }

    private Notification notification(String text) {
        return Notify.builder(this, Notify.RECORD).setContentTitle(getString(R.string.record_title)).setContentText(text)
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(Notify.activity(this, 7, MainActivity.class))
                .addAction(Notify.action(this, R.string.stop_record, Notify.service(this, 8, RecordService.class, STOP)))
                .build();
    }

    @Override public void onDestroy() {
        synchronized (this) {
            stopped = true;
            if (worker != null) worker.removeCallbacks(sample);
            if (active == this) {
                active = null;
                running = false;
                session = -1;
            }
            final long id = recordingId;
            if (id >= 0) {
                final Context app = getApplicationContext();
                final Handler h = worker;
                Runnable end = () -> {
                    try { Store.endRecording(app, id); }
                    catch (RuntimeException e) { main.post(this::reportSaveFailure); }
                };
                if (h == null || !h.post(end)) end.run();
            }
            if (thread != null) thread.quitSafely();
        }
        if (wake != null && wake.isHeld()) wake.release();
        Notify.background(this);
        super.onDestroy();
    }
}
