package app.wifianalyzer.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.List;

/** Reads and writes the history tables. Call from any thread; SQLite serialises access. */
public final class Store {
    private Store() { }

    public static final String WIFI = "wifi", CELL1 = "cell1", CELL2 = "cell2", OBSERVE = "observe",
            DIAGNOSE = "diagnose", SPEED = "speed";

    public static final class Session {
        public long id, started, ended;
        public String kind, title, site, note, summary, plan, device;
        /** Plan width in metres (0 = unknown), calibration in dB at the time, and the survey this one re-measures (0 = none). */
        public double scale;
        public int offset;
        public long before;

        /** A reading as reported, corrected by this survey's calibration. */
        public int adjust(int rssi) { return rssi <= -127 ? rssi : rssi + offset; }
    }

    public static final class WifiRow {
        public long t;
        public int rssi = -127, link = -1, freq;
        public String bssid = "", ssid = "", mark;
        public double x = -1, y = -1;
    }

    public static final class CellRow {
        public long t;
        public String type = "", band = "", cell = "", plmn = "", mark;
        public int rsrp = Integer.MAX_VALUE, rsrq = Integer.MAX_VALUE, pci = -1, channel = -1, area = -1;
        public double sinr = Double.NaN, lat = Double.NaN, lon = Double.NaN;
    }

    public static final class MonitorRow {
        public long t;
        public int rssi, link;
        public double gw, ext, loss;
        public boolean bad;
        public String bssid;
    }

    public static final class Alert {
        public long t;
        public String code, args, text;
        public int score;
    }

    public static final class Device {
        public String ip, name, label, network;
        public long first, last;
    }

    private static SQLiteDatabase w(Context c) { return Db.get(c).getWritableDatabase(); }

    private static SQLiteDatabase r(Context c) { return Db.get(c).getReadableDatabase(); }

    // ---------- sessions ----------

    public static long newSession(Context c, String kind, String title, String site, String plan) {
        return newSession(c, kind, title, site, plan, 0, null, 0, 0);
    }

    public static long newSession(Context c, String kind, String title, String site, String plan, double scale,
                                  String device, int offset, long before) {
        ContentValues v = new ContentValues();
        v.put("kind", kind);
        v.put("started", System.currentTimeMillis());
        v.put("title", title);
        v.put("site", site);
        v.put("plan", plan);
        if (scale > 0) v.put("plan_width", scale);
        v.put("device", device);
        v.put("calib", offset);
        if (before > 0) v.put("prev", before);
        return w(c).insert("sessions", null, v);
    }

    public static void setScale(Context c, long id, double widthM) {
        ContentValues v = new ContentValues();
        v.put("plan_width", widthM);
        w(c).update("sessions", v, "id=?", new String[]{String.valueOf(id)});
    }

    /** The newest survey that re-measures {@code id}, or null. */
    public static Session after(Context c, long id) {
        try (Cursor k = r(c).rawQuery("SELECT " + SESSION_COLUMNS + " FROM sessions WHERE prev=? ORDER BY started DESC LIMIT 1",
                new String[]{String.valueOf(id)})) {
            return k.moveToFirst() ? session(k) : null;
        }
    }

    /** Inserts a finished session with an explicit start time (imports, one-shot results). */
    public static long addSession(Context c, String kind, long started, long ended, String title, String summary) {
        ContentValues v = new ContentValues();
        v.put("kind", kind);
        v.put("started", started);
        v.put("ended", ended);
        v.put("title", title);
        v.put("summary", summary);
        return w(c).insert("sessions", null, v);
    }

    public static void endSession(Context c, long id, String summary) {
        ContentValues v = new ContentValues();
        v.put("ended", System.currentTimeMillis());
        if (summary != null) v.put("summary", summary);
        w(c).update("sessions", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void update(Context c, long id, String column, String value) {
        ContentValues v = new ContentValues();
        v.put(column, value);
        w(c).update("sessions", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void deleteSession(Context c, long id) {
        w(c).delete("sessions", "id=?", new String[]{String.valueOf(id)});
    }

    private static Session session(Cursor k) {
        Session s = new Session();
        s.id = k.getLong(0);
        s.kind = k.getString(1);
        s.started = k.getLong(2);
        s.ended = k.isNull(3) ? 0 : k.getLong(3);
        s.title = k.getString(4);
        s.site = k.getString(5);
        s.note = k.getString(6);
        s.summary = k.getString(7);
        s.plan = k.getString(8);
        s.scale = k.isNull(9) ? 0 : k.getDouble(9);
        s.device = k.getString(10);
        s.offset = k.isNull(11) ? 0 : k.getInt(11);
        s.before = k.isNull(12) ? 0 : k.getLong(12);
        return s;
    }

    private static final String SESSION_COLUMNS = "id, kind, started, ended, title, site, note, summary, plan, plan_width, device, calib, prev";

    public static Session session(Context c, long id) {
        try (Cursor k = r(c).rawQuery("SELECT " + SESSION_COLUMNS + " FROM sessions WHERE id=?",
                new String[]{String.valueOf(id)})) {
            return k.moveToFirst() ? session(k) : null;
        }
    }

    /** Newest first; kind null means all kinds. */
    public static List<Session> sessions(Context c, String kind, int limit) {
        List<Session> out = new ArrayList<>();
        String where = kind == null ? "" : " WHERE kind=?";
        try (Cursor k = r(c).rawQuery("SELECT " + SESSION_COLUMNS + " FROM sessions" + where
                + " ORDER BY started DESC LIMIT " + limit, kind == null ? null : new String[]{kind})) {
            while (k.moveToNext()) out.add(session(k));
        }
        return out;
    }

    public static int sampleCount(Context c, Session s) {
        String table = s.kind.startsWith("cell") ? "cell_samples" : "wifi_samples";
        try (Cursor k = r(c).rawQuery("SELECT COUNT(*) FROM " + table + " WHERE session=?",
                new String[]{String.valueOf(s.id)})) {
            return k.moveToFirst() ? k.getInt(0) : 0;
        }
    }

    // ---------- Wi-Fi samples ----------

    public static void addWifi(Context c, long session, WifiRow row) {
        ContentValues v = new ContentValues();
        v.put("session", session);
        v.put("t", row.t);
        v.put("rssi", row.rssi);
        v.put("link", row.link);
        v.put("freq", row.freq);
        v.put("bssid", row.bssid);
        v.put("ssid", row.ssid);
        v.put("mark", row.mark);
        v.put("x", row.x);
        v.put("y", row.y);
        w(c).insert("wifi_samples", null, v);
    }

    public static List<WifiRow> wifiRows(Context c, long session) {
        List<WifiRow> out = new ArrayList<>();
        try (Cursor k = r(c).rawQuery("SELECT t, rssi, link, freq, bssid, ssid, mark, x, y FROM wifi_samples"
                + " WHERE session=? ORDER BY t, rowid", new String[]{String.valueOf(session)})) {
            while (k.moveToNext()) {
                WifiRow w = new WifiRow();
                w.t = k.getLong(0);
                w.rssi = k.getInt(1);
                w.link = k.getInt(2);
                w.freq = k.getInt(3);
                w.bssid = k.isNull(4) ? "" : k.getString(4);
                w.ssid = k.isNull(5) ? "" : k.getString(5);
                w.mark = k.getString(6);
                w.x = k.isNull(7) ? -1 : k.getDouble(7);
                w.y = k.isNull(8) ? -1 : k.getDouble(8);
                out.add(w);
            }
        }
        return out;
    }

    public static void deleteMark(Context c, long session, long t) {
        w(c).delete("wifi_samples", "session=? AND t=? AND mark IS NOT NULL",
                new String[]{String.valueOf(session), String.valueOf(t)});
    }

    // ---------- cell samples ----------

    public static void addCell(Context c, long session, CellRow row) {
        ContentValues v = new ContentValues();
        v.put("session", session);
        v.put("t", row.t);
        v.put("type", row.type);
        if (row.rsrp != Integer.MAX_VALUE) v.put("rsrp", row.rsrp);
        if (row.rsrq != Integer.MAX_VALUE) v.put("rsrq", row.rsrq);
        if (!Double.isNaN(row.sinr)) v.put("sinr", row.sinr);
        v.put("pci", row.pci);
        v.put("channel", row.channel);
        v.put("band", row.band);
        v.put("cell", row.cell);
        v.put("area", row.area);
        v.put("plmn", row.plmn);
        if (!Double.isNaN(row.lat)) { v.put("lat", row.lat); v.put("lon", row.lon); }
        v.put("mark", row.mark);
        w(c).insert("cell_samples", null, v);
    }

    public static List<CellRow> cellRows(Context c, long session) {
        List<CellRow> out = new ArrayList<>();
        try (Cursor k = r(c).rawQuery("SELECT t, type, rsrp, rsrq, sinr, pci, channel, band, cell, area, plmn, lat, lon, mark"
                + " FROM cell_samples WHERE session=? ORDER BY t, rowid", new String[]{String.valueOf(session)})) {
            while (k.moveToNext()) {
                CellRow x = new CellRow();
                x.t = k.getLong(0);
                x.type = k.isNull(1) ? "" : k.getString(1);
                if (!k.isNull(2)) x.rsrp = k.getInt(2);
                if (!k.isNull(3)) x.rsrq = k.getInt(3);
                if (!k.isNull(4)) x.sinr = k.getDouble(4);
                x.pci = k.isNull(5) ? -1 : k.getInt(5);
                x.channel = k.isNull(6) ? -1 : k.getInt(6);
                x.band = k.isNull(7) ? "" : k.getString(7);
                x.cell = k.isNull(8) ? "" : k.getString(8);
                x.area = k.isNull(9) ? -1 : k.getInt(9);
                x.plmn = k.isNull(10) ? "" : k.getString(10);
                if (!k.isNull(11)) { x.lat = k.getDouble(11); x.lon = k.getDouble(12); }
                x.mark = k.getString(13);
                out.add(x);
            }
        }
        return out;
    }

    // ---------- background monitor ----------

    public static void addMonitor(Context c, MonitorRow m) {
        ContentValues v = new ContentValues();
        v.put("t", m.t);
        v.put("rssi", m.rssi);
        v.put("link", m.link);
        v.put("gw", m.gw);
        v.put("ext", m.ext);
        v.put("loss", m.loss);
        v.put("bad", m.bad ? 1 : 0);
        v.put("bssid", m.bssid);
        w(c).insert("monitor", null, v);
    }

    public static List<MonitorRow> monitor(Context c, long since) {
        List<MonitorRow> out = new ArrayList<>();
        try (Cursor k = r(c).rawQuery("SELECT t, rssi, link, gw, ext, loss, bad, bssid FROM monitor WHERE t>=? ORDER BY t",
                new String[]{String.valueOf(since)})) {
            while (k.moveToNext()) {
                MonitorRow m = new MonitorRow();
                m.t = k.getLong(0);
                m.rssi = k.getInt(1);
                m.link = k.getInt(2);
                m.gw = k.getDouble(3);
                m.ext = k.getDouble(4);
                m.loss = k.getDouble(5);
                m.bad = k.getInt(6) != 0;
                m.bssid = k.getString(7);
                out.add(m);
            }
        }
        return out;
    }

    public static void addAlert(Context c, String code, int score, String args, String text) {
        ContentValues v = new ContentValues();
        v.put("t", System.currentTimeMillis());
        v.put("code", code);
        v.put("score", score);
        v.put("args", args);
        v.put("text", text);
        w(c).insert("alerts", null, v);
    }

    public static void addAlertAt(Context c, long t, String code, String text) {
        ContentValues v = new ContentValues();
        v.put("t", t);
        v.put("code", code);
        v.put("text", text);
        w(c).insert("alerts", null, v);
    }

    public static List<Alert> alerts(Context c, int limit) {
        List<Alert> out = new ArrayList<>();
        try (Cursor k = r(c).rawQuery("SELECT t, code, score, args, text FROM alerts ORDER BY t DESC LIMIT " + limit, null)) {
            while (k.moveToNext()) {
                Alert a = new Alert();
                a.t = k.getLong(0);
                a.code = k.getString(1);
                a.score = k.getInt(2);
                a.args = k.getString(3);
                a.text = k.getString(4);
                out.add(a);
            }
        }
        return out;
    }

    /** Drops monitor rows and alerts older than the retention period; recorded sessions are kept. */
    public static void prune(Context c, int days) {
        String before = String.valueOf(System.currentTimeMillis() - days * 86_400_000L);
        w(c).delete("monitor", "t<?", new String[]{before});
        w(c).delete("alerts", "t<?", new String[]{before});
    }

    // ---------- devices ----------

    /** Records a device seen now; returns true if it was never seen on this network before. */
    public static boolean seeDevice(Context c, String network, String ip, String name) {
        long now = System.currentTimeMillis();
        SQLiteDatabase db = w(c);
        boolean known;
        try (Cursor k = db.rawQuery("SELECT 1 FROM devices WHERE ip=? AND network=?", new String[]{ip, network})) {
            known = k.moveToFirst();
        }
        ContentValues v = new ContentValues();
        v.put("last", now);
        if (name != null && !name.isEmpty()) v.put("name", name);
        if (known) {
            db.update("devices", v, "ip=? AND network=?", new String[]{ip, network});
        } else {
            v.put("ip", ip);
            v.put("network", network);
            v.put("first", now);
            db.insertWithOnConflict("devices", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        }
        return !known;
    }

    /**
     * Carries a device list recorded under an older network key over to the current one, once: only when nothing is
     * recorded under the new key yet, so two networks are never merged by this call.
     */
    public static void migrateDevices(Context c, String oldKey, String newKey) {
        if (oldKey.equals(newKey)) return;
        SQLiteDatabase db = w(c);
        try (Cursor k = db.rawQuery("SELECT 1 FROM devices WHERE network=? LIMIT 1", new String[]{newKey})) {
            if (k.moveToFirst()) return;
        }
        db.execSQL("UPDATE OR IGNORE devices SET network=? WHERE network=?", new String[]{newKey, oldKey});
    }

    public static List<Device> devices(Context c, String network) {
        List<Device> out = new ArrayList<>();
        try (Cursor k = r(c).rawQuery("SELECT ip, name, label, first, last, network FROM devices WHERE network=?",
                new String[]{network})) {
            while (k.moveToNext()) {
                Device d = new Device();
                d.ip = k.getString(0);
                d.name = k.getString(1);
                d.label = k.getString(2);
                d.first = k.getLong(3);
                d.last = k.getLong(4);
                d.network = k.getString(5);
                out.add(d);
            }
        }
        return out;
    }

    public static void labelDevice(Context c, String network, String ip, String label) {
        ContentValues v = new ContentValues();
        v.put("label", label);
        w(c).update("devices", v, "ip=? AND network=?", new String[]{ip, network});
    }
}
