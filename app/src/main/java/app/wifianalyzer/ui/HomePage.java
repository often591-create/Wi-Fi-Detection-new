package app.wifianalyzer.ui;

import android.Manifest;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Debug;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.wifianalyzer.R;
import app.wifianalyzer.core.CellMath;
import app.wifianalyzer.core.Finding;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.core.Judge;
import app.wifianalyzer.core.WifiMath;
import app.wifianalyzer.data.Json;
import app.wifianalyzer.data.Prefs;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.net.NetInfo;
import app.wifianalyzer.net.Probe;
import app.wifianalyzer.service.MonitorService;
import app.wifianalyzer.service.Notify;
import app.wifianalyzer.ui.view.LineChart;
import app.wifianalyzer.ui.view.ScoreRing;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/** Health score, one-tap diagnosis and the background lag monitor. */
final class HomePage extends Page {
    private ScoreRing ring;
    private Button diagnose, monitor, battery;
    private TextView now, monitorStatus, alerts, trendNote;
    private LinearLayout results;
    private LineChart trend;
    private volatile boolean busy;
    private int ticks;

    HomePage(MainActivity a) { super(a); }

    @Override View build() {
        LinearLayout page = Ui.page(a);
        ring = new ScoreRing(a);
        ring.set(-1, a.getString(R.string.ring_idle));
        page.addView(ring, Ui.match(Ui.dp(a, 180)));
        diagnose = Ui.primary(a, a.getString(R.string.diagnose), v -> diagnose());
        page.addView(diagnose, Ui.match(Ui.dp(a, 60)));
        now = Ui.note(a, "");
        page.addView(now);
        results = Ui.column(a);
        page.addView(results);

        LinearLayout m = Ui.card(page, a.getString(R.string.monitor_card));
        monitorStatus = Ui.body(a, "");
        m.addView(monitorStatus);
        monitor = Ui.button(a, "", v -> toggleMonitor());
        m.addView(monitor);
        CheckBox precise = new CheckBox(a);
        precise.setText(R.string.monitor_precise);
        precise.setTextColor(a.getColor(R.color.text));
        precise.setChecked(Prefs.preciseOff(a));
        precise.setOnCheckedChangeListener((b, on) -> Prefs.put(a, "preciseOff", on));
        m.addView(precise);
        battery = Ui.button(a, a.getString(R.string.battery_exempt), v -> batteryExempt());
        m.addView(battery);
        m.addView(Ui.note(a, a.getString(R.string.monitor_note)));
        trend = new LineChart(a).scale(0, 300, 100).emptyText(a.getString(R.string.trend_empty));
        m.addView(Ui.title(a, a.getString(R.string.trend_title)));
        m.addView(trend, Ui.match(Ui.dp(a, 120)));
        trendNote = Ui.note(a, "");
        m.addView(trendNote);

        LinearLayout al = Ui.card(page, a.getString(R.string.recent_alerts));
        alerts = Ui.body(a, "");
        al.addView(alerts);
        al.addView(Ui.button(a, a.getString(R.string.open_history), v -> a.startActivity(new Intent(a, HistoryActivity.class))));
        return Ui.scroll(page);
    }

    @Override void shown() { refresh(true); }

    @Override void tick() {
        if (++ticks % 5 == 0) refresh(ticks % 30 == 0);
        else refreshStatus();
    }

    private void refreshStatus() {
        NetInfo.Conn k = NetInfo.conn(a);
        if (!k.connected) now.setText(R.string.not_connected);
        else now.setText(a.getString(R.string.now_line, k.hidden ? a.getString(R.string.hidden_name) : k.ssid, k.rssi,
                Texts.level(a, CellMath.rssiLevel(k.rssi)), k.link, WifiMath.channel(k.freq)));
        boolean on = MonitorService.running;
        monitor.setText(on ? R.string.monitor_stop : R.string.monitor_start);
        String status = on ? "● " + MonitorService.status : a.getString(R.string.monitor_off);
        if (on && MonitorService.lastCheck > 0)
            status += "\n" + a.getString(R.string.monitor_last, Fmt.time(MonitorService.lastCheck));
        if (!Notify.allowed(a)) status += "\n" + a.getString(R.string.need_notifications);
        monitorStatus.setText(status);
        battery.setVisibility(ignoringBattery() ? View.GONE : View.VISIBLE);
    }

    /** Monitor trend (last 24 h) and alerts come from the database, off the main thread. */
    private void refresh(boolean history) {
        refreshStatus();
        if (!history) return;
        new Thread(() -> {
            List<Store.MonitorRow> rows = Store.monitor(a, System.currentTimeMillis() - 86_400_000L);
            List<Store.Alert> list = Store.alerts(a, 5);
            float[] v = new float[rows.size()];
            boolean[] bad = new boolean[rows.size()];
            int bads = 0, gaps = 0;
            for (int i = 0; i < v.length; i++) {
                Store.MonitorRow r = rows.get(i);
                v[i] = r.ext < 0 ? Float.NaN : (float) r.ext;
                bad[i] = r.bad;
                if (r.bad) bads++;
                if (i > 0 && r.t - rows.get(i - 1).t > 10 * 60_000L) gaps++;
            }
            StringBuilder b = new StringBuilder();
            for (Store.Alert x : list)
                b.append(b.length() == 0 ? "" : "\n").append(Fmt.dateTime(x.t)).append(app.wifianalyzer.data.Lang.fw(a, "　")).append(Texts.alert(a, x.code, x.args, x.text));
            final String text = b.length() == 0 ? a.getString(R.string.no_alerts) : b.toString();
            final String note = rows.isEmpty() ? "" : a.getString(R.string.trend_note, rows.size(), bads, gaps);
            a.runOnUiThread(() -> {
                trend.set(v, bad);
                trendNote.setText(note);
                alerts.setText(text);
            });
        }).start();
    }

    private boolean ignoringBattery() {
        PowerManager pm = (PowerManager) a.getSystemService(android.content.Context.POWER_SERVICE);
        return pm == null || pm.isIgnoringBatteryOptimizations(a.getPackageName());
    }

    private void batteryExempt() {
        try {
            a.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + a.getPackageName())));
        } catch (RuntimeException e) {
            a.appSettings();
        }
        Ui.message(a, a.getString(R.string.battery_exempt), a.getString(R.string.battery_vendor));
    }

    private void toggleMonitor() {
        if (MonitorService.running) {
            MonitorService.stop(a);
            a.getWindow().getDecorView().postDelayed(() -> refresh(false), 300);
            return;
        }
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS);
        need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        a.ask(need.toArray(new String[0]), R.string.why_monitor, "home.monitor", null);
    }

    private void diagnose() {
        if (busy) return;
        a.ask(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, R.string.why_location, "home.diagnose", null);
    }

    void permissionsComplete(String operation) {
        if ("home.monitor".equals(operation)) {
            if (!a.has(Manifest.permission.ACCESS_FINE_LOCATION)) {
                Ui.message(a, a.getString(R.string.permission_title), a.getString(R.string.why_monitor));
                return;
            }
            if (!MonitorService.running) MonitorService.start(a);
            a.getWindow().getDecorView().postDelayed(() -> refresh(true), 500);
        } else if ("home.diagnose".equals(operation) && !busy) {
            // Diagnosis also works with limited Wi-Fi details (for example on Ethernet). Probe
            // checks permission before reading restricted data, as it did before this dispatch.
            runDiagnosis();
        }
    }

    private void runDiagnosis() {
        busy = true;
        diagnose.setEnabled(false);
        diagnose.setText(R.string.diagnosing);
        ring.set(-1, a.getString(R.string.diagnosing_short));
        results.removeAllViews();
        new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            try {
                // Read the phone first so the network test does not disturb it.
                Judge.Phone phone = Probe.phone(a);
                Debug.MemoryInfo mi = new Debug.MemoryInfo();
                Debug.getMemoryInfo(mi);
                int ownMb = mi.getTotalPss() / 1024;
                Judge.Net net = Probe.network(a, 20, true);
                a.runOnUiThread(() -> show(net, phone, ownMb));
            } catch (Exception e) {
                a.runOnUiThread(() -> {
                    ring.set(-1, a.getString(R.string.diagnose_failed, e.getClass().getSimpleName()));
                    done();
                });
            }
        }, "diagnose").start();
    }

    private void done() {
        busy = false;
        diagnose.setEnabled(true);
        diagnose.setText(R.string.diagnose_again);
    }

    private void show(Judge.Net n, Judge.Phone p, int ownMb) {
        if (a.isDestroyed()) return;
        List<Finding> f = new ArrayList<>(Judge.network(n));
        f.addAll(Judge.phone(p));
        Collections.sort(f);
        boolean serious = !f.isEmpty() && f.get(0).serious();
        // Nothing usable was measured (or the network changed mid-test): never show a healthy-looking score.
        boolean noData = Judge.noData(f);
        int score = noData ? -1 : Judge.health(f);
        ring.set(score, a.getString(noData ? R.string.ring_no_data : serious ? R.string.ring_problem
                : f.isEmpty() ? R.string.ring_good : R.string.ring_ok));
        results.removeAllViews();
        String headline = noData ? a.getString(R.string.no_data_headline)
                : serious ? a.getString(R.string.main_cause, Texts.title(a, f.get(0))) : a.getString(R.string.no_cause);
        LinearLayout c = Ui.card(results, headline);
        Finding nd = null;
        if (noData) for (Finding x : f) if (x.code == Finding.Code.NO_DATA) nd = x;
        String lead = noData ? Texts.detail(a, nd) + "\n" + a.getString(R.string.advice_prefix) + Texts.advice(a, nd)
                : serious ? Texts.detail(a, f.get(0)) + "\n" + a.getString(R.string.advice_prefix) + Texts.advice(a, f.get(0))
                : a.getString(R.string.no_cause_hint);
        c.addView(Ui.body(a, lead));
        StringBuilder all = new StringBuilder(headline + "\n" + lead + "\n");
        for (int i = serious ? 1 : 0; i < f.size(); i++) {
            Finding x = f.get(i);
            if (x == nd) continue;
            LinearLayout k = Ui.card(results, (x.network ? a.getString(R.string.prefix_network) : a.getString(R.string.prefix_phone))
                    + Texts.title(a, x));
            String body = Texts.detail(a, x) + "\n" + a.getString(R.string.advice_prefix) + Texts.advice(a, x);
            k.addView(Ui.body(a, body));
            all.append('\n').append(Texts.title(a, x)).append('\n').append(body).append('\n');
        }
        String net = !n.wifi ? a.getString(R.string.not_connected) : n.wired ? a.getString(R.string.diag_net_wired,
                measure(n.gwLoss, n.gwAvg, n.gwJitter, n.gwSamples, n.gwTcpMethod),
                n.internet ? measure(n.extLoss, n.extAvg, n.extJitter, n.extSamples, n.extTcp) : a.getString(R.string.unreachable),
                n.dnsOk ? n.dns + " ms" : a.getString(R.string.failed)) : a.getString(R.string.diag_net,
                n.rssi, n.link, measure(n.gwLoss, n.gwAvg, n.gwJitter, n.gwSamples, n.gwTcpMethod),
                n.internet ? measure(n.extLoss, n.extAvg, n.extJitter, n.extSamples, n.extTcp) : a.getString(R.string.unreachable),
                n.dnsOk ? n.dns + " ms" : a.getString(R.string.failed),
                n.neighbours < 0 ? a.getString(R.string.no_scan_data) : String.valueOf(n.neighbours));
        if (n.cgnat) net += "\n" + a.getString(R.string.diag_cgnat);
        if (n.gwTcp >= 0) net += "\n" + a.getString(R.string.diag_router_tcp, Fmt.ms(n.gwTcp));
        String phone = a.getString(R.string.diag_phone,
                p.batteryTemp < 0 ? "-" : Fmt.one(p.batteryTemp) + "°C",
                p.thermal < 0 ? a.getString(R.string.not_provided) : String.valueOf(p.thermal),
                a.getString(p.powerSave ? R.string.on : R.string.off),
                Fmt.pct(p.freeMemory), String.format(Locale.US, app.wifianalyzer.data.Lang.fw(a, "%.1f GB（%s）"), p.freeStorageGb, Fmt.pct(p.freeStorage)),
                p.cpuCap < 0 ? a.getString(R.string.not_provided) : Fmt.pct(p.cpuCap), ownMb);
        if (!n.wired && NetInfo.ethernetNetwork(a) != null)
            Ui.card(results, a.getString(R.string.wired_tip_title)).addView(Ui.body(a, a.getString(R.string.wired_tip)));
        if (Prefs.pro(a)) {
            Ui.card(results, a.getString(R.string.diag_net_title)).addView(Ui.body(a, net));
            Ui.card(results, a.getString(R.string.diag_phone_title)).addView(Ui.body(a, phone));
        }
        final String report = (noData ? a.getString(R.string.score_none) : a.getString(R.string.score_line, score)) + "\n" + all + "\n" + net + "\n\n" + phone;
        final List<String> names = new ArrayList<>();
        String ssid = NetInfo.conn(a).ssid;
        if (!ssid.isEmpty()) names.add(ssid);
        results.addView(Ui.button(a, a.getString(R.string.share_report), v -> Share.text(a, report, names)));
        JSONObject summary = Json.obj();
        Json.put(summary, "score", score);
        Json.put(summary, "findings", Json.findings(f));
        Json.put(summary, "text", report);
        new Thread(() -> {
            boolean saved;
            try { saved = Store.addSession(a, Store.DIAGNOSE, System.currentTimeMillis(), System.currentTimeMillis(),
                    null, summary.toString()) >= 0; }
            catch (RuntimeException e) { saved = false; }
            if (!saved) a.runOnUiThread(() -> Ui.message(a, a.getString(R.string.diagnose), a.getString(R.string.result_not_saved)));
        }, "save-diagnosis").start();
        results.setAlpha(0);
        results.animate().alpha(1).setDuration(250);
        done();
    }

    private String measure(double loss, double avg, double jitter, int samples, boolean tcp) {
        if (avg < 0) return a.getString(loss >= 0 ? R.string.no_answer : R.string.not_measured);
        String s = a.getString(tcp ? R.string.measure_tcp : R.string.measure,
                Fmt.ms(avg), Fmt.ms(jitter), Fmt.pct(Math.max(0, loss)));
        if (loss < 0) s = a.getString(R.string.measure_tcp_short, Fmt.ms(avg));
        if (samples > 0) s += a.getString(R.string.samples_suffix, samples);
        return s;
    }
}
