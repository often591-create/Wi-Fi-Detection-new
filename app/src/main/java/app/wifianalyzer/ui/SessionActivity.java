package app.wifianalyzer.ui;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.wifianalyzer.R;
import app.wifianalyzer.core.CellMath;
import app.wifianalyzer.core.Csv;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.core.Roaming;
import app.wifianalyzer.core.WifiMath;
import app.wifianalyzer.data.Json;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.ui.view.LineChart;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/** One saved session: statistics, chart, marks, roaming, and export to CSV / PDF / text. */
public class SessionActivity extends BaseActivity {
    public static final String ID = "id";
    private Store.Session s;
    private List<Store.WifiRow> wifi = new ArrayList<>();
    private List<Store.CellRow> cell = new ArrayList<>();
    private LinearLayout page;
    private LineChart chart;
    private String summaryText = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        page = Ui.page(this);
        content(getString(R.string.session), true, Ui.scroll(page));
    }

    @Override protected void onResume() {
        super.onResume();
        load();
    }

    private void load() {
        final long id = getIntent().getLongExtra(ID, -1);
        new Thread(() -> {
            Store.Session x = Store.session(this, id);
            List<Store.WifiRow> w = x == null ? new ArrayList<>() : Store.wifiRows(this, id);
            List<Store.CellRow> k = x == null ? new ArrayList<>() : Store.cellRows(this, id);
            List<Store.Session> same = new ArrayList<>();
            if (x != null && Store.WIFI.equals(x.kind) && x.site != null && !x.site.trim().isEmpty())
                for (Store.Session y : Store.sessions(this, Store.WIFI, 500))
                    if (x.site.trim().equals(y.site == null ? "" : y.site.trim())) same.add(0, y);
            // A floor measured again after changes counts once in the project report: with its newest survey.
            List<Long> replaced = new ArrayList<>();
            for (Store.Session y : same) if (y.before > 0) replaced.add(y.before);
            for (int j = same.size() - 1; j >= 0; j--) if (replaced.contains(same.get(j).id)) same.remove(j);
            Store.Session earlier = null, later = null;
            if (x != null && Store.WIFI.equals(x.kind)) {
                if (x.before > 0) { earlier = Store.session(this, x.before); later = x; }
                else { later = Store.after(this, x.id); if (later != null) earlier = x; }
            }
            final Store.Session pb = earlier, pa = later;
            runOnUiThread(() -> {
                if (x == null) { finish(); return; }
                s = x;
                project = same;
                pairBefore = pb != null && pa != null ? pb : null;
                pairAfter = pb != null && pa != null ? pa : null;
                wifi = w;
                cell = k;
                render();
            });
        }).start();
    }

    private void render() {
        page.removeAllViews();
        String name = s.title != null && !s.title.isEmpty() ? s.title : HistoryActivity.kindName(this, s.kind);
        LinearLayout head = Ui.card(page, name);
        long secs = s.ended > 0 ? (s.ended - s.started) / 1000 : 0;
        head.addView(Ui.note(this, HistoryActivity.kindName(this, s.kind) + app.wifianalyzer.data.Lang.fw(this, "　") + Fmt.dateTime(s.started)
                + (secs > 0 ? app.wifianalyzer.data.Lang.fw(this, "　") + Fmt.clock(secs) : "")));
        head.addView(Ui.button(this, getString(R.string.rename), v -> Ui.input(this, getString(R.string.rename), "", s.title, false,
                t -> new Thread(() -> {
                    Store.update(this, s.id, "title", t);
                    runOnUiThread(this::load);
                }).start())));
        if (s.kind.equals(Store.WIFI))
            head.addView(Ui.button(this, getString(R.string.edit_site), v -> Ui.input(this, getString(R.string.edit_site), "", s.site,
                    false, t -> new Thread(() -> {
                        Store.update(this, s.id, "site", t);
                        runOnUiThread(this::load);
                    }).start())));
        if (s.kind.equals(Store.WIFI) && (s.device != null || s.offset != 0))
            head.addView(Ui.note(this, (s.device == null ? "" : s.device)
                    + (s.offset != 0 ? app.wifianalyzer.data.Lang.fw(this, "　") + getString(R.string.calib_in_survey, (s.offset > 0 ? "+" : "") + s.offset) : "")));
        if (s.kind.equals(Store.WIFI) && s.before > 0) head.addView(Ui.note(this, getString(R.string.is_remeasure)));
        if (s.kind.equals(Store.WIFI)) renderWifi();
        else if (s.kind.startsWith("cell")) renderCell();
        else renderText();
        LinearLayout actions = Ui.card(page, getString(R.string.actions));
        if (s.kind.equals(Store.WIFI) || s.kind.startsWith("cell")) {
            actions.addView(Ui.button(this, getString(R.string.export_csv), v -> exportCsv()));
            actions.addView(Ui.note(this, getString(R.string.csv_text_note)));
        }
        if (s.kind.equals(Store.WIFI)) {
            actions.addView(Ui.primary(this, getString(R.string.pdf_report), v -> exportPdf()));
            if (project.size() > 1)
                actions.addView(Ui.primary(this, getString(R.string.project_report, project.size()), v -> exportProject()));
            if (pairBefore != null)
                actions.addView(Ui.primary(this, getString(R.string.compare_report), v -> exportCompare()));
            if (s.plan != null && s.ended > 0)
                actions.addView(Ui.button(this, getString(R.string.remeasure), v -> {
                    startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_REMEASURE, s.id)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                    finish();
                }));
            actions.addView(Ui.button(this, getString(R.string.floor_plan), v -> startActivity(new Intent(this, FloorPlanActivity.class)
                    .putExtra(FloorPlanActivity.SESSION, s.id))));
        }
        actions.addView(Ui.button(this, getString(R.string.share_summary), v -> Share.text(this, summaryText, names())));
        actions.addView(Ui.button(this, getString(R.string.delete), v -> Ui.confirm(this, getString(R.string.delete_confirm),
                getString(R.string.delete), () -> new Thread(() -> {
                    Store.DeleteResult result = Store.deleteSession(this, s.id);
                    runOnUiThread(() -> {
                        if (result == Store.DeleteResult.ACTIVE)
                            Ui.message(this, getString(R.string.delete), getString(R.string.data_delete_recording));
                        else finish();
                    });
                }).start())));
    }

    private List<String> names() {
        List<String> n = new ArrayList<>();
        for (Store.WifiRow r : wifi) if (!r.ssid.isEmpty() && !n.contains(r.ssid)) n.add(r.ssid);
        return n;
    }

    private void renderWifi() {
        int n = 0, lo = 0, hi = -127, weak = 0;
        long sum = 0;
        List<Integer> values = new ArrayList<>();
        List<Store.WifiRow> marks = new ArrayList<>();
        Roaming roaming = new Roaming();
        for (Store.WifiRow r : wifi) {
            if (r.mark != null) { marks.add(r); continue; }
            int v = s.adjust(r.rssi);
            values.add(v);
            roaming.offer(r.t, r.rssi > -127 ? r.bssid : null, v);
            if (r.rssi <= -127) continue;
            if (n == 0) { lo = hi = v; }
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
            sum += v;
            n++;
            if (v <= -72) weak++;
        }
        LinearLayout st = Ui.card(page, getString(R.string.stats));
        summaryText = n == 0 ? Texts.surveyNoSamples(this, marks)
                : getString(R.string.pdf_summary, n, lo, Math.round(sum / (double) n), hi, Math.round(weak * 100.0 / n), marks.size(),
                roaming.events().size());
        st.addView(Ui.body(this, summaryText));
        chart = new LineChart(this).scale(-100, -20, 20).emptyText(getString(R.string.pdf_no_continuous_samples));
        chart.set(values, -127);
        st.addView(chart, Ui.match(Ui.dp(this, 170)));
        if (!marks.isEmpty()) {
            LinearLayout mk = Ui.card(page, getString(R.string.points));
            StringBuilder b = new StringBuilder();
            for (Store.WifiRow m : marks) {
                int mv = s.adjust(m.rssi);
                int level = CellMath.rssiLevel(mv);
                TextView t = Ui.body(this, m.mark + app.wifianalyzer.data.Lang.fw(this, "　") + (m.rssi <= -127 ? "-" : mv + app.wifianalyzer.data.Lang.fw(this, " dBm　") + Texts.level(this, level))
                        + (m.freq > 0 ? app.wifianalyzer.data.Lang.fw(this, "　ch ") + WifiMath.channel(m.freq) : ""));
                t.setTextColor(Ui.levelColor(this, level));
                mk.addView(t);
                b.append(m.mark).append(" ").append(mv).append(" dBm ").append(Texts.level(this, level)).append('\n');
            }
            summaryText += "\n\n" + getString(R.string.points) + "\n" + b;
        }
        if (!roaming.events().isEmpty()) {
            StringBuilder b = new StringBuilder();
            for (Roaming.Event e : roaming.events())
                b.append(Texts.roam(this, e)).append('\n');
            Ui.card(page, getString(R.string.roams_title)).addView(Ui.body(this, b.toString().trim()));
            summaryText += "\n" + getString(R.string.roams_title) + "\n" + b;
        }
    }

    private void renderCell() {
        List<Integer> values = new ArrayList<>();
        int n = 0, lo = 0, hi = -200, pciChanges = 0, lastPci = -2;
        long sum = 0;
        for (Store.CellRow r : cell) {
            if (r.mark != null) continue;
            boolean has = r.rsrp != Integer.MAX_VALUE;
            values.add(has ? r.rsrp : -999);
            if (r.pci >= 0 && lastPci != -2 && r.pci != lastPci) pciChanges++;
            if (r.pci >= 0) lastPci = r.pci;
            if (!has) continue;
            if (n == 0) { lo = hi = r.rsrp; }
            lo = Math.min(lo, r.rsrp);
            hi = Math.max(hi, r.rsrp);
            sum += r.rsrp;
            n++;
        }
        summaryText = n == 0 ? getString(R.string.pdf_no_samples)
                : getString(R.string.cell_summary, n, lo, Math.round(sum / (double) n), hi, pciChanges);
        LinearLayout st = Ui.card(page, getString(R.string.stats));
        st.addView(Ui.body(this, summaryText));
        chart = new LineChart(this).scale(-140, -60, 20).emptyText(getString(R.string.pdf_no_samples));
        chart.set(values, -998);
        st.addView(chart, Ui.match(Ui.dp(this, 170)));
    }

    private void renderText() {
        JSONObject o = Json.parse(s.summary);
        if (s.kind.equals(Store.OBSERVE)) summaryText = Texts.observeReport(this, s.summary);
        else if (o != null) summaryText = o.optString("text", s.summary);
        else summaryText = s.summary == null ? "" : s.summary;
        TextView t = Ui.body(this, summaryText);
        t.setTextIsSelectable(true);
        Ui.card(page, getString(R.string.report)).addView(t);
    }

    private void exportCsv() {
        Store.Session session = s;
        List<Store.WifiRow> wifiSnapshot = new ArrayList<>(wifi);
        List<Store.CellRow> cellSnapshot = new ArrayList<>(cell);
        android.content.Context context = getApplicationContext();
        DocumentExport.prepare(this, "text/csv", session.kind + "-" + Fmt.fileStamp(session.started) + ".csv",
                R.string.export_csv, uri -> writeCsv(context, uri, session.kind, wifiSnapshot, cellSnapshot));
    }

    /** Streams rows on the export worker; large histories never build a second full CSV in memory or on the UI thread. */
    static boolean writeCsv(android.content.Context context, android.net.Uri uri, String kind,
                            List<Store.WifiRow> wifi, List<Store.CellRow> cell) {
        try (java.io.OutputStream stream = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (stream == null) return false;
            try (java.io.BufferedWriter out = new java.io.BufferedWriter(new java.io.OutputStreamWriter(stream,
                    java.nio.charset.StandardCharsets.UTF_8))) {
                out.write('\ufeff');
                if (Store.WIFI.equals(kind)) {
                    out.write(Csv.line("time", "rssi_dbm", "link_mbps", "freq_mhz", "channel", "bssid", "ssid", "mark", "plan_x", "plan_y"));
                    for (Store.WifiRow r : wifi)
                        out.write(Csv.line(Fmt.iso(r.t), r.rssi <= -127 ? "" : r.rssi, r.link < 0 ? "" : r.link, r.freq <= 0 ? "" : r.freq,
                                r.freq <= 0 ? "" : WifiMath.channel(r.freq), Csv.spreadsheetText(r.bssid), Csv.spreadsheetText(r.ssid),
                                Csv.spreadsheetText(r.mark),
                                r.x < 0 ? "" : String.format(Locale.US, "%.4f", r.x), r.y < 0 ? "" : String.format(Locale.US, "%.4f", r.y)));
                } else {
                    out.write(Csv.line("time", "type", "rsrp", "rsrq", "sinr", "pci", "channel", "band", "cell", "tac_lac", "plmn", "lat", "lon", "mark"));
                    for (Store.CellRow r : cell)
                        out.write(Csv.line(Fmt.iso(r.t), Csv.spreadsheetText(r.type), r.rsrp == Integer.MAX_VALUE ? "" : r.rsrp,
                                r.rsrq == Integer.MAX_VALUE ? "" : r.rsrq, Double.isNaN(r.sinr) ? "" : Fmt.one(r.sinr),
                                r.pci < 0 ? "" : r.pci, r.channel < 0 ? "" : r.channel, Csv.spreadsheetText(r.band),
                                Csv.spreadsheetText(r.cell), r.area < 0 ? "" : r.area, Csv.spreadsheetText(r.plmn),
                                Double.isNaN(r.lat) ? "" : String.format(Locale.US, "%.6f", r.lat),
                                Double.isNaN(r.lon) ? "" : String.format(Locale.US, "%.6f", r.lon), Csv.spreadsheetText(r.mark)));
                }
            }
            return true;
        } catch (java.io.IOException | RuntimeException e) { return false; }
    }

    private Bitmap chartBitmap() {
        if (chart == null || chart.getWidth() == 0) return null;
        Bitmap b = Bitmap.createBitmap(chart.getWidth(), chart.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(getColor(R.color.surface));
        chart.draw(c);
        return b;
    }

    /** Survey sessions with the same project name, oldest first. */
    private List<Store.Session> project = new ArrayList<>();
    /** This survey and the one it re-measures (or that re-measures it), both null when there is none. */
    private Store.Session pairBefore, pairAfter;

    private void exportCompare() {
        final Store.Session b = pairBefore, a = pairAfter;
        String name = (a.site == null || a.site.trim().isEmpty() ? "survey" : a.site.trim()).replaceAll("[\\\\/:*?\"<>|]", "_");
        DocumentExport.prepare(this, "application/pdf", name + "-before-after-" + Fmt.fileStamp(a.started) + ".pdf",
                R.string.compare_report, uri -> PdfReport.writeCompare(this, b, Store.wifiRows(this, b.id), a,
                        Store.wifiRows(this, a.id), uri));
    }

    private void exportProject() {
        final List<Store.Session> list = new ArrayList<>(project);
        DocumentExport.prepare(this, "application/pdf", "survey-" + s.site.trim().replaceAll("[\\\\/:*?\"<>|]", "_") + "-"
                + Fmt.fileStamp(System.currentTimeMillis()) + ".pdf", R.string.pdf_report, uri -> {
            List<List<Store.WifiRow>> rows = new ArrayList<>();
            for (Store.Session x : list) rows.add(Store.wifiRows(this, x.id));
            return PdfReport.write(this, list, rows, null, uri);
        });
    }

    private void exportPdf() {
        final Bitmap image = chartBitmap();
        Store.Session session = s;
        List<Store.WifiRow> rows = new ArrayList<>(wifi);
        DocumentExport.prepare(this, "application/pdf", "survey-" + Fmt.fileStamp(session.started) + ".pdf",
                R.string.pdf_report, uri -> {
                    try { return PdfReport.write(this, session, rows, image, uri); }
                    finally { if (image != null) image.recycle(); }
                });
    }
}
