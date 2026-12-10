package app.wifianalyzer.ui;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.wifianalyzer.R;
import app.wifianalyzer.core.CellMath;
import app.wifianalyzer.core.Idw;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.service.RecordService;
import app.wifianalyzer.ui.view.HeatmapView;
import java.util.ArrayList;
import java.util.List;

/**
 * Floor plan of a survey. While recording, a tap on the plan marks the current spot with the
 * reading of the last few seconds; afterwards the heat map shows the interpolated coverage.
 */
public class FloorPlanActivity extends BaseActivity {
    public static final String SESSION = "session", LIVE = "live";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private HeatmapView map;
    private TextView info;
    private long session;
    private boolean live;
    private Store.Session s;
    private Bitmap planImage;
    private final List<Store.WifiRow> points = new ArrayList<>();
    private TextView scaleText;
    private CheckBox zonesBox;
    /** While setting the scale: the first point picked, then null again. */
    private float[] ruler;
    private boolean measuring;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (measuring) {
                // Keep the scale instructions on screen.
            } else if (live && RecordService.running && RecordService.session == session) {
                int v = RecordService.recentAverage(5);
                info.setText(getString(R.string.plan_live, v <= -127 ? "-" : String.valueOf(v),
                        v <= -127 ? "" : Texts.level(FloorPlanActivity.this, CellMath.rssiLevel(v))));
            } else if (live) {
                live = false;
                info.setText(R.string.plan_review);
            }
            ui.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        session = getIntent().getLongExtra(SESSION, -1);
        live = getIntent().getBooleanExtra(LIVE, false);
        LinearLayout page = Ui.page(this);
        info = Ui.body(this, getString(live ? R.string.plan_tap : R.string.plan_review));
        page.addView(info);
        map = new HeatmapView(this);
        page.addView(map, Ui.match(-2));
        CheckBox heat = new CheckBox(this);
        heat.setText(R.string.plan_heat);
        heat.setTextColor(getColor(R.color.text));
        heat.setChecked(true);
        heat.setOnCheckedChangeListener((v, on) -> map.heat(on));
        page.addView(heat);
        page.addView(Ui.note(this, getString(R.string.pdf_heatmap_note)));
        page.addView(Ui.note(this, getString(R.string.pdf_scale)));
        zonesBox = new CheckBox(this);
        zonesBox.setText(R.string.plan_zones);
        zonesBox.setTextColor(getColor(R.color.text));
        zonesBox.setChecked(!live);
        zonesBox.setOnCheckedChangeListener((v, on) -> redraw());
        page.addView(zonesBox);
        scaleText = Ui.note(this, "");
        page.addView(scaleText);
        page.addView(Ui.button(this, getString(R.string.scale_set), v -> {
            measuring = true;
            ruler = null;
            map.ruler(null);
            info.setText(R.string.scale_tap_first);
        }));
        map.onTap(this::tap);
        content(getString(R.string.floor_plan), true, Ui.scroll(page));
        load();
    }

    private void load() {
        new Thread(() -> {
            Store.Session x = Store.session(this, session);
            if (x == null) { runOnUiThread(this::finish); return; }
            Bitmap plan = Plans.load(this, x.plan);
            List<Store.WifiRow> rows = Store.wifiRows(this, session);
            runOnUiThread(() -> {
                s = x;
                planImage = plan;
                if (plan == null) info.setText(R.string.plan_missing);
                map.plan(plan);
                map.scale(x.scale);
                showScale();
                points.clear();
                for (Store.WifiRow r : rows) if (r.mark != null && r.x >= 0) points.add(r);
                redraw();
            });
        }).start();
    }

    private void redraw() {
        if (s == null) return;
        List<String> names = new ArrayList<>();
        List<Idw.Point> pts = Surveys.points(s, points, names);
        map.points(pts, names);
        map.zones(zonesBox.isChecked() ? Surveys.zones(Surveys.grid(pts, planImage, s.scale)) : new ArrayList<>());
    }

    private void showScale() {
        String t = s.scale > 0 ? getString(R.string.scale_is, app.wifianalyzer.core.Fmt.one(s.scale),
                app.wifianalyzer.core.Fmt.one(s.scale / Surveys.aspect(planImage))) : getString(R.string.scale_none);
        if (s.offset != 0) t += "\n" + getString(R.string.calib_in_survey, (s.offset > 0 ? "+" : "") + s.offset);
        scaleText.setText(t);
    }

    /** Two taps, then the real distance between them. */
    private void measure(double x, double y) {
        if (ruler == null) {
            ruler = new float[]{(float) x, (float) y};
            map.ruler(ruler);
            info.setText(R.string.scale_tap_second);
            return;
        }
        final float[] both = {ruler[0], ruler[1], (float) x, (float) y};
        map.ruler(both);
        measuring = false;
        ruler = null;
        Ui.input(this, getString(R.string.scale_distance), getString(R.string.scale_distance_hint), null, Ui.DECIMAL, t -> {
            double metres;
            try { metres = Double.parseDouble(t.replace(',', '.')); } catch (NumberFormatException e) { metres = 0; }
            double width = app.wifianalyzer.core.Coverage.widthFromTwoPoints(both[0], both[1], both[2], both[3],
                    Surveys.aspect(planImage), metres);
            map.ruler(null);
            info.setText(live ? R.string.plan_tap : R.string.plan_review);
            if (width <= 0 || width > 2000) { Ui.message(this, getString(R.string.scale_set), getString(R.string.scale_bad)); return; }
            s.scale = width;
            map.scale(width);
            showScale();
            redraw();
            final long id = s.id;
            new Thread(() -> Store.setScale(this, id, width)).start();
        });
    }

    private void tap(double x, double y) {
        if (s == null) return;
        if (measuring) { measure(x, y); return; }
        if (live && RecordService.running && RecordService.session == session) {
            final RecordService.MarkSnapshot point = RecordService.captureMark(this, session);
            if (point == null || point.wifi == null) return;
            final int value = point.wifi.rssi;
            Ui.input(this, getString(R.string.mark_title, value), getString(R.string.mark_hint), null, false, label -> {
                String name = label.isEmpty() ? getString(R.string.mark_point_n, points.size() + 1) : label;
                RecordService.saveMark(this, point, name, x, y, (row, ok) -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!ok) {
                        Ui.message(this, getString(R.string.mark_point), getString(R.string.data_mark_not_saved));
                        return;
                    }
                    points.add(row);
                    redraw();
                });
            });
            return;
        }
        // Review: show the nearest point, offer to delete it.
        Store.WifiRow best = null;
        double bd = 0.06 * 0.06;
        for (Store.WifiRow r : points) {
            double d = (r.x - x) * (r.x - x) + (r.y - y) * (r.y - y);
            if (d < bd) { bd = d; best = r; }
        }
        if (best == null) return;
        final Store.WifiRow hit = best;
        Ui.confirm(this, hit.mark + app.wifianalyzer.data.Lang.fw(this, "　") + s.adjust(hit.rssi) + " dBm\n" + hit.bssid, getString(R.string.delete_point), () -> new Thread(() -> {
            int removed;
            try { removed = Store.deleteMarkById(this, session, hit.id); } catch (RuntimeException e) { removed = 0; }
            final boolean deleted = removed > 0;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (deleted) { points.remove(hit); redraw(); }
                else {
                    load();
                    Ui.message(this, getString(R.string.delete_point), getString(R.string.data_mark_delete_failed));
                }
            });
        }).start());
    }

    @Override protected void onResume() {
        super.onResume();
        ui.post(tick);
    }

    @Override protected void onPause() {
        ui.removeCallbacks(tick);
        super.onPause();
    }
}
