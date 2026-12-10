package app.wifianalyzer.ui;

import android.Manifest;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.wifianalyzer.R;
import app.wifianalyzer.core.CellMath;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.core.Roaming;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.service.RecordService;
import app.wifianalyzer.ui.view.LineChart;
import java.util.ArrayList;
import java.util.List;

/** Site survey: record while walking, mark rooms (optionally on a floor plan), then report. */
final class SurveyPage extends Page {
    private EditText site, floor;
    private TextView planText, big, stats, roams;
    private Button record, mark, planButton;
    private LineChart chart;
    private LinearLayout recent;
    private String plan;
    /** Plan width in metres carried over from the survey being re-measured, and that survey's id. */
    private double scale;
    private long before;

    SurveyPage(MainActivity a) { super(a); }

    @Override View build() {
        LinearLayout page = Ui.page(a);
        LinearLayout setup = Ui.card(page, a.getString(R.string.survey_setup));
        site = new EditText(a);
        site.setHint(R.string.site_hint);
        site.setSingleLine(true);
        site.setInputType(InputType.TYPE_CLASS_TEXT);
        site.setText(app.wifianalyzer.data.Prefs.get(a).getString("lastSite", ""));
        setup.addView(site);
        floor = new EditText(a);
        floor.setHint(R.string.floor_hint);
        floor.setSingleLine(true);
        floor.setInputType(InputType.TYPE_CLASS_TEXT);
        setup.addView(floor);
        planText = Ui.note(a, a.getString(R.string.plan_none));
        setup.addView(planText);
        planButton = Ui.button(a, a.getString(R.string.plan_pick), v -> pickPlan());
        setup.addView(planButton);
        setup.addView(Ui.note(a, a.getString(R.string.survey_how)));

        LinearLayout live = Ui.card(page, a.getString(R.string.survey_live));
        big = Ui.big(a);
        big.setText("-- dBm");
        live.addView(big);
        stats = Ui.note(a, "");
        live.addView(stats);
        chart = new LineChart(a).scale(-100, -20, 20).window(300).emptyText(a.getString(R.string.not_recording));
        live.addView(chart, Ui.match(Ui.dp(a, 150)));
        record = Ui.primary(a, a.getString(R.string.record_start), v -> toggle());
        mark = Ui.button(a, a.getString(R.string.mark_point), v -> mark());
        live.addView(Ui.pair(a, record, mark));
        roams = Ui.note(a, "");
        live.addView(roams);

        LinearLayout list = Ui.card(page, a.getString(R.string.survey_recent));
        recent = Ui.column(a);
        list.addView(recent);
        list.addView(Ui.button(a, a.getString(R.string.open_history), v -> a.startActivity(new Intent(a, HistoryActivity.class))));
        return Ui.scroll(page);
    }

    @Override void shown() {
        loadRecent();
        tick();
    }

    @Override void tick() {
        boolean on = RecordService.running && Store.WIFI.equals(RecordService.kind);
        record.setText(on ? R.string.record_stop : R.string.record_start);
        mark.setEnabled(on);
        site.setEnabled(!on);
        floor.setEnabled(!on);
        planButton.setEnabled(!on);
        int rssi = on ? RecordService.lastRssi : app.wifianalyzer.net.NetInfo.conn(a).rssi;
        big.setText(rssi <= -127 ? a.getString(R.string.not_connected) : rssi + " dBm  " + Texts.level(a, CellMath.rssiLevel(rssi)));
        big.setTextColor(rssi <= -127 ? a.getColor(R.color.text2) : Ui.levelColor(a, CellMath.rssiLevel(rssi)));
        if (on) {
            List<Integer> copy;
            synchronized (RecordService.class) { copy = new ArrayList<>(RecordService.recent); }
            chart.set(copy, -127);
            stats.setText(a.getString(R.string.survey_stats, Fmt.clock((System.currentTimeMillis() - RecordService.started) / 1000),
                    RecordService.count == 0 ? "-" : String.valueOf(RecordService.min), String.valueOf(RecordService.average()),
                    RecordService.count == 0 ? "-" : String.valueOf(RecordService.max)));
            StringBuilder b = new StringBuilder();
            synchronized (RecordService.class) {
                for (Roaming.Event e : RecordService.roams)
                    b.append(Texts.roam(a, e)).append('\n');
            }
            roams.setText(b.length() == 0 ? a.getString(R.string.no_roams) : a.getString(R.string.roams_title) + "\n" + b);
        } else {
            stats.setText(R.string.survey_idle);
            roams.setText("");
        }
    }

    private void pickPlan() {
        a.openDocument(new String[]{"image/*", "application/pdf"}, "survey.plan", null);
    }

    void planPicked(android.net.Uri uri) {
        view();
        new Thread(() -> {
            if (!Plans.isPdf(a, uri)) {
                String name = Plans.store(a, uri);
                a.runOnUiThread(() -> planChosen(name));
                return;
            }
            int pages = Plans.pdfPages(a, uri);
            a.runOnUiThread(() -> {
                if (!Ui.canShow(a)) return;
                if (pages <= 1) storePdf(uri, 0);
                else Ui.input(a, a.getString(R.string.plan_pdf_page, pages), "1", "1", true, t -> {
                    int n;
                    try { n = Integer.parseInt(t); } catch (NumberFormatException e) { n = 1; }
                    storePdf(uri, Math.max(1, Math.min(pages, n)) - 1);
                });
            });
        }).start();
    }

    android.os.Bundle saveState() {
        if (site == null) return null;
        android.os.Bundle saved = new android.os.Bundle();
        saved.putString("site", site.getText().toString());
        saved.putString("floor", floor.getText().toString());
        saved.putString("plan", plan);
        saved.putDouble("scale", scale);
        saved.putLong("before", before);
        return saved;
    }

    void restoreState(android.os.Bundle saved) {
        if (saved == null) return;
        view();
        site.setText(saved.getString("site", ""));
        floor.setText(saved.getString("floor", ""));
        plan = saved.getString("plan");
        scale = saved.getDouble("scale");
        before = saved.getLong("before");
        planText.setText(plan == null ? R.string.plan_none : R.string.plan_set);
    }

    private void storePdf(android.net.Uri uri, int page) {
        new Thread(() -> {
            String name = Plans.storePdf(a, uri, page);
            a.runOnUiThread(() -> planChosen(name));
        }).start();
    }

    private void planChosen(String name) {
        if (a.isFinishing() || a.isDestroyed()) return;
        if (name == null) { Ui.message(a, a.getString(R.string.plan_pick), a.getString(R.string.plan_bad)); return; }
        plan = name;
        scale = 0;
        before = 0;
        planText.setText(R.string.plan_set);
    }

    /** Prepares a second survey of the same floor after changes, on the same plan, for the before/after report. */
    void remeasure(Store.Session s) {
        if (RecordService.running) return;
        plan = s.plan;
        scale = s.scale;
        before = s.id;
        String area = PdfReport.area(s, 0, "");
        site.setText(s.site == null ? "" : s.site);
        floor.setText(area.isEmpty() ? a.getString(R.string.after_suffix) : area + " " + a.getString(R.string.after_suffix));
        planText.setText(a.getString(R.string.remeasure_set, s.title == null ? "" : s.title));
    }

    private void toggle() {
        if (RecordService.running) {
            RecordService.stop(a);
            a.getWindow().getDecorView().postDelayed(this::loadRecent, 800);
            return;
        }
        List<String> need = new ArrayList<>();
        need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS);
        String name = site.getText().toString().trim(), area = floor.getText().toString().trim();
        Bundle args = new Bundle();
        args.putString("site", name);
        args.putString("title", area.isEmpty() ? name : name.isEmpty() ? area : name + " " + area);
        args.putString("plan", plan);
        args.putDouble("scale", scale);
        args.putLong("before", before);
        a.ask(need.toArray(new String[0]), R.string.why_record, "survey.record", args);
    }

    void permissionsComplete(Bundle args) {
        if (!a.has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            Ui.message(a, a.getString(R.string.permission_title), a.getString(R.string.why_record));
            return;
        }
        if (RecordService.running) return;
        String name = args.getString("site", ""), title = args.getString("title", "");
        app.wifianalyzer.data.Prefs.get(a).edit().putString("lastSite", name).apply();
        RecordService.start(a, Store.WIFI, title.isEmpty() ? null : title, name.isEmpty() ? null : name,
                args.getString("plan"), -1, args.getDouble("scale"), args.getLong("before"));
        floor.setText("");
        before = 0;
        a.getWindow().getDecorView().postDelayed(this::tick, 500);
    }

    private void mark() {
        if (!RecordService.running) return;
        if (plan != null) {
            a.startActivity(new Intent(a, FloorPlanActivity.class).putExtra(FloorPlanActivity.SESSION, RecordService.session)
                    .putExtra(FloorPlanActivity.LIVE, true));
            return;
        }
        RecordService.MarkSnapshot snapshot = RecordService.captureMark(a, RecordService.session);
        if (snapshot == null) return;
        Ui.input(a, a.getString(R.string.mark_title, snapshot.wifi.rssi), a.getString(R.string.mark_hint), null, false,
                label -> RecordService.saveMark(a, snapshot,
                        label.isEmpty() ? a.getString(R.string.mark_default) : label, -1, -1, (row, ok) -> {
                            if (!ok && !a.isDestroyed())
                                Ui.message(a, a.getString(R.string.mark_point), a.getString(R.string.save_failed));
                        }));
    }

    private void loadRecent() {
        new Thread(() -> {
            List<Store.Session> list = Store.sessions(a, Store.WIFI, 5);
            a.runOnUiThread(() -> {
                recent.removeAllViews();
                if (list.isEmpty()) recent.addView(Ui.note(a, a.getString(R.string.no_sessions)));
                for (Store.Session s : list) recent.addView(HistoryActivity.item(a, s));
            });
        }).start();
    }
}
