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

    /** Not enough free space to restore without risking the current data. */
    public static final class NoSpace extends IOException {
        NoSpace() { super("no space"); }
    }

    /** Plan images that could not be put in place by the last successful restore (the records are restored). */
    public static volatile int planErrors;

    // Limits for what a restore will unpack, so a crafted or damaged zip cannot fill the phone.
    static final int MAX_ENTRIES = 5000;
    static final long MAX_DB = 2L << 30, MAX_PLAN = 64L << 20, MAX_SETTINGS = 1L << 20, MAX_TOTAL = 3L << 30;
    private static final long MARGIN = 16L << 20;
    private static final String[] TABLES = {"sessions", "wifi_samples", "cell_samples", "monitor", "alerts", "devices"};

    /**
     * Restores a backup made by {@link #export}. Returns false, with the current data untouched, if the file is not a
     * usable backup. Everything that can fail (unpacking, space, copying, checking) happens before the current database
     * is replaced; after the swap the new database is checked again and the old one is put back if it does not open.
     */
    public static boolean restore(Context c, Uri from) throws IOException {
        File tmp = new File(c.getCacheDir(), "restore");
        deleteTree(tmp);
        tmp.mkdirs();
        try {
            if (tmp.getUsableSpace() < MARGIN) throw new NoSpace();
            File db = extract(c, from, tmp);
            if (db == null || !valid(db)) return false;
            install(c, tmp, db);
            return true;
        } finally {
            deleteTree(tmp);
        }
    }

    /** Unpacks the known entries into {@code tmp}; returns the database file, or null if this is not a backup. */
    private static File extract(Context c, Uri from, File tmp) throws IOException {
        File db = null;
        long total = 0;
        int entries = 0;
        try (InputStream raw = c.getContentResolver().openInputStream(from)) {
            if (raw == null) return null;
            try (ZipInputStream z = new ZipInputStream(raw)) {
                for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                    if (++entries > MAX_ENTRIES) return null;
                    String name = e.getName();
                    if (e.isDirectory() || name.contains("..") || name.contains("\\")) continue;
                    File out;
                    long limit;
                    if (name.equals(DB)) { out = new File(tmp, DB); limit = MAX_DB; }
                    else if (name.equals(SETTINGS)) { out = new File(tmp, SETTINGS); limit = MAX_SETTINGS; }
                    else if (name.startsWith(PLANS) && name.indexOf('/', PLANS.length()) < 0 && name.length() > PLANS.length()) {
                        out = new File(tmp, name);
                        limit = MAX_PLAN;
                    } else continue;
                    out.getParentFile().mkdirs();
                    long n;
                    try (OutputStream o = new FileOutputStream(out)) {
                        n = copyLimited(z, o, Math.min(limit, MAX_TOTAL - total));
                    }
                    if (n < 0) return null;
                    total += n;
                    if (name.equals(DB)) db = out;
                }
            }
        } catch (java.util.zip.ZipException e) {
            return null;
        } catch (IOException e) {
            if (String.valueOf(e.getMessage()).contains("ENOSPC")) throw new NoSpace();
            throw e;
        }
        return db;
    }

    /** Copies at most {@code limit} bytes; returns the count, or -1 if the stream has more. */
    private static long copyLimited(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] buf = new byte[1 << 16];
        long n = 0;
        for (int k; (k = in.read(buf)) > 0; ) {
            n += k;
            if (n > limit) return -1;
            out.write(buf, 0, k);
        }
        return n;
    }

    private static void install(Context c, File tmp, File db) throws IOException {
        File target = c.getDatabasePath(Db.NAME);
        File dir = target.getParentFile();
        File staged = new File(dir, Db.NAME + ".restore"), undo = new File(dir, Db.NAME + ".undo");
        File plansDir = plans(c);
        File[] list = new File(tmp, "plans").listFiles();
        long need = db.length() + (target.exists() ? target.length() : 0) + MARGIN;
        if (list != null) for (File p : list) need += p.length();
        if (dir.getUsableSpace() < need) throw new NoSpace();
        java.util.List<File> stagedPlans = new java.util.ArrayList<>();
        boolean swapped = false;
        try {
            copyFile(db, staged);
            if (!valid(staged)) throw new IOException("staged copy is not valid");
            if (list != null) for (File p : list) {
                File s = new File(plansDir, p.getName() + ".restore");
                stagedPlans.add(s);
                copyFile(p, s);
            }
            synchronized (Db.class) {
                Db.reset();
                if (target.exists()) copyFile(target, undo);
                new File(target.getPath() + "-journal").delete();
                if (!staged.renameTo(target)) throw new IOException("cannot replace the database");
                swapped = true;
                if (!valid(target)) {
                    // Put the previous data back; nothing else has changed yet.
                    if (undo.exists()) {
                        copyFile(undo, staged);
                        if (!staged.renameTo(target)) throw new IOException("cannot roll back; previous data kept in " + undo.getName());
                    }
                    swapped = false;
                    throw new IOException("restored database does not open");
                }
                // Anything that reopened the database during the swap still points at the old file.
                Db.reset();
            }
        } catch (IOException | RuntimeException e) {
            staged.delete();
            for (File s : stagedPlans) s.delete();
            if (!swapped) undo.delete();
            throw e;
        }
        // From here on the restore has happened; plan images are put in place one by one.
        int errors = 0;
        for (File s : stagedPlans) {
            File dest = new File(plansDir, s.getName().substring(0, s.getName().length() - ".restore".length()));
            if (!s.renameTo(dest)) {
                try {
                    copyFile(s, dest);
                } catch (IOException e) {
                    errors++;
                }
                s.delete();
            }
        }
        planErrors = errors;
        applySettings(c, new File(tmp, SETTINGS));
        undo.delete();
    }

    private static void copyFile(File from, File to) throws IOException {
        try (InputStream in = new FileInputStream(from); OutputStream o = new FileOutputStream(to)) {
            copy(in, o);
        } catch (IOException e) {
            to.delete();
            if (String.valueOf(e.getMessage()).contains("ENOSPC")) throw new NoSpace();
            throw e;
        }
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

    /** A healthy database of this app: a version this app can open, all its tables, and no corruption. */
    static boolean valid(File f) {
        try (SQLiteDatabase d = SQLiteDatabase.openDatabase(f.getPath(), null, SQLiteDatabase.OPEN_READONLY)) {
            if (d.getVersion() < 1 || d.getVersion() > Db.VERSION) return false;
            for (String t : TABLES) {
                try (android.database.Cursor k = d.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                        new String[]{t})) {
                    if (!k.moveToFirst()) return false;
                }
            }
            try (android.database.Cursor k = d.rawQuery("PRAGMA integrity_check", null)) {
                return k.moveToFirst() && "ok".equalsIgnoreCase(k.getString(0));
            }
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
