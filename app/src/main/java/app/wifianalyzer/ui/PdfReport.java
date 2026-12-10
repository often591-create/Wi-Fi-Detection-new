package app.wifianalyzer.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Build;
import android.text.StaticLayout;
import android.text.TextPaint;
import app.wifianalyzer.BuildConfig;
import app.wifianalyzer.R;
import app.wifianalyzer.core.CellMath;
import app.wifianalyzer.core.Coverage;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.core.Idw;
import app.wifianalyzer.core.Roaming;
import app.wifianalyzer.core.WifiMath;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.ui.view.HeatmapView;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** A4 site-survey report: summary, points table with ratings, heat map, roaming, recommendations. */
final class PdfReport {
    private static final int W = 595, H = 842, M = 40;
    private final Context c;
    private final PdfDocument doc = new PdfDocument();
    private PdfDocument.Page page;
    private Canvas canvas;
    private float y;
    private int number;
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);

    private PdfReport(Context c) {
        this.c = c;
        text.setColor(0xff1b2128);
        line.setColor(0xffd5dbe1);
        line.setStrokeWidth(0.7f);
    }

    private void newPage() {
        if (page != null) doc.finishPage(page);
        number++;
        page = doc.startPage(new PdfDocument.PageInfo.Builder(W, H, number).create());
        canvas = page.getCanvas();
        y = M;
        text.setTextSize(8);
        text.setColor(0xff8a949e);
        canvas.drawText(c.getString(R.string.pdf_footer, BuildConfig.VERSION_NAME, number), M, H - 20, text);
        text.setColor(0xff1b2128);
    }

    private void need(float h) { if (y + h > H - M) newPage(); }

    /** Wrapped paragraph. */
    private void para(String s, float size, boolean bold) {
        text.setTextSize(size);
        text.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        StaticLayout l = layout(s, W - 2 * M);
        // A section heading keeps at least a few lines of its section on the same page.
        need(l.getHeight() + 4 + (bold && size >= 13 ? 60 : 0));
        canvas.save();
        canvas.translate(M, y);
        l.draw(canvas);
        canvas.restore();
        y += l.getHeight() + 4;
    }

    private StaticLayout layout(String s, int width) {
        return StaticLayout.Builder.obtain(s, 0, s.length(), text, width).setLineSpacing(0, 1.15f).build();
    }

    private void gap(float h) { y += h; }

    private void image(Bitmap b, float maxHeight) {
        float w = W - 2 * M, h = w * b.getHeight() / b.getWidth();
        if (h > maxHeight) { w = w * maxHeight / h; h = maxHeight; }
        need(h + 6);
        canvas.drawBitmap(b, null, new RectF(M, y, M + w, y + h), new Paint(Paint.FILTER_BITMAP_FLAG));
        y += h + 6;
    }

    private void table(String[] head, List<String[]> rows, float[] cols, List<Integer> colors) { table(head, rows, cols, colors, 1); }

    /** {@code colors} (one per row) tint column {@code colorCol}. */
    private void table(String[] head, List<String[]> rows, float[] cols, List<Integer> colors, int colorCol) {
        float rowH = 15;
        text.setTextSize(8.5f);
        need(rowH * 2);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        float x = M;
        for (int i = 0; i < head.length; i++) { canvas.drawText(head[i], x, y + 10, text); x += cols[i]; }
        y += rowH;
        canvas.drawLine(M, y - 3, W - M, y - 3, line);
        text.setTypeface(Typeface.DEFAULT);
        for (int r = 0; r < rows.size(); r++) {
            need(rowH);
            x = M;
            String[] row = rows.get(r);
            for (int i = 0; i < row.length; i++) {
                text.setColor(i == colorCol && colors != null ? colors.get(r) : 0xff1b2128);
                String s = row[i];
                while (s.length() > 1 && text.measureText(s) > cols[i] - 4) s = s.substring(0, s.length() - 1);
                canvas.drawText(s, x, y + 10, text);
                x += cols[i];
            }
            text.setColor(0xff1b2128);
            y += rowH;
        }
        gap(6);
    }

    private static int pdfColor(int level) {
        return level <= 1 ? 0xff1e8e4e : level == 2 ? 0xff0b72b9 : level == 3 ? 0xffb7791f : 0xffc53030;
    }

    /** Writes the survey report for a Wi-Fi session. */
    static boolean write(Context c, Store.Session s, List<Store.WifiRow> rows, Bitmap chart, Uri to) {
        List<Store.Session> ss = new ArrayList<>();
        ss.add(s);
        List<List<Store.WifiRow>> rr = new ArrayList<>();
        rr.add(rows);
        return write(c, ss, rr, chart, to);
    }

    /** One report for several sessions of the same project, one section per floor or area. */
    static boolean write(Context c, List<Store.Session> ss, List<List<Store.WifiRow>> rows, Bitmap chart, Uri to) {
        PdfReport p = new PdfReport(c);
        try {
            p.cover(ss, rows);
            for (int i = 0; i < ss.size(); i++) {
                p.newPage();
                p.build(ss.get(i), rows.get(i), ss.size() == 1 ? chart : null);
            }
            p.doc.finishPage(p.page);
            p.page = null;
            try (OutputStream o = c.getContentResolver().openOutputStream(to, "wt")) {
                if (o == null) return false;
                p.doc.writeTo(o);
            }
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            p.doc.close();
        }
    }

    /** Signal coverage planning target; not a guarantee of application performance. */
    static final int TARGET = Coverage.TARGET;

    private Bitmap heatmap(Bitmap plan, List<Idw.Point> pts, List<String> names, double widthM, List<Coverage.Zone> zones) {
        return HeatmapView.render(plan, pts, names, 760, widthM, zones, c.getString(R.string.zone_weak_short),
                c.getString(R.string.zone_node_short));
    }

    /** The floor or area name; the project name itself is left out. {@code whole} labels a project of one area. */
    static String area(Store.Session s, int index, String whole) {
        String t = s.title == null ? "" : s.title.trim(), site = s.site == null ? "" : s.site.trim();
        if (!site.isEmpty() && t.startsWith(site)) t = t.substring(site.length()).trim();
        return !t.isEmpty() ? t : whole != null ? whole : "#" + (index + 1);
    }

    private static List<Store.WifiRow> marks(List<Store.WifiRow> rows) {
        List<Store.WifiRow> m = new ArrayList<>();
        for (Store.WifiRow r : rows) if (r.mark != null && r.rssi > -127) m.add(r);
        return m;
    }

    private String grade(int pct) {
        if (pct < 0) return c.getString(R.string.grade_none);
        return c.getString(pct >= 90 ? R.string.grade_a : pct >= 75 ? R.string.grade_b : pct >= 50 ? R.string.grade_c : R.string.grade_d);
    }

    /** Cover: who measured what for whom, then the overview of every floor and the weakest spots. */
    private void cover(List<Store.Session> ss, List<List<Store.WifiRow>> rows) {
        newPage();
        logo();
        para(c.getString(R.string.pdf_title), 24, true);
        Store.Session first = ss.get(0);
        String site = first.site != null && !first.site.isEmpty() ? first.site : first.title != null ? first.title : "-";
        long from = Long.MAX_VALUE, until = 0;
        for (Store.Session s : ss) { from = Math.min(from, s.started); until = Math.max(until, s.started); }
        String date = Fmt.dateTime(from) + (until - from > 3_600_000L ? " ～ " + Fmt.dateTime(until) : "");
        android.content.SharedPreferences p = app.wifianalyzer.data.Prefs.get(c);
        gap(8);
        para(c.getString(R.string.pdf_cover_meta, site, date, ss.size(), or(p.getString("rTech", "")), or(p.getString("rCompany", "")),
                or(p.getString("rContact", "")), device(first)), 11, false);
        gap(14);
        para(c.getString(R.string.pdf_overview_title), 14, true);
        List<String[]> table = new ArrayList<>();
        int pass = 0, all = 0;
        List<Object[]> weakest = new ArrayList<>();
        for (int i = 0; i < ss.size(); i++) {
            List<Store.WifiRow> m = marks(rows.get(i));
            int ok = 0, lo = 0;
            long sum = 0;
            Store.Session si = ss.get(i);
            for (Store.WifiRow r : m) {
                int v = si.adjust(r.rssi);
                if (v >= TARGET) ok++;
                lo = sum == 0 ? v : Math.min(lo, v);
                sum += v;
                if (v < TARGET) weakest.add(new Object[]{v, area(si, i, ss.size() == 1 ? c.getString(R.string.pdf_whole_area) : null)
                        + app.wifianalyzer.data.Lang.fw(c, "：") + r.mark});
            }
            pass += ok;
            all += m.size();
            int pct = m.isEmpty() ? -1 : Math.round(ok * 100f / m.size());
            table.add(new String[]{area(ss.get(i), i, ss.size() == 1 ? c.getString(R.string.pdf_whole_area) : null), String.valueOf(m.size()),
                    m.isEmpty() ? "-" : Math.round(sum / (double) m.size()) + " dBm", m.isEmpty() ? "-" : lo + " dBm",
                    pct < 0 ? "-" : pct + "%", grade(pct)});
        }
        table(c.getResources().getStringArray(R.array.pdf_overview_head), table, new float[]{150, 55, 70, 70, 60, 110}, null);
        int total = all == 0 ? -1 : Math.round(pass * 100f / all);
        if (total >= 0) para(c.getString(R.string.pdf_overall, total, grade(total)), 12, true);
        para(c.getString(R.string.pdf_target_note), 9, false);
        if (!weakest.isEmpty()) {
            java.util.Collections.sort(weakest, (x, y) -> Integer.compare((Integer) x[0], (Integer) y[0]));
            gap(8);
            para(c.getString(R.string.pdf_top_issues), 13, true);
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < Math.min(8, weakest.size()); i++)
                b.append("• ").append(weakest.get(i)[1]).append(app.wifianalyzer.data.Lang.fw(c, "　")).append(weakest.get(i)[0]).append(" dBm\n");
            para(b.toString().trim(), 10, false);
        }
    }

    /** The company logo top right, then room below it for the title. */
    private void logo() {
        Bitmap logo = Plans.load(c, app.wifianalyzer.data.Prefs.get(c).getString("rLogo", ""));
        if (logo != null) {
            float h = 48, w = Math.min(160, h * logo.getWidth() / logo.getHeight());
            h = w * logo.getHeight() / logo.getWidth();
            canvas.drawBitmap(logo, null, new RectF(W - M - w, M, W - M, M + h), new Paint(Paint.FILTER_BITMAP_FLAG));
        }
        gap(30);
    }

    /** Before/after report: the same floor measured before and after changes, on the same plan. */
    static boolean writeCompare(Context c, Store.Session before, List<Store.WifiRow> beforeRows, Store.Session after,
                                List<Store.WifiRow> afterRows, Uri to) {
        PdfReport p = new PdfReport(c);
        try {
            p.compare(before, beforeRows, after, afterRows);
            p.doc.finishPage(p.page);
            p.page = null;
            try (OutputStream o = c.getContentResolver().openOutputStream(to, "wt")) {
                if (o == null) return false;
                p.doc.writeTo(o);
            }
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            p.doc.close();
        }
    }

    /** Pass rate, mean and worst of the marked points, calibrated; mean and worst are NaN without points. */
    private static double[] markStats(Store.Session s, List<Store.WifiRow> rows) {
        int n = 0, ok = 0;
        double sum = 0, worst = Double.NaN;
        for (Store.WifiRow r : marks(rows)) {
            int v = s.adjust(r.rssi);
            n++;
            if (v >= TARGET) ok++;
            sum += v;
            worst = Double.isNaN(worst) ? v : Math.min(worst, v);
        }
        return new double[]{n == 0 ? -1 : ok / (double) n, n == 0 ? Double.NaN : sum / n, worst, n, ok};
    }

    /** Hand-overs between access points that cut the connection for 3 s or more. */
    private static int slowRoams(Store.Session s, List<Store.WifiRow> rows) {
        Roaming roaming = new Roaming();
        for (Store.WifiRow r : rows) if (r.mark == null) roaming.offer(r.t, r.rssi > -127 ? r.bssid : null, s.adjust(r.rssi));
        int n = 0;
        for (Roaming.Event e : roaming.events()) if (e.downMs >= 3000) n++;
        return n;
    }

    private static String dbm(double v) { return Double.isNaN(v) ? "-" : Math.round(v) + " dBm"; }

    private void compare(Store.Session b, List<Store.WifiRow> br, Store.Session a, List<Store.WifiRow> ar) {
        newPage();
        logo();
        para(c.getString(R.string.pdf_compare_title), 24, true);
        android.content.SharedPreferences p = app.wifianalyzer.data.Prefs.get(c);
        String site = a.site != null && !a.site.isEmpty() ? a.site : "-";
        String area = area(b, 0, c.getString(R.string.pdf_whole_area));
        gap(8);
        para(c.getString(R.string.pdf_compare_meta, site, area, Fmt.dateTime(b.started), device(b), Fmt.dateTime(a.started), device(a),
                or(p.getString("rTech", "")), or(p.getString("rCompany", "")), or(p.getString("rContact", ""))), 11, false);
        if (b.offset != a.offset || b.device != null && !b.device.equals(a.device))
            para(c.getString(R.string.pdf_compare_devices), 8.5f, false);

        boolean samePlan = java.util.Objects.equals(a.plan, b.plan);
        Bitmap plan = Plans.load(c, a.plan);
        Bitmap beforePlan = samePlan ? plan : Plans.load(c, b.plan);
        double widthM = a.scale > 0 ? a.scale : b.scale;
        List<String> nb = new ArrayList<>(), na = new ArrayList<>();
        List<Idw.Point> pb = Surveys.points(b, br, nb), pa = Surveys.points(a, ar, na);
        Coverage.Grid gb = beforePlan == null ? null : Surveys.grid(pb, beforePlan, b.scale);
        Coverage.Grid ga = plan == null ? null : Surveys.grid(pa, plan, a.scale);
        List<Coverage.Zone> zb = Surveys.zones(gb), za = Surveys.zones(ga);
        double[] mb = markStats(b, br), ma = markStats(a, ar);
        List<Coverage.Pair> pairs = samePlan ? Coverage.pairs(Surveys.marks(b, br), Surveys.marks(a, ar), Surveys.aspect(plan),
                widthM > 0 ? 1.5 / (widthM / Surveys.aspect(plan)) : 0.06) : java.util.Collections.emptyList();
        Coverage.Comparison comparison = Coverage.compare(samePlan ? gb : null, samePlan ? ga : null, pairs, TARGET);

        gap(10);
        para(c.getString(R.string.pdf_compare_key), 14, true);
        List<String[]> rows = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        rows.add(new String[]{c.getString(R.string.cmp_points_pass), pct(mb[0]) + " (" + (int) mb[4] + "/" + (int) mb[3] + ")",
                pct(ma[0]) + " (" + (int) ma[4] + "/" + (int) ma[3] + ")", "-"});
        colors.add(change(0));
        double areaB = -1, areaA = -1;
        if (comparison.basis == Coverage.Comparison.Basis.AREA) {
            areaB = Coverage.stats(gb, ga, TARGET).fraction();
            areaA = Coverage.stats(ga, gb, TARGET).fraction();
            rows.add(new String[]{c.getString(R.string.cmp_area_pass), pct(areaB), pct(areaA),
                    areaB < 0 || areaA < 0 ? "-" : signed((areaA - areaB) * 100) + " %"});
            colors.add(change(areaB < 0 || areaA < 0 ? 0 : areaA - areaB));
        }
        if (comparison.basis == Coverage.Comparison.Basis.PAIRS) {
            rows.add(new String[]{c.getString(R.string.cmp_matched_pass, comparison.count), pct(comparison.before),
                    pct(comparison.after), signed((comparison.after - comparison.before) * 100) + " %"});
            colors.add(change(comparison.after - comparison.before));
        }
        rows.add(new String[]{c.getString(R.string.cmp_mean), dbm(mb[1]), dbm(ma[1]),
                "-"});
        colors.add(change(0));
        rows.add(new String[]{c.getString(R.string.cmp_worst), dbm(mb[2]), dbm(ma[2]),
                "-"});
        colors.add(change(0));
        if (gb != null && ga != null) {
            rows.add(new String[]{c.getString(R.string.cmp_zones), String.valueOf(zb.size()), String.valueOf(za.size()),
                    "-"});
            colors.add(change(0));
        }
        int rb = slowRoams(b, br), ra = slowRoams(a, ar);
        rows.add(new String[]{c.getString(R.string.cmp_slow_roams), String.valueOf(rb), String.valueOf(ra), "-"});
        colors.add(change(0));
        table(c.getResources().getStringArray(R.array.pdf_compare_head), rows, new float[]{190, 105, 105, 115}, colors, 3);
        para(c.getString(R.string.cmp_independent_note), 8.5f, false);
        if (samePlan && gb != null && ga != null && Math.abs(gb.widthM - ga.widthM) >= 1e-9)
            para(c.getString(R.string.cmp_scale_changed), 8.5f, false);

        // One sentence a client can read without the table.
        String verdict;
        double from = comparison.before, to = comparison.after;
        if (from < 0 || to < 0) verdict = c.getString(R.string.cmp_verdict_none);
        else if (to - from >= 0.05) verdict = c.getString(R.string.cmp_verdict_better, pct(from), pct(to), grade((int) Math.round(to * 100)));
        else if (from - to >= 0.05) verdict = c.getString(R.string.cmp_verdict_worse, pct(from), pct(to));
        else verdict = c.getString(R.string.cmp_verdict_same, pct(to));
        gap(4);
        para(verdict, 12, true);
        if (comparison.basis != Coverage.Comparison.Basis.NONE)
            para(c.getString(comparison.basis == Coverage.Comparison.Basis.AREA ? R.string.cmp_area_note : R.string.cmp_pairs_note), 8.5f, false);

        if (plan != null || beforePlan != null) {
            newPage();
            para(c.getString(R.string.cmp_before_map), 13, true);
            if (beforePlan != null) image(heatmap(beforePlan, pb, nb, b.scale, zb), 330);
            para(c.getString(R.string.cmp_after_map), 13, true);
            if (plan != null) image(heatmap(plan, pa, na, a.scale, za), 330);
            para(c.getString(R.string.pdf_heatmap_note), 8.5f, false);
        }

        if (!pairs.isEmpty()) {
            para(c.getString(R.string.cmp_points_title), 13, true);
            List<String[]> t = new ArrayList<>();
            List<Integer> col = new ArrayList<>();
            for (Coverage.Pair x : pairs) {
                t.add(new String[]{x.name, dbm(x.before), dbm(x.after), signed(x.after - x.before) + " dB",
                        Texts.level(c, CellMath.rssiLevel((int) Math.round(x.after)))});
                col.add(change(x.after - x.before));
            }
            table(c.getResources().getStringArray(R.array.pdf_compare_points_head), t, new float[]{170, 90, 90, 80, 85}, col, 3);
        }
        if (ga != null) {
            para(c.getString(R.string.cmp_after_zones), 13, true);
            if (za.isEmpty()) para(c.getString(R.string.cmp_no_zones), 10, false);
            else zones(ga, za);
        }
        para(c.getString(R.string.pdf_scale), 8.5f, false);
    }

    /** Green for better, red for worse, grey for no real change. */
    private static int change(double d) { return d > 0.001 ? 0xff1e8e4e : d < -0.001 ? 0xffc53030 : 0xff5f6b76; }

    private String or(String s) { return s == null || s.trim().isEmpty() ? "-" : s.trim(); }

    /** The phone that measured, and its calibration. */
    private String device(Store.Session s) {
        String d = s.device != null && !s.device.isEmpty() ? s.device : Build.MANUFACTURER + " " + Build.MODEL;
        return s.offset == 0 ? d + c.getString(R.string.pdf_not_calibrated)
                : d + c.getString(R.string.pdf_calibrated, (s.offset > 0 ? "+" : "") + s.offset);
    }

    private static String signed(double v) { return (v > 0 ? "+" : "") + Math.round(v); }

    private static String pct(double f) { return f < 0 ? "-" : Math.round(f * 100) + "%"; }

    /** Square metres when the scale is known, otherwise the share of the measured area. */
    private String size(Coverage.Grid g, int cells, int measured) {
        double m2 = g.cellM2() * cells;
        return m2 > 0 ? c.getString(R.string.pdf_m2, Math.max(1, Math.round(m2)))
                : c.getString(R.string.pdf_share, Math.max(1, Math.round(cells * 100.0 / Math.max(1, measured))));
    }

    /** Weak zones with what to do about each; nothing when the floor passes everywhere. */
    private void zones(Coverage.Grid g, List<Coverage.Zone> zones) {
        if (g == null) return;
        Coverage.Stats st = Coverage.stats(g, null, TARGET);
        para(c.getString(R.string.pdf_area_pass, pct(st.fraction()),
                g.cellM2() > 0 ? c.getString(R.string.pdf_area_of, Math.round(g.cellM2() * st.cells)) : ""), 10, true);
        if (zones.isEmpty()) return;
        para(c.getString(R.string.pdf_zones_title), 13, true);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < zones.size(); i++) {
            Coverage.Zone z = zones.get(i);
            char letter = (char) ('A' + i);
            b.append("• ").append(c.getString(R.string.pdf_zone, String.valueOf(letter), size(g, z.cells, st.cells), Math.round(z.worst)));
            if (z.hasNode()) {
                double d = Coverage.dist(g, z.fromX, z.fromY, z.nodeX, z.nodeY);
                String far = g.widthM > 0 ? c.getString(R.string.pdf_node_far, app.wifianalyzer.core.Fmt.one(d)) : "";
                b.append(c.getString(R.string.pdf_node, String.valueOf(letter), Double.isNaN(z.nodeValue) ? "-" : String.valueOf(Math.round(z.nodeValue)), far));
            }
            b.append('\n');
        }
        para(b.toString().trim(), 10, false);
        para(c.getString(R.string.pdf_zones_note), 8.5f, false);
    }

    private void build(Store.Session s, List<Store.WifiRow> rows, Bitmap chart) {
        para(s.title != null && !s.title.isEmpty() ? s.title : c.getString(R.string.pdf_title), 18, true);
        long secs = s.ended > 0 ? (s.ended - s.started) / 1000 : 0;
        para(c.getString(R.string.pdf_section_meta, Fmt.dateTime(s.started), Fmt.clock(secs)) + app.wifianalyzer.data.Lang.fw(c, "　") + device(s)
                + (s.scale > 0 ? app.wifianalyzer.data.Lang.fw(c, "　") + c.getString(R.string.pdf_plan_size, Fmt.one(s.scale)) : ""), 10, false);
        gap(6);

        int n = 0, weak = 0, lo = 0, hi = -127;
        long sum = 0;
        List<Store.WifiRow> marks = new ArrayList<>();
        Roaming roaming = new Roaming();
        for (Store.WifiRow r : rows) {
            if (r.mark != null) { marks.add(r); continue; }
            int v = s.adjust(r.rssi);
            roaming.offer(r.t, r.rssi > -127 ? r.bssid : null, v);
            if (r.rssi <= -127) continue;
            if (n == 0) { lo = v; hi = v; }
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
            sum += v;
            n++;
            if (v <= -72) weak++;
        }
        para(c.getString(R.string.pdf_summary_title), 13, true);
        para(n == 0 ? Texts.surveyNoSamples(c, marks) : c.getString(R.string.pdf_summary, n, lo, Math.round(sum / (double) n), hi,
                Math.round(weak * 100.0 / n), marks.size(), roaming.events().size()), 10, false);
        if (chart != null) image(chart, 160);

        Bitmap plan = Plans.load(c, s.plan);
        List<String> names = new ArrayList<>();
        List<Idw.Point> pts = Surveys.points(s, rows, names);
        Coverage.Grid grid = plan == null ? null : Surveys.grid(pts, plan, s.scale);
        List<Coverage.Zone> zones = Surveys.zones(grid);
        if (plan != null || !pts.isEmpty()) {
            para(c.getString(R.string.pdf_heatmap_title), 13, true);
            if (plan != null) image(heatmap(plan, pts, names, s.scale, zones), 380);
            para(c.getString(R.string.pdf_heatmap_note), 8.5f, false);
            zones(grid, zones);
        }

        if (!marks.isEmpty()) {
            para(c.getString(R.string.pdf_points_title), 13, true);
            List<String[]> table = new ArrayList<>();
            List<Integer> colors = new ArrayList<>();
            for (Store.WifiRow m : marks) {
                int v = s.adjust(m.rssi);
                int level = CellMath.rssiLevel(v);
                table.add(new String[]{m.mark, m.rssi <= -127 ? "-" : v + " dBm", Texts.level(c, level),
                        m.bssid.length() >= 8 ? "…" + m.bssid.substring(Math.max(0, m.bssid.length() - 8)) : m.bssid,
                        m.freq > 0 ? WifiMath.channel(m.freq) + " (" + (m.freq < 3000 ? "2.4G" : m.freq < 5925 ? "5G" : "6G") + ")" : "-",
                        m.link > 0 ? m.link + " Mbps" : "-", Fmt.time(m.t)});
                colors.add(pdfColor(level));
            }
            table(c.getResources().getStringArray(R.array.pdf_points_head), table, new float[]{120, 60, 50, 80, 70, 60, 75}, colors);
        }

        if (!roaming.events().isEmpty()) {
            para(c.getString(R.string.pdf_roaming_title), 13, true);
            StringBuilder b = new StringBuilder();
            for (Roaming.Event e : roaming.events())
                b.append(Texts.roam(c, e)).append('\n');
            para(b.toString().trim(), 9, false);
        }

        para(c.getString(R.string.pdf_advice_title), 13, true);
        StringBuilder adv = new StringBuilder();
        int issues = 0;
        for (Store.WifiRow m : marks) if (s.adjust(m.rssi) <= -72 && m.rssi > -127) {
            issues++;
            adv.append("• ").append(c.getString(R.string.pdf_weak_point, m.mark, s.adjust(m.rssi))).append('\n');
        }
        if (n > 0 && weak * 100 / n >= 30) { issues++; adv.append("• ").append(c.getString(R.string.pdf_weak_overall)).append('\n'); }
        for (Roaming.Event e : roaming.events())
            if (e.downMs >= 3000) { issues++; adv.append("• ").append(c.getString(R.string.pdf_slow_roam)).append('\n'); break; }
        if (issues == 0) {
            // Marks can describe locations without continuous samples, but cannot establish time statistics.
            // With no valid measurements nothing can be judged; without marks only the overall share was checked.
            int weakPct = n == 0 ? 0 : (int) Math.round(weak * 100.0 / n);
            String line = n == 0 ? Texts.surveyAdviceNoSamples(c, marks)
                    : marks.isEmpty() ? c.getString(R.string.pdf_advice_no_marks, weakPct)
                    : c.getString(R.string.pdf_all_good);
            adv.append("• ").append(line).append('\n');
        }
        adv.append("\n").append(c.getString(R.string.pdf_scale));
        para(adv.toString().trim(), 10, false);
    }
}
