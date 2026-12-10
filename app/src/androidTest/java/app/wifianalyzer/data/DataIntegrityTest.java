package app.wifianalyzer.data;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.SystemClock;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.wifianalyzer.service.RecordService;
import app.wifianalyzer.ui.MainActivity;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Real SQLite/service regressions. Each fixture has its own ids, files and preferences. */
@RunWith(AndroidJUnit4.class)
public class DataIntegrityTest {
    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();

    private static Store.WifiRow point(String name, long time, int rssi) {
        Store.WifiRow row = new Store.WifiRow();
        row.mark = name;
        row.t = time;
        row.rssi = rssi;
        row.x = 0.25;
        row.y = 0.5;
        return row;
    }

    private static void await(BooleanSupplier condition) {
        long until = SystemClock.elapsedRealtime() + 6000;
        while (!condition.getAsBoolean() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(20);
        assertTrue("operation did not finish", condition.getAsBoolean());
    }

    @Test public void activeSessionIsProtectedUntilQueuedWritesFinish() {
        long id = Store.newRecording(c, Store.WIFI, "delete guard test", null, null, 0, null, 0, 0);
        try {
            assertTrue(id > 0);
            assertEquals(Store.DeleteResult.ACTIVE, Store.deleteSession(c, id));
            assertNotNull(Store.session(c, id));
            assertTrue(Store.addWifi(c, id, point("kept", 10, -50)) > 0);
            Store.endRecording(c, id);
            assertEquals(Store.DeleteResult.DELETED, Store.deleteSession(c, id));
            assertTrue(Store.wifiRows(c, id).isEmpty());
        } finally {
            Store.endRecording(c, id);
            Store.deleteSession(c, id);
        }
    }

    @Test public void markIdentitySurvivesEqualTimestampsAndIsNeverReused() {
        long id = Store.addSession(c, Store.WIFI, 1, 2, "mark identity test", null);
        try {
            Store.WifiRow a = point("first", 1234, -80), b = point("second", 1234, -45);
            assertTrue(Store.addWifi(c, id, a) > 0);
            assertTrue(Store.addWifi(c, id, b) > a.id);
            assertEquals(1, Store.deleteMarkById(c, id, a.id));
            assertEquals(0, Store.deleteMarkById(c, id, a.id));
            List<Store.WifiRow> rows = Store.wifiRows(c, id);
            assertEquals(1, rows.size());
            assertEquals(b.id, rows.get(0).id);
            assertEquals(-45, rows.get(0).rssi);
            assertEquals(1, Store.deleteMarkById(c, id, b.id));
            Store.WifiRow next = point("third", 1234, -55);
            assertTrue(Store.addWifi(c, id, next) > b.id);
            assertEquals(0, Store.deleteMarkById(c, id, b.id));
            assertTrue(Store.addWifi(c, Long.MAX_VALUE, point("orphan", 1, -60)) < 0);
            assertTrue(Store.addCell(c, Long.MAX_VALUE, new Store.CellRow()) < 0);
        } finally {
            Store.deleteSession(c, id);
        }
    }

    @Test public void mobileHistoryFiltersBeforeApplyingLimit() {
        List<Long> ids = new ArrayList<>();
        synchronized (Store.class) {
            SQLiteDatabase db = Db.get(c).getWritableDatabase();
            db.beginTransaction();
            long cell;
            try {
                cell = Store.addSession(c, Store.CELL1, 1, 2, "old cell filter test", null);
                ids.add(cell);
                long now = System.currentTimeMillis();
                for (int i = 0; i < 501; i++) ids.add(Store.addSession(c, Store.WIFI, now + i, now + i + 1, "filter fixture", null));
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            try {
                boolean found = false;
                for (Store.Session s : Store.sessions(c, "cell", 500)) if (s.id == cell) found = true;
                assertTrue(found);
            } finally {
                db.beginTransaction();
                try {
                    for (long id : ids) Store.deleteSession(c, id);
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            }
        }
    }

    @Test public void simultaneousRestoresAndHistoryReadsDoNotCloseLiveHandles() throws Exception {
        long id = Store.addSession(c, Store.WIFI, 10, 20, "concurrent restore fixture", null);
        assertTrue(Store.addWifi(c, id, point("original", 10, -60)) > 0);
        File zip = File.createTempFile("concurrent-backup", ".zip", c.getCacheDir());
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Backup.export(c, Uri.fromFile(zip));
            Future<?> reader = pool.submit(() -> {
                start.await();
                for (int i = 0; i < 50; i++) {
                    assertNotNull(Store.session(c, id));
                    assertFalse(Store.wifiRows(c, id).isEmpty());
                    Store.sessions(c, null, 500);
                }
                return null;
            });
            Future<?> writer = pool.submit(() -> {
                start.await();
                for (int i = 0; i < 30; i++) assertTrue(Store.addWifi(c, id, point("queued", 100 + i, -55)) > 0);
                return null;
            });
            List<Future<?>> restores = new ArrayList<>();
            for (int j = 0; j < 2; j++) restores.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < 3; i++) assertTrue(Backup.restore(c, Uri.fromFile(zip)));
                return null;
            }));
            start.countDown();
            reader.get(30, TimeUnit.SECONDS);
            writer.get(30, TimeUnit.SECONDS);
            for (Future<?> restore : restores) restore.get(30, TimeUnit.SECONDS);
            assertNotNull(Store.session(c, id));
            assertFalse(Store.wifiRows(c, id).isEmpty());
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
            Store.deleteSession(c, id);
            zip.delete();
        }
    }

    @Test public void incompleteBackupSchemaCannotReplaceCurrentData() throws Exception {
        long kept = Store.addSession(c, Store.WIFI, 1, 2, "backup keep test", null);
        File dir = Files.createTempDirectory(c.getCacheDir().toPath(), "schema-test").toFile();
        try {
            File file = new File(dir, "other.db");
            try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                for (String table : new String[]{"sessions", "wifi_samples", "cell_samples", "monitor", "alerts", "devices"})
                    db.execSQL("CREATE TABLE " + table + " (id INTEGER PRIMARY KEY)");
                db.setVersion(2);
            }
            assertFalse(Backup.valid(file));
            File zip = new File(dir, "bad.zip");
            try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
                out.putNextEntry(new ZipEntry(Db.NAME));
                out.write(Files.readAllBytes(file.toPath()));
                out.closeEntry();
            }
            assertFalse(Backup.restore(c, Uri.fromFile(zip)));
            assertNotNull(Store.session(c, kept));
        } finally {
            Store.deleteSession(c, kept);
            remove(dir);
        }
    }

    @Test public void versionOneAndTwoBackupsUpgradeWithoutLosingRows() throws Exception {
        File dir = Files.createTempDirectory(c.getCacheDir().toPath(), "upgrade-test").toFile();
        try {
            for (int version : new int[]{1, 2}) {
                File file = new File(dir, "v" + version + ".db");
                oldDatabase(file, version);
                assertTrue("old version must remain supported", Backup.valid(file));
                Db.upgradeBackup(file);
                assertTrue(Backup.valid(file));
                try (SQLiteDatabase db = SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.OPEN_READWRITE)) {
                    assertEquals(Db.VERSION, db.getVersion());
                    try (Cursor row = db.rawQuery("SELECT id, session, t, rssi, mark, x, y FROM wifi_samples", null)) {
                        assertTrue(row.moveToFirst());
                        assertEquals(7, row.getLong(0));
                        assertEquals(42, row.getLong(1));
                        assertEquals(1000, row.getLong(2));
                        assertEquals(-60, row.getInt(3));
                        assertEquals("old mark", row.getString(4));
                        assertEquals(0.2, row.getDouble(5), 0.00001);
                        assertEquals(0.3, row.getDouble(6), 0.00001);
                        assertFalse(row.moveToNext());
                    }
                    db.execSQL("DELETE FROM wifi_samples WHERE id=7");
                    db.execSQL("INSERT INTO wifi_samples(session,t) VALUES(42,2000)");
                    try (Cursor row = db.rawQuery("SELECT id FROM wifi_samples", null)) {
                        assertTrue(row.moveToFirst());
                        assertTrue(row.getLong(0) > 7);
                    }
                }
            }
        } finally {
            remove(dir);
        }
    }

    @Test public void completeColumnsWithoutRequiredConstraintsCannotReplaceCurrentData() throws Exception {
        long kept = Store.addSession(c, Store.WIFI, 1, 2, "constraint protection test", null);
        File dir = Files.createTempDirectory(c.getCacheDir().toPath(), "constraint-test").toFile();
        try {
            File valid = new File(dir, "valid.db");
            oldDatabase(valid, 3, "");
            assertTrue(Backup.valid(valid));
            for (String missing : new String[]{"wifi_fk", "cell_fk", "wifi_cascade", "devices_pk", "sessions_auto", "wifi_auto"}) {
                File file = new File(dir, missing + ".db");
                oldDatabase(file, 3, missing);
                assertFalse(missing, Backup.valid(file));
                File zip = new File(dir, missing + ".zip");
                try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
                    out.putNextEntry(new ZipEntry(Db.NAME));
                    out.write(Files.readAllBytes(file.toPath()));
                    out.closeEntry();
                }
                assertFalse(missing, Backup.restore(c, Uri.fromFile(zip)));
                assertNotNull(missing, Store.session(c, kept));
            }
        } finally {
            Store.deleteSession(c, kept);
            remove(dir);
        }
    }

    private static void oldDatabase(File file, int version) {
        oldDatabase(file, version, "");
    }

    private static void oldDatabase(File file, int version, String missing) {
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null)) {
            db.execSQL("CREATE TABLE sessions(id INTEGER PRIMARY KEY "
                    + ("sessions_auto".equals(missing) ? "/* AUTOINCREMENT */" : "AUTOINCREMENT")
                    + ",kind TEXT NOT NULL,started INTEGER NOT NULL,"
                    + "ended INTEGER,title TEXT,site TEXT,note TEXT,summary TEXT,plan TEXT"
                    + (version >= 2 ? ",plan_width REAL,device TEXT,calib INTEGER,prev INTEGER" : "") + ")");
            db.execSQL("CREATE TABLE wifi_samples("
                    + (version >= 3 ? "id INTEGER PRIMARY KEY "
                    + ("wifi_auto".equals(missing) ? "/* AUTOINCREMENT */" : "AUTOINCREMENT") + "," : "")
                    + "session INTEGER NOT NULL"
                    + ("wifi_fk".equals(missing) ? "" : " REFERENCES sessions(id)"
                    + ("wifi_cascade".equals(missing) ? "" : " ON DELETE CASCADE")) + ","
                    + "t INTEGER NOT NULL,rssi INTEGER,link INTEGER,freq INTEGER,bssid TEXT,ssid TEXT,mark TEXT,x REAL,y REAL)");
            db.execSQL("CREATE INDEX wifi_session ON wifi_samples(session,t)");
            db.execSQL("CREATE TABLE cell_samples(session INTEGER NOT NULL"
                    + ("cell_fk".equals(missing) ? "" : " REFERENCES sessions(id) ON DELETE CASCADE") + ","
                    + "t INTEGER NOT NULL,type TEXT,rsrp INTEGER,rsrq INTEGER,sinr REAL,pci INTEGER,channel INTEGER,band TEXT,"
                    + "cell TEXT,area INTEGER,plmn TEXT,lat REAL,lon REAL,mark TEXT)");
            db.execSQL("CREATE TABLE monitor(t INTEGER NOT NULL,rssi INTEGER,link INTEGER,gw REAL,ext REAL,loss REAL,bad INTEGER,bssid TEXT)");
            db.execSQL("CREATE TABLE alerts(t INTEGER NOT NULL,code TEXT NOT NULL,score INTEGER,args TEXT,text TEXT)");
            db.execSQL("CREATE TABLE devices(ip TEXT NOT NULL,network TEXT NOT NULL,name TEXT,label TEXT,first INTEGER,last INTEGER"
                    + ("devices_pk".equals(missing) ? "" : ",PRIMARY KEY(ip,network)") + ")");
            db.execSQL("INSERT INTO sessions(id,kind,started,ended) VALUES(42,'wifi',1,2)");
            db.execSQL("INSERT INTO wifi_samples(rowid,session,t,rssi,mark,x,y) VALUES(7,42,1000,-60,'old mark',0.2,0.3)");
            db.setVersion(version);
        }
    }

    @Test public void failedLegacyFileRetriesDespiteOldCompletionFlagAndDoesNotDuplicate() throws Exception {
        File files = Files.createTempDirectory(c.getCacheDir().toPath(), "legacy-retry").toFile();
        String prefix = "data-test-" + System.nanoTime();
        Context isolated = new ContextWrapper(c) {
            @Override public File getFilesDir() { return files; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return c.getSharedPreferences(prefix + name, mode);
            }
        };
        SharedPreferences migration = isolated.getSharedPreferences("migration", Context.MODE_PRIVATE);
        migration.edit().putBoolean("v2", true).commit();
        File logs = new File(files, "logs");
        assertTrue(logs.mkdirs());
        File csv = new File(logs, "2097-01-01_01-02-03.csv");
        String mark = "retry-" + System.nanoTime();
        Files.write(csv.toPath(), ("seconds,rssi,mark\n0,-50,\n1,-60," + mark + "\n").getBytes(StandardCharsets.UTF_8));
        SQLiteDatabase db = Db.get(c).getWritableDatabase();
        long id = -1;
        db.execSQL("CREATE TRIGGER data_retry_fail BEFORE INSERT ON wifi_samples WHEN NEW.mark='" + mark
                + "' BEGIN SELECT RAISE(FAIL,'test write failure'); END");
        try {
            LegacyImport.run(isolated);
            assertTrue(csv.exists());
            assertFalse(migration.getBoolean("v2", true));
            try (Cursor row = db.rawQuery("SELECT COUNT(*) FROM sessions WHERE started=?",
                    new String[]{String.valueOf(new java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.US)
                            .parse("2097-01-01_01-02-03").getTime())})) {
                assertTrue(row.moveToFirst());
                assertEquals(0, row.getInt(0));
            }
            db.execSQL("DROP TRIGGER data_retry_fail");
            LegacyImport.run(isolated);
            assertFalse(csv.exists());
            assertTrue(migration.getBoolean("v2", false));
            try (Cursor row = db.rawQuery("SELECT session FROM wifi_samples WHERE mark=?", new String[]{mark})) {
                assertTrue(row.moveToFirst());
                id = row.getLong(0);
                assertFalse(row.moveToNext());
            }
            assertEquals(2, Store.wifiRows(c, id).size());
            Files.write(csv.toPath(), ("seconds,rssi,mark\n0,-50,\n1,-60," + mark + "\n").getBytes(StandardCharsets.UTF_8));
            LegacyImport.run(isolated);
            assertFalse(csv.exists());
            assertEquals(2, Store.wifiRows(c, id).size());
        } finally {
            db.execSQL("DROP TRIGGER IF EXISTS data_retry_fail");
            if (id >= 0) Store.deleteSession(c, id);
            c.deleteSharedPreferences(prefix + "migration");
            c.deleteSharedPreferences(prefix + "observe");
            remove(files);
        }
    }

    @Test public void recordingStopsAndReportsRejectedWrites() {
        SQLiteDatabase db = Db.get(c).getWritableDatabase();
        String title = "save-failure-" + System.nanoTime();
        db.execSQL("CREATE TRIGGER data_record_fail BEFORE INSERT ON wifi_samples WHEN (SELECT title FROM sessions WHERE id=NEW.session)='"
                + title + "' BEGIN SELECT RAISE(FAIL,'test full storage'); END");
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            RecordService.saveFailed = false;
            activity.onActivity(a -> RecordService.start(a, Store.WIFI, title, null, null, -1));
            await(() -> RecordService.saveFailed && !RecordService.running && !Store.hasRecording());
            long id = sessionNamed(title);
            assertTrue(id > 0);
            assertTrue(Store.wifiRows(c, id).isEmpty());
            assertEquals(0, RecordService.count);
        } finally {
            c.stopService(new Intent(c, RecordService.class));
            await(() -> !RecordService.running && !Store.hasRecording());
            db.execSQL("DROP TRIGGER IF EXISTS data_record_fail");
            long id = sessionNamed(title);
            if (id >= 0) Store.deleteSession(c, id);
        }
    }

    @Test public void capturedMarkKeepsItsReadingAndCanBeDeletedAfterStop() throws Exception {
        String title = "snapshot-" + System.nanoTime();
        final RecordService.MarkSnapshot[] point = new RecordService.MarkSnapshot[1];
        final Store.WifiRow[] saved = new Store.WifiRow[1];
        final boolean[] ok = new boolean[1];
        long id = -1;
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            activity.onActivity(a -> RecordService.start(a, Store.WIFI, title, null, null, -1));
            await(() -> RecordService.running);
            id = RecordService.session;
            final long expected = id;
            activity.onActivity(a -> {
                synchronized (RecordService.class) {
                    RecordService.recent.clear();
                    for (int i = 0; i < 5; i++) RecordService.recent.add(-80);
                }
                point[0] = RecordService.captureMark(a, expected);
                synchronized (RecordService.class) {
                    RecordService.recent.clear();
                    for (int i = 0; i < 5; i++) RecordService.recent.add(-45);
                }
            });
            assertNotNull(point[0]);
            CountDownLatch done = new CountDownLatch(1);
            activity.onActivity(a -> RecordService.saveMark(a, point[0], "snapshot", 0.2, 0.3, (row, success) -> {
                saved[0] = row;
                ok[0] = success;
                done.countDown();
            }));
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertTrue(ok[0]);
            assertSame(point[0].wifi, saved[0]);
            assertEquals(-80, saved[0].rssi);
            assertTrue(saved[0].id > 0);
            boolean found = false;
            for (Store.WifiRow row : Store.wifiRows(c, id)) if (row.id == saved[0].id) {
                found = true;
                assertEquals(saved[0].t, row.t);
                assertEquals(-80, row.rssi);
            }
            assertTrue(found);
            c.stopService(new Intent(c, RecordService.class));
            await(() -> !RecordService.running && !Store.hasRecording());
            assertEquals(1, Store.deleteMarkById(c, id, saved[0].id));
            for (Store.WifiRow row : Store.wifiRows(c, id)) assertNotEquals(saved[0].id, row.id);
            CountDownLatch stopped = new CountDownLatch(1);
            RecordService.saveMark(c, point[0], "too late", 0.2, 0.3, (row, success) -> { ok[0] = success; stopped.countDown(); });
            assertTrue(stopped.await(5, TimeUnit.SECONDS));
            assertFalse(ok[0]);
        } finally {
            c.stopService(new Intent(c, RecordService.class));
            await(() -> !RecordService.running && !Store.hasRecording());
            if (id >= 0) Store.deleteSession(c, id);
        }
    }

    private long sessionNamed(String title) {
        try (Cursor row = Db.get(c).getReadableDatabase().rawQuery("SELECT id FROM sessions WHERE title=?", new String[]{title})) {
            return row.moveToFirst() ? row.getLong(0) : -1;
        }
    }

    private static void remove(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) remove(child);
        file.delete();
    }
}
