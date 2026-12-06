package app.wifianalyzer.service;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import app.wifianalyzer.R;

/** Notification channels and builders shared by all services (one place instead of one copy per service). */
public final class Notify {
    private Notify() { }

    public static final String MONITOR = "monitor", ALERT = "alert", RECORD = "record", OBSERVE = "observe",
            DOWNLOAD = "download", DONE = "done";

    // Notification ids
    public static final int ID_MONITOR = 1, ID_ALERT = 2, ID_DOWNLOAD = 3, ID_DOWNLOAD_DONE = 4,
            ID_OBSERVE = 5, ID_OBSERVE_DONE = 6, ID_RECORD = 7;

    public static NotificationManager manager(Context c) {
        return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    public static void channels(Context c) {
        NotificationManager m = manager(c);
        m.createNotificationChannel(new NotificationChannel(MONITOR, c.getString(R.string.ch_monitor), NotificationManager.IMPORTANCE_LOW));
        m.createNotificationChannel(new NotificationChannel(ALERT, c.getString(R.string.ch_alert), NotificationManager.IMPORTANCE_HIGH));
        m.createNotificationChannel(new NotificationChannel(RECORD, c.getString(R.string.ch_record), NotificationManager.IMPORTANCE_LOW));
        m.createNotificationChannel(new NotificationChannel(OBSERVE, c.getString(R.string.ch_observe), NotificationManager.IMPORTANCE_LOW));
        m.createNotificationChannel(new NotificationChannel(DOWNLOAD, c.getString(R.string.ch_download), NotificationManager.IMPORTANCE_LOW));
        m.createNotificationChannel(new NotificationChannel(DONE, c.getString(R.string.ch_done), NotificationManager.IMPORTANCE_DEFAULT));
    }

    public static boolean allowed(Context c) {
        return Build.VERSION.SDK_INT < 33
                || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    public static Notification.Builder builder(Context c, String channel) {
        Notification.Builder b = new Notification.Builder(c, channel);
        b.setSmallIcon(R.drawable.ic_notify).setColor(c.getColor(R.color.accent)).setShowWhen(true);
        return b;
    }

    public static PendingIntent activity(Context c, int code, Class<?> activity) {
        Intent i = new Intent(c, activity).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    public static PendingIntent service(Context c, int code, Class<?> service, String action) {
        return PendingIntent.getService(c, code, new Intent(c, service).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @SuppressWarnings("deprecation")
    public static Notification.Action action(Context c, int title, PendingIntent p) {
        return new Notification.Action.Builder(null, c.getString(title), p).build();
    }

    public static final int TYPE_SPECIAL = 0x40000000, TYPE_LOCATION = 8, TYPE_DATA_SYNC = 1;

    /**
     * Enters the foreground with the given service types (Android 10+). If the location type is refused
     * (e.g. started from the background), retries without it so the service still runs.
     */
    @android.annotation.SuppressLint("WrongConstant")
    public static void foreground(Service s, int id, Notification n, int types) {
        if (Build.VERSION.SDK_INT < 29) {
            s.startForeground(id, n);
            return;
        }
        if (Build.VERSION.SDK_INT < 34) types &= ~TYPE_SPECIAL;
        if (types == 0) types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST;
        try {
            s.startForeground(id, n, types);
        } catch (SecurityException e) {
            int rest = types & ~TYPE_LOCATION;
            if (rest == types || rest == 0) throw e;
            s.startForeground(id, n, rest);
        }
    }

    @SuppressWarnings("deprecation")
    public static void background(Service s) {
        s.stopForeground(Service.STOP_FOREGROUND_REMOVE);
    }

    /** Location type when precise location is granted, so the service may read access-point details. */
    public static int locationIfGranted(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                ? TYPE_LOCATION : 0;
    }

    /** Registers a receiver for system broadcasts, not exported to other apps (flag required from Android 14). */
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    public static void register(Context c, BroadcastReceiver r, IntentFilter f) {
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        else c.registerReceiver(r, f);
    }

    /** Starts a service that will call startForeground (Android 8+ requires the dedicated call). */
    public static void start(Context c, Intent i) {
        c.startForegroundService(i);
    }
}
