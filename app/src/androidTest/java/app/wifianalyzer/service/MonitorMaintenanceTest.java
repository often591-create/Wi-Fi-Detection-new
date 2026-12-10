package app.wifianalyzer.service;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Judge;
import app.wifianalyzer.data.Db;
import app.wifianalyzer.data.Prefs;
import app.wifianalyzer.data.Store;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.UUID;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Actual monitor branch and SQLite writes, with just the network probe controlled as offline. */
@RunWith(AndroidJUnit4.class)
public class MonitorMaintenanceTest {
    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final String fixture = "maintenance-" + UUID.randomUUID();
    private int keep;
    private long pruned, session;
    private OfflineMonitor monitor;

    private static final class OfflineMonitor extends MonitorService {
        OfflineMonitor(Context c) { attachBaseContext(c); }
        @Override protected Judge.Net probeNetwork() { Judge.Net n = new Judge.Net(); n.wifi = false; return n; }
    }

    @Before public void setup() {
        assertFalse(MonitorService.running);
        assertFalse(DownloadService.running);
        SharedPreferences p = Prefs.get(c);
        keep = Prefs.keepDays(c); pruned = p.getLong("prunedAt", 0);
        p.edit().putInt("keepDays", 1).putLong("prunedAt", 0).commit();
        Store.MonitorRow row = new Store.MonitorRow();
        row.t = System.currentTimeMillis() - 3 * 86_400_000L;
        row.bssid = fixture;
        assertTrue(Store.addMonitor(c, row));
        assertTrue(Store.addAlertAt(c, row.t, fixture, "old alert") > 0);
        session = Store.addSession(c, Store.WIFI, row.t, row.t + 1, fixture, null);
        monitor = new OfflineMonitor(c);
    }

    @After public void cleanup() {
        synchronized (Store.class) {
            SQLiteDatabase db = Db.get(c).getWritableDatabase();
            db.execSQL("DROP TRIGGER IF EXISTS monitor_test_delete_fail");
            db.execSQL("DROP TRIGGER IF EXISTS monitor_test_insert_fail");
            db.delete("monitor", "bssid=?", new String[]{fixture});
            db.delete("alerts", "code=?", new String[]{fixture});
            Store.deleteSession(c, session);
        }
        Prefs.get(c).edit().putInt("keepDays", keep).putLong("prunedAt", pruned).commit();
        Notify.manager(c).cancel(Notify.ID_MONITOR);
    }

    private long rows(String table, String where, String... args) {
        synchronized (Store.class) {
            try (Cursor k = Db.get(c).getReadableDatabase().rawQuery("SELECT COUNT(*) FROM " + table + " WHERE " + where, args)) {
                k.moveToFirst(); return k.getLong(0);
            }
        }
    }

    @Test public void offlineChecksPruneMonitorAndAlertsButKeepRecordedSessions() {
        long before = System.currentTimeMillis();
        monitor.runCheck();
        assertEquals(0, rows("monitor", "bssid=?", fixture));
        assertEquals(0, rows("alerts", "code=?", fixture));
        assertNotNull(Store.session(c, session));
        assertTrue(rows("monitor", "t>=? AND rssi=-127", String.valueOf(before)) > 0);
        assertTrue(Prefs.get(c).getLong("prunedAt", 0) >= before);
        assertNotEquals(monitor.getString(R.string.monitor_save_failed), MonitorService.status);
    }

    @Test public void failedPruneDoesNotAdvanceItsClockAndTheNextCheckRetries() {
        SQLiteDatabase db = Db.get(c).getWritableDatabase();
        db.execSQL("CREATE TRIGGER monitor_test_delete_fail BEFORE DELETE ON monitor WHEN OLD.bssid='" + fixture
                + "' BEGIN SELECT RAISE(FAIL,'test pruning failure'); END");
        monitor.runCheck();
        assertEquals(monitor.getString(R.string.monitor_save_failed), MonitorService.status);
        assertEquals(0, Prefs.get(c).getLong("prunedAt", 0));
        assertEquals(1, rows("monitor", "bssid=?", fixture));
        assertEquals(1, rows("alerts", "code=?", fixture));
        db.execSQL("DROP TRIGGER monitor_test_delete_fail");
        monitor.runCheck();
        assertEquals(0, rows("monitor", "bssid=?", fixture));
        assertEquals(0, rows("alerts", "code=?", fixture));
        assertNotNull(Store.session(c, session));
        assertTrue(Prefs.get(c).getLong("prunedAt", 0) > 0);
    }

    @Test public void rejectedMonitorInsertIsReportedAndASecondCheckCanRecover() {
        Prefs.get(c).edit().putLong("prunedAt", System.currentTimeMillis()).commit();
        SQLiteDatabase db = Db.get(c).getWritableDatabase();
        db.execSQL("CREATE TRIGGER monitor_test_insert_fail BEFORE INSERT ON monitor"
                + " BEGIN SELECT RAISE(FAIL,'test storage failure'); END");
        long before = rows("monitor", "1=1");
        monitor.runCheck();
        assertEquals(monitor.getString(R.string.monitor_save_failed), MonitorService.status);
        assertEquals(before, rows("monitor", "1=1"));
        db.execSQL("DROP TRIGGER monitor_test_insert_fail");
        monitor.runCheck();
        assertEquals(before + 1, rows("monitor", "1=1"));
        assertNotEquals(monitor.getString(R.string.monitor_save_failed), MonitorService.status);
    }

    @Test public void stoppedWorkerWaitingOnSqliteCannotOverwriteANewerStatus() throws Exception {
        Prefs.get(c).edit().putLong("prunedAt", System.currentTimeMillis()).commit();
        CountDownLatch probed = new CountDownLatch(1);
        MonitorService old = new MonitorService() {
            { attachBaseContext(c); }
            @Override protected Judge.Net probeNetwork() { probed.countDown(); return new Judge.Net(); }
        };
        Thread worker = new Thread(old::runCheck, "stale-monitor-test");
        synchronized (Store.class) {
            worker.start();
            assertTrue(probed.await(3, TimeUnit.SECONDS));
            long until = SystemClock.elapsedRealtime() + 3000;
            boolean atWrite = false;
            while (!atWrite && SystemClock.elapsedRealtime() < until) {
                if (worker.getState() == Thread.State.BLOCKED)
                    for (StackTraceElement e : worker.getStackTrace())
                        if (Store.class.getName().equals(e.getClassName()) && "addMonitor".equals(e.getMethodName()))
                            atWrite = true;
                if (!atWrite) SystemClock.sleep(10);
            }
            assertTrue("worker must be waiting at the real SQLite write boundary", atWrite);
            // Apply the same guarded stop-state transition as onDestroy, without pretending this
            // manually attached service has Android's foreground-service internals installed.
            synchronized (old) {
                Field stopped = MonitorService.class.getDeclaredField("stopped");
                stopped.setAccessible(true);
                stopped.setBoolean(old, true);
                MonitorService.status = "newer-service-status";
            }
        }
        worker.join(5000);
        assertFalse(worker.isAlive());
        assertEquals("newer-service-status", MonitorService.status);
    }
}
