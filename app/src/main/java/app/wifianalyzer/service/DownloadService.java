package app.wifianalyzer.service;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.system.Os;
import android.system.StructStatVfs;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Downloader;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.net.NetInfo;
import app.wifianalyzer.ui.DownloadActivity;
import app.wifianalyzer.ui.Texts;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.channels.FileChannel;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps a download running in the foreground, with the screen off too. When the network drops for
 * longer than the downloader's own retries, it waits (up to 30 minutes) and resumes by itself.
 */
public class DownloadService extends Service {
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(app.wifianalyzer.data.Lang.wrap(base));
    }

    public static final String PAUSE = "app.wifianalyzer.download.PAUSE", CANCEL = "app.wifianalyzer.download.CANCEL";
    public static final long WAIT_LIMIT = 30 * 60_000L;
    public static volatile boolean running, waiting;
    public static volatile String status = "";
    public static volatile int percent = -1;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile Downloader job;
    private volatile Downloader.Cancellation cancellation = new Downloader.Cancellation();
    private volatile FileChannel channel;
    private volatile boolean pauseWanted, cancelWanted;
    private final Object networkLock = new Object();
    private long lastBytes, lastTime, total;
    private long attemptReceived;
    private double speed;

    public static SharedPreferences state(Context c) { return c.getSharedPreferences("download", MODE_PRIVATE); }

    /** Uses the normal route (VPN included) but refuses metered networks unless allowed. */
    public static Downloader.Opener opener(Context c, final boolean metered) {
        final Context app = c.getApplicationContext();
        return (URL url) -> {
            if (!metered && (NetInfo.cm(app).getActiveNetwork() == null || NetInfo.metered(app)))
                throw new IOException("no unmetered network");
            return (HttpURLConnection) url.openConnection();
        };
    }

    public static void discard(Context c) {
        String uri = state(c).getString("uri", "");
        if (!uri.isEmpty())
            try {
                DocumentsContract.deleteDocument(c.getContentResolver(), Uri.parse(uri));
            } catch (Exception ignored) {
            }
        state(c).edit().clear().apply();
        status = c.getString(R.string.dl_cancelled);
        percent = -1;
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String action = i == null ? null : i.getAction();
        if (PAUSE.equals(action) || CANCEL.equals(action)) {
            if (!running) { stopSelf(); return START_NOT_STICKY; }
            if (CANCEL.equals(action)) cancelWanted = true; else pauseWanted = true;
            status = getString(R.string.dl_stopping);
            cancellation.stop();
            synchronized (networkLock) { networkLock.notifyAll(); }
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        try {
            Notify.foreground(this, Notify.ID_DOWNLOAD, progress(getString(R.string.dl_connecting), -1), Notify.TYPE_DATA_SYNC);
        } catch (RuntimeException e) {
            status = getString(R.string.dl_refused);
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        waiting = false;
        pauseWanted = cancelWanted = false;
        cancellation = new Downloader.Cancellation();
        status = getString(R.string.dl_connecting);
        percent = -1;
        new Thread(this::loop, "download").start();
        return START_NOT_STICKY;
    }

    /** Android 15+: data-sync services may run 6 hours a day; pause cleanly when the system says time is up. */
    @Override public void onTimeout(int startId, int type) {
        pauseWanted = true;
        status = getString(R.string.dl_timeout);
        cancellation.stop();
        synchronized (networkLock) { networkLock.notifyAll(); }
        // Do not depend on a slow provider or hash read finishing before Android's grace period.
        Notify.background(this);
        stopSelf();
    }

    private void loop() {
        String message;
        boolean ok;
        Downloader.Recovery recovery = new Downloader.Recovery(WAIT_LIMIT);
        while (true) {
            String[] r = download();
            message = r[0];
            ok = "ok".equals(r[1]);
            if (!"network".equals(r[1]) || pauseWanted || cancelWanted) break;
            // One recovery budget covers every failed attempt, including failures while a network
            // is already available. Wall-clock changes must not extend the recovery window.
            long retryUntil = recovery.afterFailure(SystemClock.elapsedRealtime(), attemptReceived);
            if (!waitForNetwork(retryUntil)) {
                message = getString(pauseWanted || cancelWanted ? R.string.dl_paused : R.string.dl_gave_up);
                break;
            }
        }
        final String text = message;
        final boolean done = ok;
        ui.post(() -> {
            if (cancelWanted) {
                discard(DownloadService.this);
            } else {
                status = text;
                if (done) { state(DownloadService.this).edit().clear().apply(); percent = 100; }
            }
            running = false;
            waiting = false;
            Notify.background(DownloadService.this);
            if (!cancelWanted && !pauseWanted && Notify.allowed(DownloadService.this))
                Notify.manager(DownloadService.this).notify(Notify.ID_DOWNLOAD_DONE,
                        Notify.builder(DownloadService.this, Notify.DONE).setContentTitle(getString(R.string.dl_title))
                                .setContentText(text).setAutoCancel(true)
                                .setContentIntent(Notify.activity(DownloadService.this, 2, DownloadActivity.class)).build());
            stopSelf();
        });
    }

    /** Waits for a usable network; false after the limit or when the user pauses/cancels. */
    private boolean waitForNetwork(long until) {
        if (SystemClock.elapsedRealtime() >= until || pauseWanted || cancelWanted) return false;
        waiting = true;
        status = getString(R.string.dl_waiting);
        Notify.manager(this).notify(Notify.ID_DOWNLOAD, progress(status, percent));
        boolean metered = state(this).getBoolean("metered", false);
        ConnectivityManager cm = NetInfo.cm(this);
        NetworkRequest.Builder b = new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        if (!metered) b.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) {
                synchronized (networkLock) { networkLock.notifyAll(); }
            }
        };
        try {
            cm.registerNetworkCallback(b.build(), cb);
            synchronized (networkLock) {
                while (!pauseWanted && !cancelWanted && SystemClock.elapsedRealtime() < until && !usable(metered))
                    networkLock.wait(Math.min(5000, Math.max(1, until - SystemClock.elapsedRealtime())));
            }
        } catch (InterruptedException | RuntimeException ignored) {
        } finally {
            try { cm.unregisterNetworkCallback(cb); } catch (RuntimeException ignored) { }
            waiting = false;
        }
        // Give the new network a moment to settle before reconnecting.
        for (int i = 0; i < 10 && !pauseWanted && !cancelWanted && SystemClock.elapsedRealtime() < until; i++)
            try { Thread.sleep(200); } catch (InterruptedException ignored) { break; }
        return !pauseWanted && !cancelWanted && SystemClock.elapsedRealtime() < until && usable(metered);
    }

    private boolean usable(boolean metered) {
        ConnectivityManager cm = NetInfo.cm(this);
        Network n = cm.getActiveNetwork();
        if (n == null) return false;
        NetworkCapabilities k = cm.getNetworkCapabilities(n);
        return k != null && k.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && (metered || k.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
    }

    /** One attempt. Returns {message, outcome} with outcome ok, paused, network or failed. */
    private String[] download() {
        SharedPreferences s = state(this);
        PowerManager.WakeLock wake = ((PowerManager) getSystemService(POWER_SERVICE))
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wifianalyzer:download");
        @SuppressWarnings("deprecation")
        WifiManager.WifiLock wifi = NetInfo.wifi(this).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "wifianalyzer:download");
        ParcelFileDescriptor file = null;
        try {
            wake.acquire(12 * 3_600_000L);
            wifi.acquire();
            Downloader.Opener opener = opener(this, s.getBoolean("metered", false));
            Downloader.Info info;
            try {
                info = Downloader.probe(opener, s.getString("url", ""), cancellation);
            } catch (Downloader.Fatal e) {
                throw e;
            } catch (IOException e) {
                if (pauseWanted || cancelWanted || cancellation.isStopped())
                    return new String[]{getString(R.string.dl_paused), "paused"};
                String text = String.valueOf(e.getMessage()).contains("unmetered") ? getString(R.string.dl_no_wifi)
                        : getString(R.string.dl_failed, e.getClass().getSimpleName());
                return new String[]{text, "network"};
            }
            long[] progress = s.getBoolean("restart", false) ? null : parse(s.getString("progress", ""));
            String oldTag = s.getString("tag", "");
            if (progress != null) {
                boolean hasHash = !s.getString("sha256", "").trim().isEmpty();
                Downloader.Resume r = Downloader.resume(s.getLong("size", -1), info.size, oldTag, info.tag,
                        s.getString("resource", ""), info.resource, hasHash);
                if (r == Downloader.Resume.CHANGED) throw new Downloader.Fatal(Downloader.CHANGED);
                // Nothing proves the saved bytes belong to the file offered now: start over rather than risk a mixed file.
                if (r == Downloader.Resume.RESTART) progress = null;
            }
            file = getContentResolver().openFileDescriptor(Uri.parse(s.getString("uri", "")), "rw");
            if (file == null) throw new SecurityException();
            FileChannel out = new FileOutputStream(file.getFileDescriptor()).getChannel();
            channel = out;
            final Downloader d = new Downloader(opener, info, out, progress, cancellation,
                    !s.getString("sha256", "").trim().isEmpty());
            long have = d.received.get();
            attemptReceived = have;
            if (have == 0) out.truncate(0);
            total = info.size;
            StructStatVfs fs = Os.fstatvfs(file.getFileDescriptor());
            if (total > 0 && fs.f_bavail * fs.f_frsize < total - have + (100L << 20))
                return new String[]{getString(R.string.dl_need_space, Fmt.size(total - have)), "failed"};
            // Keep the accepted progress and its identity in one checkpoint. In particular, never
            // pair a new validator/resource with stale progress after a restart or an app upgrade.
            s.edit().putLong("size", info.size).putString("tag", info.tag).putString("resource", info.resource)
                    .putString("progress", snapshot(d)).putBoolean("restart", false).apply();
            job = d;
            if (pauseWanted || cancelWanted) d.stop();
            lastBytes = have;
            lastTime = System.nanoTime();
            // SAF force() can be slow. Keep checkpoints off the main looper so Pause and onTimeout
            // can always stop the network and stopSelf immediately.
            ScheduledExecutorService reports = Executors.newSingleThreadScheduledExecutor();
            reports.scheduleWithFixedDelay(() -> { if (job == d) report(d); }, 0, 1000, TimeUnit.MILLISECONDS);
            String error;
            try { error = d.run(s.getInt("threads", 8)); }
            finally {
                attemptReceived = d.received.get();
                job = null;
                reports.shutdown();
                // Finish any older checkpoint before the final force/save or closing its file.
                boolean interrupted = Thread.interrupted();
                while (!reports.isTerminated()) try { reports.awaitTermination(1, TimeUnit.SECONDS); }
                catch (InterruptedException e) { interrupted = true; }
                if (interrupted) Thread.currentThread().interrupt();
            }
            boolean complete = d.complete();
            if (complete) {
                if (info.size >= 0) out.truncate(info.size);
                out.force(true);
                if (out.size() != d.received.get()) {
                    invalidateProgress(s);
                    throw new Downloader.Fatal(Downloader.CANNOT_WRITE);
                }
            } else if (info.ranges) {
                out.force(false);
                save(d);
            }
            if (complete) {
                long size = d.received.get();
                String expected = s.getString("sha256", "").trim().toLowerCase(Locale.US);
                String check = "";
                if (!expected.isEmpty()) {
                    ParcelFileDescriptor rd = getContentResolver().openFileDescriptor(Uri.parse(s.getString("uri", "")), "r");
                    if (rd == null) throw new SecurityException();
                    try (FileChannel in = new ParcelFileDescriptor.AutoCloseInputStream(rd).getChannel()) {
                        String actual = Downloader.sha256(in, size, cancellation);
                        if (!actual.equals(expected)) {
                            invalidateProgress(s);
                            return new String[]{getString(R.string.dl_hash_bad, actual), "failed"};
                        }
                        check = getString(R.string.dl_hash_ok);
                    }
                }
                return new String[]{getString(R.string.dl_done, s.getString("name", ""), Fmt.size(size)) + check, "ok"};
            }
            if (error == null) return new String[]{getString(R.string.dl_paused), "paused"};
            if (d.networkLost) return new String[]{Texts.download(this, error), "network"};
            return new String[]{Texts.download(this, error) + getString(R.string.dl_can_resume), "failed"};
        } catch (Downloader.Fatal e) {
            return new String[]{Texts.download(this, e.getMessage()), "failed"};
        } catch (SecurityException e) {
            return new String[]{getString(R.string.dl_no_permission), "failed"};
        } catch (Exception e) {
            if (pauseWanted || cancelWanted || cancellation.isStopped())
                return new String[]{getString(R.string.dl_paused), "paused"};
            // Only the probe and Downloader's exhausted network retries enter automatic recovery.
            // A deleted/unwritable SAF document or a failed force/read cannot be fixed by waiting
            // for connectivity, and must not repeatedly probe the server and reopen the same URI.
            return new String[]{Texts.download(this, Downloader.CANNOT_WRITE), "failed"};
        } finally {
            job = null;
            channel = null;
            try { if (file != null) file.close(); } catch (IOException ignored) { }
            if (wifi.isHeld()) wifi.release();
            if (wake.isHeld()) wake.release();
        }
    }

    private void report(Downloader d) {
        long bytes = d.received.get(), now = System.nanoTime();
        double current = (bytes - lastBytes) / Math.max(1e-3, (now - lastTime) / 1e9);
        speed = speed == 0 ? current : speed * 0.6 + current * 0.4;
        lastBytes = bytes;
        lastTime = now;
        // Snapshot first: workers may write more while force() runs. Never persist newer, unflushed progress.
        String saved = snapshot(d);
        try {
            FileChannel c = channel;
            if (c != null) {
                c.force(false);
                state(this).edit().putString("progress", saved).apply();
            }
        } catch (IOException ignored) {
        }
        percent = total > 0 ? (int) (bytes * 100 / total) : -1;
        String left = "";
        if (total > 0 && speed > 1000) left = app.wifianalyzer.data.Lang.fw(this, "　") + getString(R.string.dl_left, Fmt.clock((long) ((total - bytes) / speed)));
        String text = Fmt.size(bytes) + (total > 0 ? " / " + Fmt.size(total) : "") + "\n"
                + Fmt.rate(speed) + app.wifianalyzer.data.Lang.fw(this, "（") + Fmt.mbps(speed * 8) + app.wifianalyzer.data.Lang.fw(this, "）") + left;
        if (job == d && !pauseWanted && !cancelWanted) {
            status = text;
            Notify.manager(this).notify(Notify.ID_DOWNLOAD, progress(text.replace('\n', ' '), percent));
        }
    }

    private void save(Downloader d) {
        state(this).edit().putString("progress", snapshot(d)).apply();
    }

    static void invalidateProgress(SharedPreferences s) {
        s.edit().remove("progress").putBoolean("restart", true).apply();
        percent = -1;
    }

    private static String snapshot(Downloader d) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < d.done.length(); i++) b.append(i == 0 ? "" : ",").append(d.done.get(i));
        return b.toString();
    }

    private static long[] parse(String s) {
        if (s.isEmpty()) return null;
        String[] p = s.split(",");
        long[] out = new long[p.length];
        try {
            for (int i = 0; i < p.length; i++) out[i] = Long.parseLong(p[i]);
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }

    @Override public void onDestroy() {
        if (running) {
            pauseWanted = true;
            cancellation.stop();
            synchronized (networkLock) { networkLock.notifyAll(); }
        }
        super.onDestroy();
    }

    private Notification progress(String text, int pct) {
        Notification.Builder b = Notify.builder(this, Notify.DOWNLOAD)
                .setContentTitle(getString(R.string.dl_title) + (pct >= 0 ? " " + pct + "%" : ""))
                .setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
                .setContentIntent(Notify.activity(this, 2, DownloadActivity.class))
                .addAction(Notify.action(this, R.string.dl_pause, Notify.service(this, 3, DownloadService.class, PAUSE)));
        if (pct >= 0) b.setProgress(100, pct, false);
        return b.build();
    }
}
