package app.wifianalyzer.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One-time import of version 2.x files (CSV recordings, alert log, last analysis) into the database,
 * so updating never loses history.
 *
 * <p>Safe to interrupt and to run twice: each file goes into the database in one transaction (all of it or none),
 * is remembered as imported, and is also recognised in the database itself. A damaged line is skipped, not fatal.
 * Files are moved to files/legacy; a file that cannot be moved or that could not be read at all stays where it is,
 * and nothing is ever deleted unless a verified copy exists.
 */
public final class LegacyImport {
    private LegacyImport() { }

    public static void run(Context c) {
        synchronized (Store.class) {
            SharedPreferences p = c.getSharedPreferences("migration", Context.MODE_PRIVATE);
            // Older releases set v2 even after a failed file. Always retry files still in the source directories.
            Set<String> done = new HashSet<>(p.getStringSet("done", new HashSet<String>()));
            File legacy = new File(c.getFilesDir(), "legacy");
            boolean complete = importDir(c, new File(c.getFilesDir(), "logs"), Store.WIFI, legacy, p, done);
            complete &= importDir(c, new File(c.getFilesDir(), "cell1"), Store.CELL1, legacy, p, done);
            complete &= importDir(c, new File(c.getFilesDir(), "cell2"), Store.CELL2, legacy, p, done);
            complete &= importAlerts(c, new File(c.getFilesDir(), "alerts.txt"), legacy, p, done);
            String report = c.getSharedPreferences("observe", Context.MODE_PRIVATE).getString("report", "");
            if (!report.isEmpty() && !done.contains("observe-report")) {
                try {
                    long now = System.currentTimeMillis();
                    boolean saved = exists(c, "SELECT 1 FROM sessions WHERE kind=? AND summary=? LIMIT 1", Store.OBSERVE, report)
                            || Store.addSession(c, Store.OBSERVE, now, now, null, report) >= 0;
                    complete &= saved && remember(p, done, "observe-report");
                } catch (RuntimeException e) {
                    complete = false;
                }
            }
            p.edit().putBoolean("v2", complete).commit();
        }
    }

    private static boolean remember(SharedPreferences p, Set<String> done, String key) {
        Set<String> next = new HashSet<>(done);
        next.add(key);
        if (!p.edit().putStringSet("done", next).commit()) return false;
        done.add(key);
        return true;
    }

    private static boolean exists(Context c, String sql, String... args) {
        try (Cursor k = Db.get(c).getReadableDatabase().rawQuery(sql, args)) {
            return k.moveToFirst();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static long stamp(String name) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
            return f.parse(name.replace(".csv", "")).getTime();
        } catch (ParseException | NullPointerException e) {
            return -1;
        }
    }

    /** What could be read from one CSV file. */
    static final class Rows {
        final List<Store.WifiRow> wifi = new ArrayList<>();
        final List<Store.CellRow> cell = new ArrayList<>();
        int good, bad;
    }

    /** Reads every line it can; a damaged line is counted and skipped, the rest of the file is still used. */
    static Rows parse(File f, String kind, long start) throws IOException {
        Rows out = new Rows();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            r.readLine();
            for (String line; (line = r.readLine()) != null; ) {
                if (line.trim().isEmpty()) continue;
                try {
                    String[] col = line.split(",", -1);
                    if (col.length < 2) throw new NumberFormatException();
                    long t = start + Long.parseLong(col[0].trim()) * 1000;
                    if (kind.equals(Store.WIFI)) {
                        Store.WifiRow w = new Store.WifiRow();
                        w.t = t;
                        w.rssi = Integer.parseInt(col[1].trim());
                        if (col.length > 2 && !col[2].isEmpty()) w.mark = col[2];
                        out.wifi.add(w);
                    } else {
                        Store.CellRow x = new Store.CellRow();
                        x.t = t;
                        if (!"-".equals(col[1])) x.rsrp = Integer.parseInt(col[1].trim());
                        if (col.length > 2 && !"-".equals(col[2]) && !col[2].isEmpty()) x.rsrq = Integer.parseInt(col[2].trim());
                        if (col.length > 3 && !"-".equals(col[3]) && !col[3].isEmpty()) x.sinr = Double.parseDouble(col[3].trim());
                        if (col.length > 4 && !"-".equals(col[4]) && !col[4].isEmpty()) x.pci = Integer.parseInt(col[4].trim());
                        out.cell.add(x);
                    }
                    out.good++;
                } catch (RuntimeException e) {
                    out.bad++;
                }
            }
        }
        return out;
    }

    private static boolean importDir(Context c, File dir, String kind, File legacy, SharedPreferences p, Set<String> done) {
        File[] files = dir.listFiles();
        if (files == null) return !dir.exists();
        boolean complete = true;
        for (File f : files) {
            if (!f.getName().endsWith(".csv")) continue;
            String key = dir.getName() + "/" + f.getName();
            long start = stamp(f.getName());
            if (start < 0) start = f.lastModified();
            if (!done.contains(key)) {
                Rows rows;
                try {
                    rows = parse(f, kind, start);
                } catch (IOException e) {
                    complete = false;
                    continue;   // unreadable now: leave it where it is
                }
                // Nothing usable in a file that has content: keep it untouched for manual rescue.
                if (rows.good == 0 && rows.bad > 0) { complete = false; continue; }
                long ended = f.lastModified();
                // Already in the database (an earlier run was cut off before it could note the file).
                if (rows.good > 0 && !exists(c, "SELECT 1 FROM sessions WHERE kind=? AND started=? AND ended=? LIMIT 1",
                        kind, String.valueOf(start), String.valueOf(ended)) && !store(c, kind, start, ended, rows)) {
                    complete = false;
                    continue;
                }
                if (!remember(p, done, key)) { complete = false; continue; }
            }
            complete &= move(f, new File(legacy, dir.getName()));
        }
        return complete;
    }

    /** One session with all its rows in one transaction. False if anything failed (nothing is kept then). */
    private static boolean store(Context c, String kind, long start, long ended, Rows rows) {
        SQLiteDatabase d;
        try {
            d = Db.get(c).getWritableDatabase();
            d.beginTransaction();
        } catch (RuntimeException e) {
            return false;
        }
        boolean saved = false;
        try {
            long id = Store.addSession(c, kind, start, ended, null, null);
            if (id < 0) throw new IllegalStateException("cannot save imported session");
            for (Store.WifiRow w : rows.wifi)
                if (Store.addWifi(c, id, w) < 0) throw new IllegalStateException("cannot save imported sample");
            for (Store.CellRow x : rows.cell)
                if (Store.addCell(c, id, x) < 0) throw new IllegalStateException("cannot save imported sample");
            d.setTransactionSuccessful();
            saved = true;
        } catch (RuntimeException e) {
            saved = false;
        } finally {
            try { d.endTransaction(); } catch (RuntimeException e) { saved = false; }
        }
        return saved;
    }

    private static boolean importAlerts(Context c, File f, File legacy, SharedPreferences p, Set<String> done) {
        if (!f.exists()) return true;
        if (!done.contains("alerts.txt")) {
            int year = Calendar.getInstance().get(Calendar.YEAR);
            SQLiteDatabase d;
            try {
                d = Db.get(c).getWritableDatabase();
                d.beginTransaction();
            } catch (RuntimeException e) {
                return false;
            }
            boolean saved = false;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.length() < 12) continue;
                    long t;
                    try {
                        t = new SimpleDateFormat("yyyy MM-dd HH:mm", Locale.US).parse(year + " " + line.substring(0, 11)).getTime();
                    } catch (ParseException e) {
                        t = f.lastModified();
                    }
                    String text = line.substring(11).trim();
                    if (!exists(c, "SELECT 1 FROM alerts WHERE code=? AND t=? AND text=? LIMIT 1",
                            "LEGACY", String.valueOf(t), text) && Store.addAlertAt(c, t, "LEGACY", text) < 0)
                        throw new IllegalStateException("cannot save imported alert");
                }
                d.setTransactionSuccessful();
                saved = true;
            } catch (IOException | RuntimeException e) {
                saved = false;
            } finally {
                try { d.endTransaction(); } catch (RuntimeException e) { saved = false; }
            }
            if (!saved) return false;   // nothing was kept; the file stays for the next start
        }
        return remember(p, done, "alerts.txt") && move(f, legacy);
    }

    /** Moves a file; if that is not possible, copies it and removes the original only once the copy is complete. */
    static boolean move(File f, File dir) {
        if (!dir.isDirectory() && !dir.mkdirs()) return false;
        File to = new File(dir, f.getName());
        if (f.renameTo(to)) return true;
        try (InputStream in = new FileInputStream(f); OutputStream o = new FileOutputStream(to)) {
            byte[] buf = new byte[1 << 14];
            for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
        } catch (IOException e) {
            to.delete();
            return false;   // keep the original
        }
        return to.length() == f.length() && f.delete();
    }
}
