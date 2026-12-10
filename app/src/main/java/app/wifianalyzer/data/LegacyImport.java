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

    public static synchronized void run(Context c) {
        SharedPreferences p = c.getSharedPreferences("migration", Context.MODE_PRIVATE);
        if (p.getBoolean("v2", false)) return;
        Set<String> done = new HashSet<>(p.getStringSet("done", new HashSet<String>()));
        File legacy = new File(c.getFilesDir(), "legacy");
        importDir(c, new File(c.getFilesDir(), "logs"), Store.WIFI, legacy, p, done);
        importDir(c, new File(c.getFilesDir(), "cell1"), Store.CELL1, legacy, p, done);
        importDir(c, new File(c.getFilesDir(), "cell2"), Store.CELL2, legacy, p, done);
        importAlerts(c, new File(c.getFilesDir(), "alerts.txt"), legacy, p, done);
        String report = c.getSharedPreferences("observe", Context.MODE_PRIVATE).getString("report", "");
        if (!report.isEmpty() && !done.contains("observe-report") && !exists(c, "SELECT 1 FROM sessions WHERE kind=? AND summary=? LIMIT 1",
                Store.OBSERVE, report)) {
            long now = System.currentTimeMillis();
            if (Store.addSession(c, Store.OBSERVE, now, now, null, report) >= 0) remember(p, done, "observe-report");
        }
        p.edit().putBoolean("v2", true).apply();
    }

    private static void remember(SharedPreferences p, Set<String> done, String key) {
        done.add(key);
        p.edit().putStringSet("done", new HashSet<>(done)).commit();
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

    private static void importDir(Context c, File dir, String kind, File legacy, SharedPreferences p, Set<String> done) {
        File[] files = dir.listFiles();
        if (files == null) return;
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
                    continue;   // unreadable now: leave it where it is
                }
                // Nothing usable in a file that has content: keep it untouched for manual rescue.
                if (rows.good == 0 && rows.bad > 0) continue;
                long ended = f.lastModified();
                // Already in the database (an earlier run was cut off before it could note the file).
                if (rows.good > 0 && !exists(c, "SELECT 1 FROM sessions WHERE kind=? AND started=? AND ended=? LIMIT 1",
                        kind, String.valueOf(start), String.valueOf(ended)) && !store(c, kind, start, ended, rows)) continue;
                remember(p, done, key);
            }
            move(f, new File(legacy, dir.getName()));
        }
    }

    /** One session with all its rows in one transaction. False if anything failed (nothing is kept then). */
    private static boolean store(Context c, String kind, long start, long ended, Rows rows) {
        SQLiteDatabase d = Db.get(c).getWritableDatabase();
        d.beginTransaction();
        try {
            long id = Store.addSession(c, kind, start, ended, null, null);
            if (id < 0) return false;
            for (Store.WifiRow w : rows.wifi) Store.addWifi(c, id, w);
            for (Store.CellRow x : rows.cell) Store.addCell(c, id, x);
            d.setTransactionSuccessful();
            return true;
        } catch (RuntimeException e) {
            return false;
        } finally {
            d.endTransaction();
        }
    }

    private static void importAlerts(Context c, File f, File legacy, SharedPreferences p, Set<String> done) {
        if (!f.exists()) return;
        if (!done.contains("alerts.txt") && !exists(c, "SELECT 1 FROM alerts WHERE code=? LIMIT 1", "LEGACY")) {
            int year = Calendar.getInstance().get(Calendar.YEAR);
            SQLiteDatabase d = Db.get(c).getWritableDatabase();
            d.beginTransaction();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.length() < 12) continue;
                    long t;
                    try {
                        t = new SimpleDateFormat("yyyy MM-dd HH:mm", Locale.US).parse(year + " " + line.substring(0, 11)).getTime();
                    } catch (ParseException e) {
                        t = f.lastModified();
                    }
                    Store.addAlertAt(c, t, "LEGACY", line.substring(11).trim());
                }
                d.setTransactionSuccessful();
            } catch (IOException | RuntimeException e) {
                return;   // nothing was kept; the file stays for the next start
            } finally {
                d.endTransaction();
            }
        }
        remember(p, done, "alerts.txt");
        move(f, legacy);
    }

    /** Moves a file; if that is not possible, copies it and removes the original only once the copy is complete. */
    static void move(File f, File dir) {
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        File to = new File(dir, f.getName());
        if (f.renameTo(to)) return;
        try (InputStream in = new FileInputStream(f); OutputStream o = new FileOutputStream(to)) {
            byte[] buf = new byte[1 << 14];
            for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
        } catch (IOException e) {
            to.delete();
            return;   // keep the original
        }
        if (to.length() == f.length()) f.delete();
    }
}
