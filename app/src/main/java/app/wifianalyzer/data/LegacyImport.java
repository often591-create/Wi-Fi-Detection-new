package app.wifianalyzer.data;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * One-time import of version 2.x files (CSV recordings, alert log, last analysis) into the database,
 * so updating never loses history. The old files are moved to files/legacy, not deleted.
 */
public final class LegacyImport {
    private LegacyImport() { }

    public static synchronized void run(Context c) {
        SharedPreferences p = c.getSharedPreferences("migration", Context.MODE_PRIVATE);
        if (p.getBoolean("v2", false)) return;
        File legacy = new File(c.getFilesDir(), "legacy");
        importDir(c, new File(c.getFilesDir(), "logs"), Store.WIFI, legacy);
        importDir(c, new File(c.getFilesDir(), "cell1"), Store.CELL1, legacy);
        importDir(c, new File(c.getFilesDir(), "cell2"), Store.CELL2, legacy);
        importAlerts(c, new File(c.getFilesDir(), "alerts.txt"), legacy);
        String report = c.getSharedPreferences("observe", Context.MODE_PRIVATE).getString("report", "");
        if (!report.isEmpty()) Store.addSession(c, Store.OBSERVE, System.currentTimeMillis(), System.currentTimeMillis(),
                null, report);
        p.edit().putBoolean("v2", true).apply();
    }

    private static long stamp(String name) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
            return f.parse(name.replace(".csv", "")).getTime();
        } catch (ParseException | NullPointerException e) {
            return -1;
        }
    }

    private static void importDir(Context c, File dir, String kind, File legacy) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (!f.getName().endsWith(".csv")) continue;
            long start = stamp(f.getName());
            if (start < 0) start = f.lastModified();
            long id = Store.addSession(c, kind, start, f.lastModified(), null, null);
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                r.readLine();
                for (String line; (line = r.readLine()) != null; ) {
                    String[] col = line.split(",", -1);
                    if (col.length < 2) continue;
                    long t = start + Long.parseLong(col[0].trim()) * 1000;
                    if (kind.equals(Store.WIFI)) {
                        Store.WifiRow w = new Store.WifiRow();
                        w.t = t;
                        w.rssi = Integer.parseInt(col[1].trim());
                        if (col.length > 2 && !col[2].isEmpty()) w.mark = col[2];
                        Store.addWifi(c, id, w);
                    } else {
                        Store.CellRow x = new Store.CellRow();
                        x.t = t;
                        if (!"-".equals(col[1])) x.rsrp = Integer.parseInt(col[1].trim());
                        if (col.length > 2 && !"-".equals(col[2]) && !col[2].isEmpty()) x.rsrq = Integer.parseInt(col[2].trim());
                        if (col.length > 3 && !"-".equals(col[3]) && !col[3].isEmpty()) x.sinr = Double.parseDouble(col[3].trim());
                        if (col.length > 4 && !"-".equals(col[4]) && !col[4].isEmpty()) x.pci = Integer.parseInt(col[4].trim());
                        Store.addCell(c, id, x);
                    }
                }
            } catch (Exception ignored) {
                // keep what was read; a damaged line ends the import of that file
            }
            move(f, new File(legacy, dir.getName()));
        }
    }

    private static void importAlerts(Context c, File f, File legacy) {
        if (!f.exists()) return;
        int year = Calendar.getInstance().get(Calendar.YEAR);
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
        } catch (Exception ignored) {
        }
        move(f, legacy);
    }

    private static void move(File f, File dir) {
        dir.mkdirs();
        if (!f.renameTo(new File(dir, f.getName()))) f.delete();
    }
}
