package app.wifianalyzer.ui;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.wifianalyzer.R;
import app.wifianalyzer.core.CellMath;
import app.wifianalyzer.core.Csv;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.core.Security;
import app.wifianalyzer.core.WifiMath;
import app.wifianalyzer.net.NetInfo;
import app.wifianalyzer.net.Scanner;
import app.wifianalyzer.ui.view.ChannelGraph;
import app.wifianalyzer.ui.view.LineChart;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Connection details, channel map and advice, security check and the list of nearby networks. */
final class WifiPage extends Page {
    private TextView connected, scanStatus, advice, securityText;
    private LineChart chart;
    private ChannelGraph graph;
    private LinearLayout table;
    private final Button[] bands = new Button[3];
    private CheckBox dfs;
    private int band = WifiMath.BAND_5;
    private List<WifiMath.Net> nets = new ArrayList<>();
    private final List<Integer> live = new ArrayList<>();
    private long lastRequest, lastResult;
    private boolean listening;
    private Button devOptions;
    /** New results, ours or anyone else's, are drawn as soon as the system announces them. */
    private final BroadcastReceiver results = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            lastResult = SystemClock.elapsedRealtime();
            load();
            updateStatus();
        }
    };

    WifiPage(MainActivity a) { super(a); }

    @Override View build() {
        LinearLayout page = Ui.page(a);
        LinearLayout c1 = Ui.card(page, a.getString(R.string.connected_card));
        connected = Ui.body(a, "");
        connected.setTextIsSelectable(true);
        c1.addView(connected);
        chart = new LineChart(a).scale(-100, -20, 20).window(120).emptyText(a.getString(R.string.not_connected));
        c1.addView(chart, Ui.match(Ui.dp(a, 130)));

        LinearLayout c2 = Ui.card(page, a.getString(R.string.channels_card));
        LinearLayout bar = Ui.row(a);
        String[] names = {"2.4 GHz", "5 GHz", "6 GHz"};
        for (int i = 0; i < 3; i++) {
            final int n = i;
            bands[i] = Ui.button(a, names[i], v -> { band = n; render(); });
            bar.addView(bands[i], Ui.weight());
        }
        c2.addView(bar);
        graph = new ChannelGraph(a);
        c2.addView(graph, Ui.match(Ui.dp(a, 240)));
        dfs = new CheckBox(a);
        dfs.setText(R.string.include_dfs);
        dfs.setTextColor(a.getColor(R.color.text));
        dfs.setOnCheckedChangeListener((b, on) -> render());
        c2.addView(dfs);
        advice = Ui.body(a, "");
        c2.addView(advice);

        LinearLayout c3 = Ui.card(page, a.getString(R.string.security_card));
        securityText = Ui.body(a, "");
        c3.addView(securityText);

        LinearLayout c4 = Ui.card(page, a.getString(R.string.networks_card));
        c4.addView(Ui.pair(a, Ui.button(a, a.getString(R.string.rescan), v -> scan(true)),
                Ui.button(a, a.getString(R.string.export_csv), v -> export())));
        c4.addView(Ui.note(a, a.getString(R.string.csv_text_note)));
        scanStatus = Ui.note(a, "");
        c4.addView(scanStatus);
        devOptions = Ui.button(a, a.getString(R.string.open_dev_options), v -> developerOptions());
        devOptions.setVisibility(View.GONE);
        c4.addView(devOptions);
        table = Ui.column(a);
        c4.addView(table);
        return Ui.scroll(page);
    }

    @Override void shown() {
        listen(true);
        if (!Scanner.permitted(a) && !a.askedPermissions("wifi.scan")) {
            a.ask(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, R.string.why_location, "wifi.scan", null);
        } else {
            scan(false);
        }
    }

    void permissionsComplete() { scan(false); } // Scanner rechecks permission and the status explains denial.

    @Override void tick() {
        NetInfo.Conn k = NetInfo.conn(a);
        live.add(k.connected ? k.rssi : -127);
        if (live.size() > 600) live.remove(0);
        chart.set(live, -127);
        connected.setText(describe(k));
        long since = SystemClock.elapsedRealtime() - lastRequest;
        // A scan takes the radio 2-4 s; asking again before it answers only costs battery.
        boolean answered = lastResult >= lastRequest || since >= Scanner.LIVE_PATIENCE;
        boolean due = Scanner.unlimited(a) ? answered && since >= Scanner.LIVE_EVERY - 100 : since >= Scanner.LIMITED_EVERY - 100;
        if (due && Scanner.waitMs(a) == 0) scan(true);
        else updateStatus();
    }

    @Override void hidden() { listen(false); }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void listen(boolean on) {
        if (on == listening) return;
        listening = on;
        if (!on) {
            a.unregisterReceiver(results);
            return;
        }
        IntentFilter f = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(results, f, Context.RECEIVER_NOT_EXPORTED);
        else a.registerReceiver(results, f);
    }

    private void developerOptions() {
        try {
            a.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (RuntimeException e) {
            Ui.message(a, a.getString(R.string.open_dev_options), a.getString(R.string.dev_options_hidden));
        }
    }

    private String describe(NetInfo.Conn k) {
        if (!k.connected) return a.getString(R.string.not_connected);
        NetInfo.Link l = NetInfo.link(a);
        StringBuilder b = new StringBuilder();
        b.append(k.hidden ? a.getString(R.string.hidden_name) : k.ssid).append(app.wifianalyzer.data.Lang.fw(a, "　")).append(k.rssi).append(app.wifianalyzer.data.Lang.fw(a, " dBm（"))
                .append(Texts.level(a, CellMath.rssiLevel(k.rssi))).append(app.wifianalyzer.data.Lang.fw(a, "）\n"));
        b.append(a.getString(R.string.conn_link, k.link, k.tx < 0 ? "-" : String.valueOf(k.tx), k.rx < 0 ? "-" : String.valueOf(k.rx)));
        WifiMath.Net own = own(k.bssid);
        b.append('\n').append(a.getString(R.string.conn_channel, k.freq, WifiMath.channel(k.freq),
                own == null ? "-" : String.valueOf(own.width)));
        int gen = NetInfo.generation(k.standard);
        if (gen == 0 && own != null && !own.standard.isEmpty() && !own.standard.equals("0")) gen = Integer.parseInt(own.standard);
        if (gen > 0) b.append(app.wifianalyzer.data.Lang.fw(a, "　Wi-Fi ")).append(gen);
        if (own != null) b.append(app.wifianalyzer.data.Lang.fw(a, "　")).append(Texts.security(a, Security.kind(own.caps)));
        if (l != null) {
            if (l.ip != null) b.append('\n').append(a.getString(R.string.conn_ip, l.ip, l.prefix));
            b.append('\n').append(a.getString(R.string.conn_gateway, l.gateway == null ? "-" : l.gateway));
            b.append('\n').append(a.getString(R.string.conn_dns, l.dns));
            if (!l.ipv6.isEmpty()) b.append('\n').append(app.wifianalyzer.data.Lang.fw(a, "IPv6：")).append(l.ipv6);
        }
        if (!k.bssid.isEmpty()) b.append('\n').append(a.getString(R.string.conn_bssid, k.bssid));
        if (k.hidden) b.append('\n').append(a.getString(R.string.need_location_for_name));
        return b.toString();
    }

    private WifiMath.Net own(String bssid) {
        if (bssid == null || bssid.isEmpty()) return null;
        for (WifiMath.Net n : nets) if (n.bssid.equalsIgnoreCase(bssid)) return n;
        return null;
    }

    private void scan(boolean force) {
        lastRequest = SystemClock.elapsedRealtime();
        Scanner.request(a, force);
        load();
        updateStatus();
    }

    private void updateStatus() {
        String s;
        boolean limited = false;
        if (!Scanner.permitted(a)) s = a.getString(R.string.scan_need_permission);
        else if (!NetInfo.wifi(a).isWifiEnabled()) s = a.getString(R.string.scan_wifi_off);
        else if (!Scanner.locationOn(a)) s = a.getString(R.string.scan_location_off);
        else {
            long age = Scanner.age(a);
            s = a.getString(R.string.scan_found, nets.size()) + (age == Long.MAX_VALUE ? ""
                    : a.getString(R.string.scan_age, age / 1000));
            limited = !Scanner.unlimited(a);
            s += "\n" + a.getString(limited ? R.string.scan_limited : R.string.scan_live);
        }
        scanStatus.setText(s);
        devOptions.setVisibility(limited && Build.VERSION.SDK_INT >= 29 ? View.VISIBLE : View.GONE);
    }

    private void load() {
        nets = Scanner.results(a);
        render();
    }

    private void render() {
        if (table == null) return;
        for (int i = 0; i < 3; i++) bands[i].setTextColor(a.getColor(i == band ? R.color.accent : R.color.text));
        String mine = NetInfo.conn(a).bssid;
        graph.set(nets, band, mine);
        renderAdvice(mine);
        renderSecurity(mine);
        renderTable(mine);
    }

    private void renderAdvice(String mine) {
        int inBand = 0;
        for (WifiMath.Net n : nets) if (WifiMath.band(n.freq) == band) inBand++;
        if (nets.isEmpty()) { advice.setText(R.string.no_scan_data); return; }
        int width = WifiMath.suggestWidth(nets, band);
        List<WifiMath.Choice> r = WifiMath.rank(nets, band, width, dfs.isChecked(), mine);
        StringBuilder b = new StringBuilder(a.getString(R.string.advice_head, inBand));
        b.append('\n').append(a.getString(R.string.advice_width, width));
        for (int i = 0; i < Math.min(3, r.size()); i++) {
            WifiMath.Choice c = r.get(i);
            b.append("\n").append(i + 1).append(". ").append(a.getString(R.string.advice_channel, c.channel))
                    .append(c.dfs ? a.getString(R.string.dfs_tag) : "");
        }
        WifiMath.Net own = own(mine);
        if (own != null && WifiMath.band(own.freq) == band) {
            double here = WifiMath.interference(nets, own.low(), own.high(), mine);
            if (own.center2 > 0) here += WifiMath.interference(nets, own.low2(), own.high2(), mine);
            double best = r.isEmpty() ? here : r.get(0).score;
            if (here > best * 4 && here > 1000) b.append('\n').append(a.getString(R.string.advice_move));
            else b.append('\n').append(a.getString(R.string.advice_stay));
        }
        b.append('\n').append(a.getString(R.string.advice_note));
        advice.setText(b);
    }

    private void renderSecurity(String mine) {
        if (nets.isEmpty()) { securityText.setText(R.string.no_scan_data); return; }
        StringBuilder b = new StringBuilder();
        WifiMath.Net own = own(mine);
        if (own != null) {
            List<Security.Issue> is = Security.issues(own.caps);
            b.append(a.getString(R.string.sec_own, Texts.security(a, Security.kind(own.caps))));
            if (is.isEmpty()) b.append('\n').append(a.getString(R.string.sec_own_ok));
            for (Security.Issue i : is) b.append("\n• ").append(Texts.issue(a, i));
            b.append("\n\n");
        }
        int open = 0, weak = 0, wps = 0;
        for (WifiMath.Net n : nets) {
            List<Security.Issue> is = Security.issues(n.caps);
            if (is.contains(Security.Issue.OPEN) || is.contains(Security.Issue.OWE_TRANSITION)) open++;
            if (is.contains(Security.Issue.WEP) || is.contains(Security.Issue.LEGACY)) weak++;
            if (is.contains(Security.Issue.WPS)) wps++;
        }
        Map<String, Boolean> twins = Security.twins(nets);
        b.append(a.getString(R.string.sec_nearby, nets.size(), open, weak, wps));
        for (String name : twins.keySet()) b.append('\n').append(a.getString(R.string.sec_twin, name));
        securityText.setText(b);
    }

    /** One two-line row per network: name and signal, then channel, width, generation, security and MAC. */
    private void renderTable(String mine) {
        table.removeAllViews();
        for (final WifiMath.Net n : nets) {
            boolean own = mine != null && mine.equalsIgnoreCase(n.bssid);
            int worst = Security.worst(Security.issues(n.caps));
            LinearLayout row = Ui.column(a);
            row.setPadding(Ui.dp(a, 4), Ui.dp(a, 6), Ui.dp(a, 4), Ui.dp(a, 6));
            row.setBackgroundColor(a.getColor(table.getChildCount() % 2 == 0 ? R.color.surface : R.color.surface2));
            LinearLayout top = Ui.row(a);
            TextView name = Ui.text(a, (own ? "● " : "") + (n.hidden ? a.getString(R.string.hidden_name) : n.ssid), 15,
                    own ? R.color.own : R.color.text);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            top.addView(name, Ui.weight());
            TextView dbm = Ui.text(a, n.rssi + " dBm", 15, R.color.text);
            dbm.setTypeface(Typeface.DEFAULT_BOLD);
            dbm.setTextColor(Ui.levelColor(a, CellMath.rssiLevel(n.rssi)));
            top.addView(dbm);
            row.addView(top);
            String gen = n.standard.isEmpty() || n.standard.equals("0") ? "" : app.wifianalyzer.data.Lang.fw(a, "　Wi-Fi ") + n.standard;
            String sec = Texts.security(a, Security.kind(n.caps)) + (worst >= 3 ? " ⚠" : worst == 2 ? " !" : "");
            TextView info = Ui.note(a, a.getString(R.string.net_row, WifiMath.channel(n.freq), n.width, gen, sec, n.bssid));
            if (worst >= 2) info.setTextColor(a.getColor(worst >= 3 ? R.color.bad : R.color.warn));
            row.addView(info);
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> detail(n));
            row.setContentDescription(name.getText() + app.wifianalyzer.data.Lang.fw(a, "，") + n.rssi + " dBm");
            table.addView(row);
        }
    }

    private void detail(WifiMath.Net n) {
        StringBuilder b = new StringBuilder();
        b.append(app.wifianalyzer.data.Lang.fw(a, "BSSID：")).append(n.bssid);
        b.append('\n').append(a.getString(R.string.conn_channel, n.freq, WifiMath.channel(n.freq), String.valueOf(n.width)));
        b.append('\n').append(n.rssi).append(app.wifianalyzer.data.Lang.fw(a, " dBm（")).append(Texts.level(a, CellMath.rssiLevel(n.rssi))).append(app.wifianalyzer.data.Lang.fw(a, "）"));
        b.append('\n').append(a.getString(R.string.sec_label, Texts.security(a, Security.kind(n.caps))));
        for (Security.Issue i : Security.issues(n.caps)) b.append("\n• ").append(Texts.issue(a, i));
        if (WifiMath.band(n.freq) == WifiMath.BAND_5 && WifiMath.dfs(WifiMath.channel(n.freq)))
            b.append('\n').append(a.getString(R.string.dfs_note));
        b.append("\n\n").append(n.caps);
        new AlertDialog.Builder(a).setTitle(n.hidden ? a.getString(R.string.hidden_name) : n.ssid).setMessage(b)
                .setPositiveButton(R.string.ok, null).show();
    }

    private void export() {
        if (nets.isEmpty()) { Ui.message(a, a.getString(R.string.export_csv), a.getString(R.string.no_scan_data)); return; }
        StringBuilder b = new StringBuilder(Csv.line("time", "ssid", "bssid", "rssi_dbm", "freq_mhz", "channel", "width_mhz",
                "center_mhz", "wifi_generation", "security", "capabilities"));
        String t = Fmt.iso(System.currentTimeMillis());
        for (WifiMath.Net n : nets)
            b.append(Csv.line(t, Csv.spreadsheetText(n.ssid), Csv.spreadsheetText(n.bssid), n.rssi, n.freq,
                    WifiMath.channel(n.freq), n.width, n.center, n.standard,
                    Security.kind(n.caps).name(), Csv.spreadsheetText(n.caps)));
        DocumentExport.text(a, "text/csv", "wifi-scan-" + Fmt.fileStamp(System.currentTimeMillis()) + ".csv",
                R.string.export_csv, b.toString(), true);
    }
}
