package app.wifianalyzer.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.wifianalyzer.R;
import app.wifianalyzer.data.Backup;
import app.wifianalyzer.data.Db;
import app.wifianalyzer.data.LegacyImport;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.service.MonitorService;
import app.wifianalyzer.service.ObserveService;
import app.wifianalyzer.service.RecordService;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.BeforeClass;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.MethodSorters;

/** Runs on emulators of several Android versions in CI: every screen, every service, data paths. Saves screenshots. */
@RunWith(AndroidJUnit4.class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class DeviceTest {
    private static Instrumentation inst;
    private static Context ctx;

    /** Added to screenshot and report names in a run with another language, e.g. "_zh-TW". */
    private static String suffix = "";

    /**
     * With {@code -e lang zh-TW} (or another tag in {@link app.wifianalyzer.data.Lang#TAGS}) the app runs in that
     * language and the screenshots get the tag in their names; without it the app follows the emulator.
     */
    @BeforeClass public static void setUp() {
        inst = InstrumentationRegistry.getInstrumentation();
        Context target = inst.getTargetContext();
        String lang = InstrumentationRegistry.getArguments().getString("lang");
        int index = lang == null ? -1 : java.util.Arrays.asList(app.wifianalyzer.data.Lang.TAGS).indexOf(lang);
        if (index >= 0) {
            app.wifianalyzer.data.Lang.set(target, index);
            suffix = "_" + lang;
        } else {
            target.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().remove("lang").commit();
        }
        ctx = app.wifianalyzer.data.Lang.wrap(target);
    }

    static void shot(String name) {
        SystemClock.sleep(600);
        Bitmap b = inst.getUiAutomation().takeScreenshot();
        if (b == null) return;
        File dir = new File(ctx.getExternalFilesDir(null), "screens");
        dir.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(dir, name + suffix + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        } catch (Exception ignored) {
        }
    }

    static View find(View v, String text) {
        if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return v;
        if (v instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                View x = find(((ViewGroup) v).getChildAt(i), text);
                if (x != null) return x;
            }
        return null;
    }

    static void click(ActivityScenario<? extends Activity> s, int textId) {
        s.onActivity(a -> {
            View v = find(a.getWindow().getDecorView(), a.getString(textId));
            assertNotNull(a.getString(textId), v);
            v.performClick();
        });
    }

    @Test public void a_everyTab() {
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            for (int tab = 0; tab < 5; tab++) {
                final int t = tab;
                s.onActivity(a -> a.show(t));
                SystemClock.sleep(2500);
                shot("tab" + t);
            }
            s.onActivity(a -> a.show(MainActivity.WIFI));
            SystemClock.sleep(1000);
            s.onActivity(a -> {
                ViewGroup scroll = (ViewGroup) a.page(MainActivity.WIFI).view();
                scroll.scrollTo(0, scroll.getChildAt(0).getHeight());
            });
            shot("tab1_bottom");
        }
    }

    /** A short sideways drag across the middle of the screen, delivered like a finger. */
    private static void swipe(Activity a, float dx) {
        View root = a.getWindow().getDecorView();
        float y = root.getHeight() / 2f, x = root.getWidth() / 2f;
        long t = SystemClock.uptimeMillis();
        for (int i = 0; i <= 6; i++) {
            int action = i == 0 ? MotionEvent.ACTION_DOWN : i == 6 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            MotionEvent e = MotionEvent.obtain(t, t + i * 40, action, x + dx * Math.min(i, 5) / 5, y, 0);
            a.dispatchTouchEvent(e);
            e.recycle();
        }
    }

    @Test public void a_swipe() {
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            s.onActivity(a -> a.show(MainActivity.HOME));
            SystemClock.sleep(1000);
            float step = 70 * ctx.getResources().getDisplayMetrics().density;
            s.onActivity(a -> {
                swipe(a, -step);
                assertEquals(MainActivity.WIFI, a.current());
            });
            SystemClock.sleep(800);
            s.onActivity(a -> {
                swipe(a, step);
                assertEquals(MainActivity.HOME, a.current());
            });
            SystemClock.sleep(800);
            s.onActivity(a -> {
                swipe(a, step);
                assertEquals(MainActivity.HOME, a.current());
            });
        }
    }

    private static String in(String tag, int id) {
        android.content.res.Configuration k = new android.content.res.Configuration(ctx.getResources().getConfiguration());
        k.setLocales(new android.os.LocaleList(java.util.Locale.forLanguageTag(tag)));
        return ctx.createConfigurationContext(k).getString(id);
    }

    /** Each language setting must land on its own regional wording. */
    @Test public void a_languages() {
        assertEquals("Carrier", in("en", R.string.cell_operator));
        assertEquals("電信業者", in("zh-TW", R.string.cell_operator));
        assertEquals("运营商", in("zh-CN", R.string.cell_operator));
    }

    @Test public void b_diagnosis() {
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            s.onActivity(a -> a.show(MainActivity.HOME));
            click(s, R.string.diagnose);
            long end = SystemClock.elapsedRealtime() + 90_000;
            final boolean[] done = {false};
            while (!done[0] && SystemClock.elapsedRealtime() < end) {
                SystemClock.sleep(1000);
                s.onActivity(a -> done[0] = find(a.getWindow().getDecorView(), a.getString(R.string.diagnose_again)) != null);
            }
            assertTrue("diagnosis finished", done[0]);
            shot("diagnosis");
            s.onActivity(a -> {
                ViewGroup scroll = (ViewGroup) a.page(MainActivity.HOME).view();
                scroll.scrollTo(0, 1400);
            });
            shot("diagnosis_details");
        }
        assertFalse(Store.sessions(ctx, Store.DIAGNOSE, 1).isEmpty());
    }

    @Test public void c_recordAndSurvey() {
        long id;
        // Services are started while the app is in front, as a user would.
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            s.onActivity(a -> a.show(MainActivity.SURVEY));
            RecordService.start(ctx, Store.WIFI, "測試場勘", "測試場勘", null, -1);
            SystemClock.sleep(6000);
            assertTrue(RecordService.running);
            id = RecordService.session;
            RecordService.mark(ctx, "客廳", 0.2, 0.3);
            SystemClock.sleep(1500);
            shot("survey_recording");
            RecordService.stop(ctx);
        }
        SystemClock.sleep(2000);
        assertFalse(RecordService.running);
        Store.Session x = Store.session(ctx, id);
        assertNotNull(x);
        assertTrue(x.ended > 0);
        List<Store.WifiRow> rows = Store.wifiRows(ctx, id);
        assertTrue("samples " + rows.size(), rows.size() >= 4);
        boolean marked = false;
        for (Store.WifiRow r : rows) if ("客廳".equals(r.mark)) marked = true;
        assertTrue(marked);
        Intent i = new Intent(ctx, SessionActivity.class).putExtra(SessionActivity.ID, id);
        try (ActivityScenario<SessionActivity> s = ActivityScenario.launch(i)) {
            SystemClock.sleep(2000);
            shot("session_wifi");
        }
    }

    @Test public void d_cellRecording() {
        long id;
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            s.onActivity(a -> a.show(MainActivity.CELL));
            RecordService.start(ctx, Store.CELL1, null, null, null, 0);
            SystemClock.sleep(6000);
            id = RecordService.session;
            shot("cell_recording");
            RecordService.stop(ctx);
        }
        SystemClock.sleep(1500);
        assertNotNull(Store.session(ctx, id));
    }

    @Test public void e_floorPlanAndPdf() throws Exception {
        Bitmap plan = Bitmap.createBitmap(800, 500, Bitmap.Config.ARGB_8888);
        new Canvas(plan).drawColor(Color.WHITE);
        File f = new File(Backup.plans(ctx), "plan-test.jpg");
        try (FileOutputStream o = new FileOutputStream(f)) { plan.compress(Bitmap.CompressFormat.JPEG, 90, o); }
        long id = Store.newSession(ctx, Store.WIFI, "平面圖測試", "平面圖測試", "plan-test.jpg");
        double[][] pts = {{0.1, 0.2, -45}, {0.8, 0.2, -78}, {0.5, 0.8, -62}, {0.2, 0.7, -55}};
        long t = System.currentTimeMillis();
        for (int k = 0; k < 60; k++) {
            Store.WifiRow r = new Store.WifiRow();
            r.t = t + k * 1000;
            r.rssi = -50 - (k % 25);
            r.bssid = k < 30 ? "aa:bb:cc:dd:ee:01" : "aa:bb:cc:dd:ee:02";
            r.freq = 5180;
            r.link = 400;
            Store.addWifi(ctx, id, r);
        }
        for (int k = 0; k < pts.length; k++) {
            Store.WifiRow r = new Store.WifiRow();
            r.t = t + 100_000 + k;
            r.rssi = (int) pts[k][2];
            r.mark = "點" + (k + 1);
            r.x = pts[k][0];
            r.y = pts[k][1];
            Store.addWifi(ctx, id, r);
        }
        Store.endSession(ctx, id, null);
        Intent i = new Intent(ctx, FloorPlanActivity.class).putExtra(FloorPlanActivity.SESSION, id);
        try (ActivityScenario<FloorPlanActivity> s = ActivityScenario.launch(i)) {
            SystemClock.sleep(2500);
            shot("floor_plan");
        }
        File pdf = new File(ctx.getExternalFilesDir(null), "screens/report" + suffix + ".pdf");
        pdf.getParentFile().mkdirs();
        assertTrue(PdfReport.write(ctx, Store.session(ctx, id), Store.wifiRows(ctx, id), null, Uri.fromFile(pdf)));
        assertTrue(pdf.length() > 2000);
    }

    @Test public void f_monitor() {
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            s.onActivity(a -> a.show(MainActivity.HOME));
            MonitorService.start(ctx);
            SystemClock.sleep(30_000);
            assertTrue(MonitorService.running);
            assertTrue(MonitorService.lastCheck > 0);
            shot("monitor");
            MonitorService.stop(ctx);
        }
        SystemClock.sleep(1500);
        assertFalse(MonitorService.running);
        assertFalse(Store.monitor(ctx, 0).isEmpty());
    }

    @Test public void g_observe() {
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            ObserveService.start(ctx);
            SystemClock.sleep(20_000);
            assertTrue(ObserveService.running);
            ObserveService.finish(ctx);
        }
        long end = SystemClock.elapsedRealtime() + 30_000;
        while (ObserveService.running && SystemClock.elapsedRealtime() < end) SystemClock.sleep(500);
        assertFalse(ObserveService.running);
        List<Store.Session> s = Store.sessions(ctx, Store.OBSERVE, 1);
        assertFalse(s.isEmpty());
        assertTrue(Texts.observeReport(ctx, s.get(0).summary).length() > 20);
        try (ActivityScenario<MainActivity> sc = ActivityScenario.launch(MainActivity.class)) {
            sc.onActivity(a -> a.show(MainActivity.TOOLS));
            SystemClock.sleep(2500);
            shot("observe_result");
        }
    }

    @Test public void h_otherScreens() {
        Class<?>[] screens = {HistoryActivity.class, SettingsActivity.class, AboutActivity.class, DownloadActivity.class};
        for (Class<?> c : screens) {
            try (ActivityScenario<?> s = ActivityScenario.launch(new Intent(ctx, c))) {
                SystemClock.sleep(2000);
                shot(c.getSimpleName());
            }
        }
    }

    @Test public void i_backupRoundTrip() throws Exception {
        long id = Store.addSession(ctx, Store.SPEED, 1000, 2000, "備份測試", "{\"text\":\"x\"}");
        File zip = new File(ctx.getCacheDir(), "backup.zip");
        Backup.export(ctx, Uri.fromFile(zip));
        assertTrue(zip.length() > 1000);
        Store.deleteSession(ctx, id);
        assertTrue(Store.session(ctx, id) == null);
        assertTrue(Backup.restore(ctx, Uri.fromFile(zip)));
        assertNotNull(Store.session(ctx, id));
        File junk = new File(ctx.getCacheDir(), "junk.zip");
        try (FileOutputStream o = new FileOutputStream(junk)) { o.write("not a backup".getBytes(StandardCharsets.UTF_8)); }
        assertFalse(Backup.restore(ctx, Uri.fromFile(junk)));
        assertNotNull(Store.session(ctx, id));
    }

    @Test public void j_legacyImport() throws Exception {
        ctx.getSharedPreferences("migration", Context.MODE_PRIVATE).edit().clear().commit();
        File logs = new File(ctx.getFilesDir(), "logs");
        logs.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(logs, "2026-12-01_10-00-00.csv"))) {
            o.write("seconds,rssi_dbm,mark\n0,-55,\n1,-56,\n2,-57,客廳\n".getBytes(StandardCharsets.UTF_8));
        }
        try (FileOutputStream o = new FileOutputStream(new File(ctx.getFilesDir(), "alerts.txt"))) {
            o.write("12-01 10:05　Wi-Fi 信号太弱（当前 -82 dBm）\n".getBytes(StandardCharsets.UTF_8));
        }
        int before = Store.sessions(ctx, Store.WIFI, 1000).size();
        LegacyImport.run(ctx);
        assertEquals(before + 1, Store.sessions(ctx, Store.WIFI, 1000).size());
        assertFalse(new File(logs, "2026-12-01_10-00-00.csv").exists());
        boolean found = false;
        for (Store.Alert a : Store.alerts(ctx, 50)) if ("LEGACY".equals(a.code)) found = true;
        assertTrue(found);
        assertNotNull(Db.get(ctx));
    }

    /** A damaged line costs that line only; a second run (after an interrupted first one) adds nothing twice. */
    @Test public void j2_legacyImportSurvivesBadLinesAndRerun() throws Exception {
        ctx.getSharedPreferences("migration", Context.MODE_PRIVATE).edit().clear().commit();
        File logs = new File(ctx.getFilesDir(), "logs");
        logs.mkdirs();
        File csv = new File(logs, "2026-11-01_09-00-00.csv");
        byte[] text = "seconds,rssi_dbm,mark\n0,-50,\n1,abc,\n2,-52,\n3\n4,-54,門口\n".getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream o = new FileOutputStream(csv)) { o.write(text); }
        java.util.Set<Long> known = new java.util.HashSet<>();
        for (Store.Session x : Store.sessions(ctx, Store.WIFI, 1000)) known.add(x.id);
        int before = known.size();
        LegacyImport.run(ctx);
        List<Store.Session> now = Store.sessions(ctx, Store.WIFI, 1000);
        assertEquals(before + 1, now.size());
        long id = -1;
        for (Store.Session x : now) if (!known.contains(x.id)) id = x.id;
        assertTrue(id >= 0);
        assertEquals(3, Store.wifiRows(ctx, id).size());   // 0, 2 and 4 were readable; "abc" and the short line were skipped
        assertTrue(new File(ctx.getFilesDir(), "legacy/logs/" + csv.getName()).exists());
        // The app was killed before the file was moved: it comes back, the flag is still unset.
        try (FileOutputStream o = new FileOutputStream(csv)) { o.write(text); }
        ctx.getSharedPreferences("migration", Context.MODE_PRIVATE).edit().putBoolean("v2", false).commit();
        LegacyImport.run(ctx);
        assertEquals(before + 1, Store.sessions(ctx, Store.WIFI, 1000).size());
        assertFalse(csv.exists());
        // A file with nothing readable in it is kept where it is, never thrown away.
        File junk = new File(logs, "2026-11-02_09-00-00.csv");
        try (FileOutputStream o = new FileOutputStream(junk)) { o.write("seconds,rssi_dbm\nx,y\nz,w\n".getBytes(StandardCharsets.UTF_8)); }
        ctx.getSharedPreferences("migration", Context.MODE_PRIVATE).edit().putBoolean("v2", false).commit();
        LegacyImport.run(ctx);
        assertTrue(junk.exists());
        assertEquals(before + 1, Store.sessions(ctx, Store.WIFI, 1000).size());
        junk.delete();
    }

    /** Restore refuses anything that is not a healthy backup, keeps the current data, and leaves no temp files behind. */
    @Test public void i2_restoreRejectsBadBackups() throws Exception {
        long id = Store.addSession(ctx, Store.SPEED, 3000, 4000, "還原保護測試", "{\"text\":\"y\"}");
        File good = new File(ctx.getCacheDir(), "good.zip");
        Backup.export(ctx, Uri.fromFile(good));

        // 1. A database file that is just noise.
        File noise = zip("noise.zip", new String[]{"wifianalyzer.db"}, new byte[][]{new byte[4096]});
        assertFalse(Backup.restore(ctx, Uri.fromFile(noise)));
        // 2. A real SQLite file that is not this app's database (no tables of ours).
        File foreign = new File(ctx.getCacheDir(), "foreign.db");
        foreign.delete();
        android.database.sqlite.SQLiteDatabase f = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(foreign, null);
        f.execSQL("CREATE TABLE sessions (id INTEGER PRIMARY KEY)");
        f.setVersion(1);
        f.close();
        File other = zip("foreign.zip", new String[]{"wifianalyzer.db"}, new byte[][]{java.nio.file.Files.readAllBytes(foreign.toPath())});
        assertFalse(Backup.restore(ctx, Uri.fromFile(other)));
        // 3. Far too many entries.
        String[] names = new String[5100];
        byte[][] data = new byte[5100][];
        for (int i = 0; i < names.length; i++) { names[i] = "junk/" + i; data[i] = new byte[]{1}; }
        assertFalse(Backup.restore(ctx, Uri.fromFile(zip("many.zip", names, data))));
        // 4. A good backup that also carries path tricks: restores, and nothing lands outside the app's folders.
        byte[] db;
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.FileInputStream(good))) {
            java.util.zip.ZipEntry e = z.getNextEntry();
            while (e != null && !e.getName().equals("wifianalyzer.db")) e = z.getNextEntry();
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = z.read(buf)) > 0; ) b.write(buf, 0, n);
            db = b.toByteArray();
        }
        // A subfolder inside plans/ is not something this app writes: it is ignored, the rest restores.
        File nested = zip("nested.zip", new String[]{"wifianalyzer.db", "plans/sub/deep.jpg"}, new byte[][]{db, {2}});
        Store.deleteSession(ctx, id);
        assertTrue(Backup.restore(ctx, Uri.fromFile(nested)));
        assertNotNull(Store.session(ctx, id));
        assertFalse(new File(Backup.plans(ctx), "sub").exists());
        // Path-traversal names: Android 14+ refuses such a zip outright, older versions skip those entries.
        // Either way nothing may land outside the app's own folders.
        File tricky = zip("tricky.zip", new String[]{"wifianalyzer.db", "plans/../../evil.txt", "../evil2"},
                new byte[][]{db, {1}, {3}});
        Store.deleteSession(ctx, id);
        boolean restored = Backup.restore(ctx, Uri.fromFile(tricky));
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            assertFalse(restored);
            assertTrue(Store.session(ctx, id) == null);   // refused: the data is exactly as it was
            assertTrue(Backup.restore(ctx, Uri.fromFile(nested)));
        } else {
            assertTrue(restored);
        }
        assertNotNull(Store.session(ctx, id));
        assertFalse(new File(ctx.getFilesDir(), "evil.txt").exists());
        assertFalse(new File(ctx.getFilesDir().getParentFile(), "evil2").exists());
        File dir = ctx.getDatabasePath(Db.NAME).getParentFile();
        assertFalse(new File(dir, Db.NAME + ".restore").exists());
        assertFalse(new File(dir, Db.NAME + ".undo").exists());
        // Every refusal above left the current data alone.
        assertNotNull(Store.session(ctx, id));
    }

    private static File zip(String name, String[] names, byte[][] data) throws Exception {
        File out = new File(ctx.getCacheDir(), name);
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(new FileOutputStream(out))) {
            for (int i = 0; i < names.length; i++) {
                z.putNextEntry(new java.util.zip.ZipEntry(names[i]));
                z.write(data[i]);
                z.closeEntry();
            }
        }
        return out;
    }

    /** Adds a marked point at plan position (x, y). */
    private static void mark(long id, long t, String name, double x, double y, int rssi) {
        Store.WifiRow r = new Store.WifiRow();
        r.t = t;
        r.rssi = rssi;
        r.mark = name;
        r.x = x;
        r.y = y;
        r.bssid = "aa:bb:cc:dd:ee:01";
        r.freq = 5180;
        Store.addWifi(ctx, id, r);
    }

    @Test public void k_pdfPlanScaleZonesBeforeAfter() throws Exception {
        // A one-page PDF drawing as the floor plan.
        File drawing = new File(ctx.getCacheDir(), "drawing.pdf");
        android.graphics.pdf.PdfDocument d = new android.graphics.pdf.PdfDocument();
        android.graphics.pdf.PdfDocument.Page page = d.startPage(new android.graphics.pdf.PdfDocument.PageInfo.Builder(842, 421, 1).create());
        android.graphics.Paint pen = new android.graphics.Paint();
        pen.setStrokeWidth(3);
        pen.setStyle(android.graphics.Paint.Style.STROKE);
        page.getCanvas().drawRect(20, 20, 822, 401, pen);
        page.getCanvas().drawLine(421, 20, 421, 300, pen);
        page.getCanvas().drawLine(20, 210, 300, 210, pen);
        d.finishPage(page);
        try (FileOutputStream o = new FileOutputStream(drawing)) { d.writeTo(o); }
        d.close();
        Uri uri = Uri.fromFile(drawing);
        assertTrue(Plans.isPdf(ctx, uri));
        assertEquals(1, Plans.pdfPages(ctx, uri));
        String plan = Plans.storePdf(ctx, uri, 0);
        assertNotNull(plan);
        Bitmap img = Plans.load(ctx, plan);
        assertNotNull(img);
        assertEquals(2.0, img.getWidth() / (double) img.getHeight(), 0.02);

        // Before: strong on the left, a weak right side. The plan is 20 m wide.
        long t = System.currentTimeMillis();
        long before = Store.newSession(ctx, Store.WIFI, "對照測試 2F", "對照測試", plan, 20, "Test Phone", 0, 0);
        double[][] pts = {{0.1, 0.5, -42}, {0.3, 0.3, -52}, {0.3, 0.7, -55}, {0.5, 0.5, -63}, {0.7, 0.3, -72}, {0.9, 0.5, -82}, {0.7, 0.7, -74}};
        for (int k = 0; k < pts.length; k++) mark(before, t + k, "點" + (k + 1), pts[k][0], pts[k][1], (int) pts[k][2]);
        Store.endSession(ctx, before, null);
        Store.Session b = Store.session(ctx, before);
        assertEquals(20, b.scale, 1e-9);
        assertEquals("Test Phone", b.device);

        // After: a mesh node on the right, measured with a calibrated phone (+3 dB).
        long after = Store.newSession(ctx, Store.WIFI, "對照測試 2F 改善後", "對照測試", plan, 20, "Test Phone", 3, before);
        for (int k = 0; k < pts.length; k++)
            mark(after, t + 100 + k, "點" + (k + 1), pts[k][0], pts[k][1], (int) Math.max(pts[k][2], -63) - 3);
        Store.endSession(ctx, after, null);
        Store.Session a = Store.session(ctx, after);
        assertEquals(before, a.before);
        assertEquals(3, a.offset);
        assertEquals(after, Store.after(ctx, before).id);

        Intent i = new Intent(ctx, FloorPlanActivity.class).putExtra(FloorPlanActivity.SESSION, before);
        try (ActivityScenario<FloorPlanActivity> s = ActivityScenario.launch(i)) {
            SystemClock.sleep(2500);
            shot("floor_plan_zones");
        }
        try (ActivityScenario<SessionActivity> s = ActivityScenario.launch(new Intent(ctx, SessionActivity.class)
                .putExtra(SessionActivity.ID, after))) {
            SystemClock.sleep(1500);
            shot("session_after");
        }
        File dir = new File(ctx.getExternalFilesDir(null), "screens");
        dir.mkdirs();
        File one = new File(dir, "report_zones" + suffix + ".pdf"), cmp = new File(dir, "report_compare" + suffix + ".pdf");
        assertTrue(PdfReport.write(ctx, b, Store.wifiRows(ctx, before), null, Uri.fromFile(one)));
        assertTrue(PdfReport.writeCompare(ctx, b, Store.wifiRows(ctx, before), a, Store.wifiRows(ctx, after), Uri.fromFile(cmp)));
        assertTrue(cmp.length() > 2000);
    }
}
