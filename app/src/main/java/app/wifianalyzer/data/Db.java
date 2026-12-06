package app.wifianalyzer.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/**
 * All history lives in one SQLite file, so backup and restore are a single copy.
 * Rollback journal (not WAL) keeps the file self-contained for that copy.
 */
public final class Db extends SQLiteOpenHelper {
    public static final String NAME = "wifianalyzer.db";
    public static final int VERSION = 2;
    private static Db instance;

    public static synchronized Db get(Context c) {
        if (instance == null) instance = new Db(c.getApplicationContext());
        return instance;
    }

    /** Closes the shared instance so the file can be replaced (restore). */
    public static synchronized void reset() {
        if (instance != null) instance.close();
        instance = null;
    }

    private Db(Context c) { super(c, NAME, null, VERSION); }

    @Override public void onConfigure(SQLiteDatabase db) {
        db.disableWriteAheadLogging();
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        // kind: wifi (signal record / survey), cell1, cell2, observe (analysis during use), diagnose, speed
        db.execSQL("CREATE TABLE sessions (id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL,"
                + " started INTEGER NOT NULL, ended INTEGER, title TEXT, site TEXT, note TEXT, summary TEXT, plan TEXT,"
                + " plan_width REAL, device TEXT, calib INTEGER, prev INTEGER)");
        db.execSQL("CREATE TABLE wifi_samples (session INTEGER NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,"
                + " t INTEGER NOT NULL, rssi INTEGER, link INTEGER, freq INTEGER, bssid TEXT, ssid TEXT,"
                + " mark TEXT, x REAL, y REAL)");
        db.execSQL("CREATE INDEX wifi_session ON wifi_samples(session, t)");
        db.execSQL("CREATE TABLE cell_samples (session INTEGER NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,"
                + " t INTEGER NOT NULL, type TEXT, rsrp INTEGER, rsrq INTEGER, sinr REAL, pci INTEGER, channel INTEGER,"
                + " band TEXT, cell TEXT, area INTEGER, plmn TEXT, lat REAL, lon REAL, mark TEXT)");
        db.execSQL("CREATE INDEX cell_session ON cell_samples(session, t)");
        db.execSQL("CREATE TABLE monitor (t INTEGER NOT NULL, rssi INTEGER, link INTEGER, gw REAL, ext REAL,"
                + " loss REAL, bad INTEGER, bssid TEXT)");
        db.execSQL("CREATE INDEX monitor_t ON monitor(t)");
        db.execSQL("CREATE TABLE alerts (t INTEGER NOT NULL, code TEXT NOT NULL, score INTEGER, args TEXT, text TEXT)");
        db.execSQL("CREATE TABLE devices (ip TEXT NOT NULL, network TEXT NOT NULL, name TEXT, label TEXT, first INTEGER, last INTEGER,"
                + " PRIMARY KEY (ip, network))");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        // Migrations only add; user data is never dropped.
        if (from < 2) {
            // plan_width: in metres; device and calib: the phone and its calibration at the time;
            // prev: the survey this one re-measures after changes.
            db.execSQL("ALTER TABLE sessions ADD COLUMN plan_width REAL");
            db.execSQL("ALTER TABLE sessions ADD COLUMN device TEXT");
            db.execSQL("ALTER TABLE sessions ADD COLUMN calib INTEGER");
            db.execSQL("ALTER TABLE sessions ADD COLUMN prev INTEGER");
        }
    }
}
