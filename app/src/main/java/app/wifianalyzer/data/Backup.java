package app.wifianalyzer.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Whole-app backup as one zip: the database and the floor-plan images.
 * Restore checks the file first and keeps the current data if anything is wrong.
 */
public final class Backup {
    private Backup() { }

    private static final String DB = "wifianalyzer.db", PLANS = "plans/", SETTINGS = "settings.json";

    public static File plans(Context c) {
        File d = new File(c.getFilesDir(), "plans");
        d.mkdirs();
        return d;
    }

    public static void export(Context c, Uri to) throws IOException {
        SQLiteDatabase d = Db.get(c).getWritableDatabase();
        File db = c.getDatabasePath(Db.NAME);
        // An immediate transaction blocks writers, so the file is consistent while it is copied.
        d.beginTransactionNonExclusive();
        try (OutputStream raw = c.getContentResolver().openOutputStream(to, "wt")) {
            if (raw == null) throw new IOException("cannot open");
            try (ZipOutputStream z = new ZipOutputStream(raw)) {
                add(z, DB, db);
                File[] plans = plans(c).listFiles();
                if (plans != null) for (File p : plans) add(z, PLANS + p.getName(), p);
                z.putNextEntry(new ZipEntry(SETTINGS));
                z.write(settings(c).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                z.closeEntry();
            }
        } finally {
            d.endTransaction();
        }
    }

    private static void add(ZipOutputStream z, String name, File f) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) {
            copy(in, z);
        }
        z.closeEntry();
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[1 << 16];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }

    /** Restores a backup made by {@link #export}. Returns false (and changes nothing) if the file is not one. */
    public static boolean restore(Context c, Uri from) throws IOException {
        File tmp = new File(c.getCacheDir(), "restore");
        deleteTree(tmp);
        tmp.mkdirs();
        File db = null;
        try (InputStream raw = c.getContentResolver().openInputStream(from)) {
            if (raw == null) return false;
            try (ZipInputStream z = new ZipInputStream(raw)) {
                for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                    String name = e.getName();
                    if (name.contains("..") || e.isDirectory()) continue;
                    File out;
                    if (name.equals(DB)) out = db = new File(tmp, DB);
                    else if (name.equals(SETTINGS)) out = new File(tmp, SETTINGS);
                    else if (name.startsWith(PLANS)) out = new File(tmp, name);
                    else continue;
                    out.getParentFile().mkdirs();
                    try (OutputStream o = new FileOutputStream(out)) {
                        copy(z, o);
                    }
                }
            }
        }
        if (db == null || !valid(db)) {
            deleteTree(tmp);
            return false;
        }
        synchronized (Db.class) {
            Db.reset();
            File target = c.getDatabasePath(Db.NAME);
            new File(target.getPath() + "-journal").delete();
            if (!db.renameTo(target)) {
                try (InputStream in = new FileInputStream(db); OutputStream o = new FileOutputStream(target)) {
                    copy(in, o);
                }
            }
            // Anything that reopened the database during the swap still points at the old file.
            Db.reset();
            File plans = new File(tmp, "plans");
            File[] list = plans.listFiles();
            if (list != null) for (File p : list) p.renameTo(new File(plans(c), p.getName()));
            applySettings(c, new File(tmp, SETTINGS));
        }
        deleteTree(tmp);
        return true;
    }

    /** Report details and mode as JSON; values are strings, booleans or numbers. */
    private static String settings(Context c) {
        org.json.JSONObject o = new org.json.JSONObject();
        java.util.Map<String, ?> all = Prefs.get(c).getAll();
        try {
            for (String k : Prefs.PORTABLE) if (all.containsKey(k)) o.put(k, all.get(k));
        } catch (org.json.JSONException ignored) {
        }
        return o.toString();
    }

    private static void applySettings(Context c, File f) {
        if (!f.exists()) return;
        try (InputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            copy(in, b);
            org.json.JSONObject o = new org.json.JSONObject(b.toString("UTF-8"));
            android.content.SharedPreferences.Editor e = Prefs.get(c).edit();
            for (String k : Prefs.PORTABLE) {
                Object v = o.opt(k);
                if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
                else if (v instanceof Integer) e.putInt(k, (Integer) v);
                else if (v instanceof Number) e.putFloat(k, ((Number) v).floatValue());
                else if (v instanceof String) e.putString(k, (String) v);
            }
            e.apply();
        } catch (IOException | org.json.JSONException | RuntimeException ignored) {
            // Settings are a convenience; the data itself is already restored.
        }
    }

    /** A real database of this app with a version this app can open. */
    private static boolean valid(File f) {
        try (SQLiteDatabase d = SQLiteDatabase.openDatabase(f.getPath(), null, SQLiteDatabase.OPEN_READONLY)) {
            if (d.getVersion() < 1 || d.getVersion() > Db.VERSION) return false;
            d.rawQuery("SELECT id FROM sessions LIMIT 1", null).close();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void deleteTree(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File x : k) deleteTree(x);
        f.delete();
    }
}
