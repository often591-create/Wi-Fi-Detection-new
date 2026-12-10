package app.wifianalyzer.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.data.Store;
import java.util.List;

/** Every saved recording, survey, analysis, diagnosis and speed test, newest first. */
public class HistoryActivity extends BaseActivity {
    private static final String[] KINDS = {null, Store.WIFI, "cell", Store.OBSERVE, Store.DIAGNOSE, Store.SPEED};
    private static final int[] NAMES = {R.string.kind_all, R.string.kind_wifi, R.string.kind_cell, R.string.kind_observe,
            R.string.kind_diagnose, R.string.kind_speed};
    private LinearLayout list;
    private final Button[] filters = new Button[KINDS.length];
    private int filter;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout page = Ui.page(this);
        LinearLayout row1 = Ui.row(this), row2 = Ui.row(this);
        for (int i = 0; i < KINDS.length; i++) {
            final int n = i;
            filters[i] = Ui.button(this, getString(NAMES[i]), v -> { filter = n; load(); });
            (i < 3 ? row1 : row2).addView(filters[i], Ui.weight());
        }
        page.addView(row1);
        page.addView(row2);
        page.addView(Ui.note(this, getString(R.string.history_hint)));
        list = Ui.column(this);
        page.addView(list);
        content(getString(R.string.history), true, Ui.scroll(page));
    }

    @Override protected void onResume() {
        super.onResume();
        load();
    }

    private void load() {
        for (int i = 0; i < filters.length; i++) filters[i].setTextColor(getColor(i == filter ? R.color.accent : R.color.text));
        final String kind = KINDS[filter];
        new Thread(() -> {
            final List<Store.Session> shown = Store.sessions(this, kind, 500);
            runOnUiThread(() -> {
                list.removeAllViews();
                if (shown.isEmpty()) list.addView(Ui.note(this, getString(R.string.no_sessions)));
                for (Store.Session s : shown) {
                    View v = item(this, s);
                    v.setOnLongClickListener(x -> {
                        Ui.confirm(this, getString(R.string.delete_confirm), getString(R.string.delete), () -> new Thread(() -> {
                            Store.DeleteResult result = Store.deleteSession(this, s.id);
                            runOnUiThread(() -> {
                                if (result == Store.DeleteResult.ACTIVE)
                                    Ui.message(this, getString(R.string.delete), getString(R.string.data_delete_recording));
                                else load();
                            });
                        }).start());
                        return true;
                    });
                    list.addView(v);
                }
            });
        }).start();
    }

    static String kindName(Context c, String kind) {
        switch (kind) {
            case Store.WIFI: return c.getString(R.string.kind_wifi);
            case Store.CELL1: return c.getString(R.string.sim_n, 1);
            case Store.CELL2: return c.getString(R.string.sim_n, 2);
            case Store.OBSERVE: return c.getString(R.string.kind_observe);
            case Store.DIAGNOSE: return c.getString(R.string.kind_diagnose);
            case Store.SPEED: return c.getString(R.string.kind_speed);
            default: return kind;
        }
    }

    /** One clickable row; opens the session. */
    static View item(Context c, Store.Session s) {
        String name = s.title != null && !s.title.isEmpty() ? s.title : kindName(c, s.kind);
        long secs = s.ended > 0 ? (s.ended - s.started) / 1000 : -1;
        String line = Fmt.dateTime(s.started) + app.wifianalyzer.data.Lang.fw(c, "　") + kindName(c, s.kind)
                + (secs > 0 ? app.wifianalyzer.data.Lang.fw(c, "　") + Fmt.clock(secs) : s.ended == 0 ? app.wifianalyzer.data.Lang.fw(c, "　") + c.getString(R.string.in_progress) : "");
        LinearLayout box = Ui.column(c);
        box.setPadding(Ui.dp(c, 6), Ui.dp(c, 8), Ui.dp(c, 6), Ui.dp(c, 8));
        TextView t = Ui.body(c, name);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        box.addView(t);
        box.addView(Ui.note(c, line));
        box.setClickable(true);
        box.setFocusable(true);
        box.setBackgroundResource(android.R.drawable.list_selector_background);
        box.setContentDescription(name + app.wifianalyzer.data.Lang.fw(c, "，") + line);
        box.setOnClickListener(v -> c.startActivity(new Intent(c, SessionActivity.class).putExtra(SessionActivity.ID, s.id)));
        return box;
    }
}
