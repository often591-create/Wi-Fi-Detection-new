package app.wifianalyzer.data;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.UUID;
import org.json.JSONObject;

/** One finished analysis waiting for a verified database write; never overwritten by another run. */
public final class PendingObservation {
    private static final String PREFS = "observe-pending";
    private static volatile Result memory;
    private static volatile boolean loaded;

    private PendingObservation() { }

    public static final class Result {
        public final long started, ended;
        public final String summary;
        /** False when even the small recovery journal could not be committed to storage. */
        public volatile boolean durable;

        private Result(long started, long ended, String summary, boolean durable) {
            this.started = started;
            this.ended = ended;
            this.summary = summary;
            this.durable = durable;
        }
    }

    public static Result get(Context c) {
        if (loaded) return memory;
        synchronized (PendingObservation.class) {
            if (!loaded) {
                SharedPreferences p = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                String summary = p.getString("summary", "");
                if (!summary.isEmpty()) memory = new Result(p.getLong("started", 0), p.getLong("ended", 0), summary, true);
                loaded = true;
            }
            return memory;
        }
    }

    /** Called before attempting SQLite. A failed journal write still leaves this result in memory. */
    public static synchronized Result retain(Context c, long started, long ended, JSONObject summary) {
        if (get(c) != null) throw new IllegalStateException("an analysis is still waiting to be saved");
        Json.put(summary, "resultId", UUID.randomUUID().toString());
        Result r = new Result(started, ended, summary.toString(), false);
        memory = r;
        loaded = true;
        persist(c, r);
        return r;
    }

    private static void persist(Context c, Result r) {
        try {
            r.durable = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putLong("started", r.started).putLong("ended", r.ended).putString("summary", r.summary).commit();
        } catch (RuntimeException e) {
            r.durable = false;
        }
    }

    /** Returns the stored id once both SQLite and journal cleanup finish, or -1 so either failure can be retried. */
    public static synchronized long save(Context c) {
        Result r = get(c);
        if (r == null) return -1;
        if (!r.durable) persist(c, r);
        final long id;
        try {
            id = Store.addObservationOnce(c, r.started, r.ended, r.summary);
        } catch (RuntimeException e) {
            return -1;
        }
        if (id < 0) return -1;
        // Keep the restore guard until journal cleanup is confirmed too. Otherwise replacing the
        // database could remove this row while a stale journal survives and re-inserts it on retry.
        // A retry after a committed insert finds the existing row and only finishes the cleanup.
        try {
            if (!c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()) {
                r.durable = false;
                return -1;
            }
        } catch (RuntimeException e) {
            r.durable = false;
            return -1;
        }
        memory = null;
        return id;
    }
}
