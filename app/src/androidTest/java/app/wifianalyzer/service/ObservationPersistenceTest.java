package app.wifianalyzer.service;

import static org.junit.Assert.*;

import android.Manifest;
import android.app.Notification;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.GrantPermissionRule;
import app.wifianalyzer.R;
import app.wifianalyzer.data.Db;
import app.wifianalyzer.data.Lang;
import app.wifianalyzer.data.PendingObservation;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.ui.MainActivity;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Real SQLite failure paths plus the real service's retry/notification/cleanup boundary. */
@RunWith(AndroidJUnit4.class)
public class ObservationPersistenceTest {
    @Rule public final GrantPermissionRule notifications = GrantPermissionRule.grant(Build.VERSION.SDK_INT >= 33
            ? new String[]{Manifest.permission.POST_NOTIFICATIONS} : new String[0]);
    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final List<PendingObservation.Result> results = new ArrayList<>();

    private static void await(BooleanSupplier condition) {
        long until = SystemClock.elapsedRealtime() + 8000;
        while (!condition.getAsBoolean() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(20);
        assertTrue("operation did not finish", condition.getAsBoolean());
    }

    private static void forgetMemory() {
        try {
            Field memory = PendingObservation.class.getDeclaredField("memory");
            Field loaded = PendingObservation.class.getDeclaredField("loaded");
            memory.setAccessible(true); loaded.setAccessible(true);
            memory.set(null, null); loaded.setBoolean(null, false);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    @Before public void setup() {
        assertFalse(ObserveService.running);
        assertFalse(Store.hasObservation());
        c.getSharedPreferences("observe-pending", Context.MODE_PRIVATE).edit().clear().commit();
        forgetMemory();
        ObserveService.live = "";
        ObserveService.lastSession = -1;
        Notify.manager(c).cancel(Notify.ID_OBSERVE_DONE);
    }

    @After public void cleanup() {
        c.stopService(new Intent(c, ObserveService.class));
        await(() -> !ObserveService.running && !Store.hasObservation());
        synchronized (Store.class) {
            SQLiteDatabase db = Db.get(c).getWritableDatabase();
            db.execSQL("DROP VIEW IF EXISTS temp.sessions");
            db.execSQL("DROP TRIGGER IF EXISTS observe_test_fail");
            for (PendingObservation.Result r : results)
                db.delete("sessions", "kind=? AND summary=?", new String[]{Store.OBSERVE, r.summary});
        }
        c.getSharedPreferences("observe-pending", Context.MODE_PRIVATE).edit().clear().commit();
        forgetMemory();
        Notify.manager(c).cancel(Notify.ID_OBSERVE_DONE);
    }

    private PendingObservation.Result result(Context context) {
        PendingObservation.Result r = PendingObservation.retain(context, System.currentTimeMillis() - 12000,
                System.currentTimeMillis(), ObserveService.summary(Collections.emptyList(), 12));
        results.add(r);
        return r;
    }

    private void rejectInserts(boolean on) {
        synchronized (Store.class) {
            SQLiteDatabase db = Db.get(c).getWritableDatabase();
            db.execSQL("DROP TRIGGER IF EXISTS observe_test_fail");
            if (on) db.execSQL("CREATE TRIGGER observe_test_fail BEFORE INSERT ON sessions WHEN NEW.kind='observe'"
                    + " BEGIN SELECT RAISE(FAIL,'test storage failure'); END");
        }
    }

    private long count(PendingObservation.Result r) {
        synchronized (Store.class) {
            try (Cursor k = Db.get(c).getReadableDatabase().rawQuery("SELECT COUNT(*) FROM sessions WHERE kind=? AND summary=?",
                    new String[]{Store.OBSERVE, r.summary})) { k.moveToFirst(); return k.getLong(0); }
        }
    }

    @Test public void rejectedInsertSurvivesJournalReloadAndReplaysExactlyOnce() {
        PendingObservation.Result r = result(c);
        assertTrue(r.durable);
        rejectInserts(true);
        assertEquals(-1, PendingObservation.save(c));
        assertEquals(0, count(r));
        assertSame(r, PendingObservation.get(c));
        forgetMemory(); // Read the committed journal again; not a claim of killing an Android process.
        assertEquals(r.summary, PendingObservation.get(c).summary);
        assertTrue(PendingObservation.get(c).durable);
        rejectInserts(false);
        long id = PendingObservation.save(c);
        assertTrue(id > 0);
        assertNull(PendingObservation.get(c));
        // Simulate a process interruption after SQLite committed but before journal removal.
        c.getSharedPreferences("observe-pending", Context.MODE_PRIVATE).edit()
                .putLong("started", r.started).putLong("ended", r.ended).putString("summary", r.summary).commit();
        forgetMemory();
        assertEquals(id, PendingObservation.save(c));
        assertEquals(1, count(r));
        assertNull(PendingObservation.get(c));
    }

    @Test public void throwingSqliteReadAlsoRetainsTheResultAndAllowsRecovery() {
        PendingObservation.Result r = result(c);
        SQLiteDatabase db = Db.get(c).getWritableDatabase();
        // A TEMP view shadows only this connection's lookup; the real sessions table is untouched.
        db.execSQL("CREATE TEMP VIEW sessions AS SELECT missing_observe_test_function() AS id,"
                + " 'observe' AS kind, 1 AS started, 2 AS ended, '' AS summary");
        try {
            assertEquals(-1, PendingObservation.save(c));
            assertSame(r, PendingObservation.get(c));
        } finally { db.execSQL("DROP VIEW temp.sessions"); }
        assertTrue(PendingObservation.save(c) > 0);
        assertEquals(1, count(r));
        assertNull(PendingObservation.get(c));
    }

    private Context failingJournal(boolean throwsException) {
        return new ContextWrapper(c) {
            @Override public Context getApplicationContext() { return this; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                if (!"observe-pending".equals(name)) return super.getSharedPreferences(name, mode);
                if (throwsException) throw new IllegalStateException("test journal unavailable");
                SharedPreferences real = super.getSharedPreferences(name, mode);
                return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                        new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                            if (!"edit".equals(method.getName())) return method.invoke(real, args);
                            SharedPreferences.Editor editor = real.edit();
                            return Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                                    new Class<?>[]{SharedPreferences.Editor.class}, (ep, em, ea) -> {
                                        if ("commit".equals(em.getName())) return false;
                                        Object value = em.invoke(editor, ea);
                                        return value instanceof SharedPreferences.Editor ? ep : value;
                                    });
                        });
            }
        };
    }

    @Test public void journalFalseAndExceptionBothKeepTheInMemoryResult() {
        for (boolean throwsException : new boolean[]{false, true}) {
            assertNull(PendingObservation.get(c)); // Initialize from the real empty journal first.
            Context failing = failingJournal(throwsException);
            PendingObservation.Result r = result(failing);
            assertFalse(r.durable);
            rejectInserts(true);
            assertEquals(-1, PendingObservation.save(failing));
            assertSame(r, PendingObservation.get(c));
            assertFalse(r.durable);
            rejectInserts(false);
            assertTrue(PendingObservation.save(c) > 0);
            assertNull(PendingObservation.get(c));
            assertEquals(1, count(r));
        }
    }

    @Test public void journalCleanupFalseAndExceptionKeepTheGuardUntilAnIdempotentRetry() {
        for (boolean throwsException : new boolean[]{false, true}) {
            PendingObservation.Result r = result(c);
            assertTrue(r.durable); // Existing journal means this fault occurs at cleanup, not retention.
            assertEquals(-1, PendingObservation.save(failingJournal(throwsException)));
            assertEquals(1, count(r)); // The database has committed, but the full save is unfinished.
            assertSame(r, PendingObservation.get(c));
            assertTrue(ObserveService.hasPending(c));
            assertFalse(r.durable); // Do not promise disk recovery after an unconfirmed clear.
            long stored;
            try (Cursor k = Db.get(c).getReadableDatabase().rawQuery("SELECT id FROM sessions WHERE summary=?",
                    new String[]{r.summary})) { assertTrue(k.moveToFirst()); stored = k.getLong(0); }
            assertEquals(Store.DeleteResult.ACTIVE, Store.deleteSession(c, stored));
            long id = PendingObservation.save(c);
            assertEquals(stored, id);
            assertEquals(1, count(r));
            assertNull(PendingObservation.get(c));
            assertEquals(Store.DeleteResult.DELETED, Store.deleteSession(c, id));
        }
    }

    private Notification resultNotification() {
        for (StatusBarNotification n : Notify.manager(c).getActiveNotifications())
            if (n.getId() == Notify.ID_OBSERVE_DONE) return n.getNotification();
        return null;
    }

    private static String notificationField(Notification n, String key) {
        CharSequence value = n == null ? null : n.extras.getCharSequence(key);
        return value == null ? "" : value.toString();
    }

    private boolean hasResultNotification(int title, int text) {
        Notification n = resultNotification();
        Context localized = Lang.wrap(c);
        return localized.getString(title).equals(notificationField(n, Notification.EXTRA_TITLE))
                && localized.getString(text).equals(notificationField(n, Notification.EXTRA_TEXT));
    }

    private void assertResultNotification(int title, int text) {
        Notification n = resultNotification();
        assertNotNull("the result notification must be present", n);
        assertEquals(Lang.wrap(c).getString(title), notificationField(n, Notification.EXTRA_TITLE));
        assertEquals(Lang.wrap(c).getString(text), notificationField(n, Notification.EXTRA_TEXT));
    }

    @Test public void serviceReportsFailedSaveThenRetriesWithoutDuplicatingOrLeakingItsGuard() {
        PendingObservation.Result r = result(c);
        rejectInserts(true);
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            activity.onActivity(a -> ObserveService.retrySave(a));
            await(() -> !ObserveService.running
                    && hasResultNotification(R.string.observe_card, R.string.observe_save_failed));
            assertEquals(-1, ObserveService.lastSession);
            assertTrue(ObserveService.hasPending(c));
            assertFalse(Store.hasObservation());
            assertFalse(ObserveService.saving);
            assertResultNotification(R.string.observe_card, R.string.observe_save_failed);
            assertEquals(Lang.wrap(c).getString(R.string.observe_save_failed), ObserveService.live);
            assertEquals(0, count(r));
            rejectInserts(false);
            activity.onActivity(a -> { ObserveService.retrySave(a); ObserveService.retrySave(a); });
            // notify() queues work in system_server; the service's own completion flag is not a
            // barrier for getActiveNotifications(). Await the exact system-visible result too.
            await(() -> !ObserveService.running && ObserveService.lastSession > 0 && !ObserveService.hasPending(c)
                    && hasResultNotification(R.string.observe_done, R.string.observe_done_text));
            assertFalse(Store.hasObservation());
            assertFalse(ObserveService.saving);
            assertResultNotification(R.string.observe_done, R.string.observe_done_text);
            assertEquals(1, count(r));
        }
    }
}
