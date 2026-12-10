package app.wifianalyzer.ui;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Build;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Compare;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.data.Json;
import app.wifianalyzer.data.Prefs;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.net.NetInfo;
import app.wifianalyzer.net.NetTools;
import app.wifianalyzer.net.Probe;
import app.wifianalyzer.net.SpeedTest;
import app.wifianalyzer.service.ObserveService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/** In-use analysis, network tools, devices on the network, and links to the other screens. */
final class ToolsPage extends Page {
    private Button observe, cancel;
    private TextView observeText, out, devices, wiredText, liveText;
    private android.widget.ProgressBar bar;
    // Written by worker threads, applied to the screen only by refreshLog(): one writer, so nothing flickers.
    private volatile String live = "";
    private volatile int barValue = -1;
    private String shownLog = "";
    private String shownWired = "";
    private AtomicBoolean cancelled = new AtomicBoolean();
    private volatile boolean busy;
    private int taskGeneration;
    private String shownObserve = "";
    private boolean loadingObserve;
    private final List<View> toolButtons = new ArrayList<>();

    ToolsPage(MainActivity a) { super(a); }

    @Override View build() {
        LinearLayout page = Ui.page(a);
        LinearLayout wc = Ui.card(page, a.getString(R.string.wired_card));
        wiredText = Ui.body(a, "");
        wiredText.setTextIsSelectable(true);
        wc.addView(wiredText);
        Button compare = Ui.primary(a, a.getString(R.string.compare_button), v -> compare());
        toolButtons.add(compare);
        wc.addView(compare);
        wc.addView(Ui.note(a, a.getString(R.string.wired_note)));

        LinearLayout ob = Ui.card(page, a.getString(R.string.observe_card));
        ob.addView(Ui.note(a, a.getString(R.string.observe_how)));
        observe = Ui.primary(a, "", v -> toggleObserve());
        ob.addView(observe);
        observeText = Ui.body(a, "");
        observeText.setTextIsSelectable(true);
        ob.addView(observeText);
        ob.addView(Ui.button(a, a.getString(R.string.share_result), v -> {
            String s = observeText.getText().toString();
            if (!s.isEmpty()) Share.text(a, s, null);
        }));

        LinearLayout tools = Ui.card(page, a.getString(R.string.tools_card));
        if (Prefs.pro(a)) {
            addPair(tools, R.string.tool_ping, v -> ping(), R.string.tool_trace, v -> trace());
            addPair(tools, R.string.tool_dns, v -> dnsBench(), R.string.tool_port, v -> port());
            addPair(tools, R.string.tool_mtu, v -> mtu(), R.string.tool_ipv6, v -> ipv6());
        }
        Button speed = Ui.button(a, a.getString(R.string.tool_speed), v -> speedTest());
        toolButtons.add(speed);
        tools.addView(speed);
        cancel = Ui.button(a, a.getString(R.string.stop), v -> cancelled.set(true));
        cancel.setVisibility(View.GONE);
        tools.addView(cancel);
        bar = new android.widget.ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setVisibility(View.GONE);
        tools.addView(bar);
        liveText = Ui.body(a, "");
        liveText.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        liveText.setVisibility(View.GONE);
        tools.addView(liveText);
        out = Ui.body(a, a.getString(R.string.tools_hint));
        out.setTextIsSelectable(true);
        out.setTypeface(android.graphics.Typeface.MONOSPACE);
        tools.addView(out);

        LinearLayout dev = Ui.card(page, a.getString(R.string.devices_card));
        Button scan = Ui.button(a, a.getString(R.string.devices_scan), v -> findDevices());
        toolButtons.add(scan);
        dev.addView(scan);
        devices = Ui.body(a, a.getString(R.string.devices_note));
        dev.addView(devices);

        LinearLayout more = Ui.card(page, a.getString(R.string.more_card));
        more.addView(Ui.button(a, a.getString(R.string.download_mode), v -> a.startActivity(new Intent(a, DownloadActivity.class))));
        CheckBox latency = new CheckBox(a);
        latency.setText(R.string.low_latency);
        latency.setTextColor(a.getColor(R.color.text));
        latency.setChecked(Prefs.lowLatency(a));
        latency.setOnCheckedChangeListener((b, on) -> { Prefs.put(a, "lowLatency", on); a.lowLatency(true); });
        more.addView(latency);
        more.addView(Ui.note(a, a.getString(R.string.low_latency_note)));
        more.addView(Ui.pair(a, Ui.button(a, a.getString(R.string.open_history), v -> a.startActivity(new Intent(a, HistoryActivity.class))),
                Ui.button(a, a.getString(R.string.settings), v -> a.startActivity(new Intent(a, SettingsActivity.class)))));
        more.addView(Ui.button(a, a.getString(R.string.about), v -> a.startActivity(new Intent(a, AboutActivity.class))));
        LinearLayout mode = Ui.card(page, a.getString(R.string.mode_title));
        mode.addView(Ui.body(a, a.getString(Prefs.pro(a) ? R.string.mode_now_pro : R.string.mode_now_simple)));
        mode.addView(Ui.button(a, a.getString(Prefs.pro(a) ? R.string.mode_to_simple : R.string.mode_to_pro),
                v -> a.setMode(!Prefs.pro(a))));
        return Ui.scroll(page);
    }

    private void addPair(LinearLayout parent, int t1, View.OnClickListener l1, int t2, View.OnClickListener l2) {
        Button b1 = Ui.button(a, a.getString(t1), l1), b2 = Ui.button(a, a.getString(t2), l2);
        toolButtons.add(b1);
        toolButtons.add(b2);
        parent.addView(Ui.pair(a, b1, b2));
    }

    @Override void shown() { tick(); }

    @Override void tick() {
        String w = wiredStatus();
        if (!w.equals(shownWired)) { shownWired = w; wiredText.setText(w); }
        boolean pending = ObserveService.hasPending(a);
        observe.setEnabled(!ObserveService.saving);
        observe.setText(ObserveService.saving ? R.string.observe_saving : ObserveService.running ? R.string.observe_finish
                : pending ? R.string.observe_retry_save : R.string.observe_start);
        if (ObserveService.running) {
            show(ObserveService.live);
        } else if (pending) {
            show(a.getString(ObserveService.pendingDurable(a) ? R.string.observe_save_failed : R.string.observe_save_failed_memory)
                    + "\n\n" + Texts.observeReport(a, ObserveService.pendingSummary(a)));
        } else if (shownObserve.isEmpty() || ObserveService.lastSession >= 0) {
            if (loadingObserve) return;
            loadingObserve = true;
            final long completed = ObserveService.lastSession;
            new Thread(() -> {
                String result;
                try {
                    List<Store.Session> s = Store.sessions(a, Store.OBSERVE, 1);
                    result = s.isEmpty() ? a.getString(R.string.observe_none)
                            : Fmt.dateTime(s.get(0).started) + "\n" + Texts.observeReport(a, s.get(0).summary);
                } catch (RuntimeException e) { result = a.getString(R.string.observe_load_failed); }
                final String text = result;
                a.runOnUiThread(() -> {
                    loadingObserve = false;
                    if (a.isDestroyed() || ObserveService.running || ObserveService.hasPending(a)
                            || ObserveService.lastSession != completed) return;
                    ObserveService.lastSession = -1;
                    show(text);
                });
            }).start();
        }
    }

    private void show(String text) {
        if (text.equals(shownObserve)) return;   // keep any text selection
        shownObserve = text;
        observeText.setText(text);
    }

    private void toggleObserve() {
        if (ObserveService.saving) return;
        if (ObserveService.running) {
            ObserveService.finish(a);
            return;
        }
        if (ObserveService.hasPending(a)) {
            ObserveService.retrySave(a);
            tick();
            return;
        }
        List<String> need = new ArrayList<>();
        need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS);
        a.ask(need.toArray(new String[0]), R.string.why_observe, "tools.observe", null);
    }

    void permissionsComplete() {
        if (!a.has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            Ui.message(a, a.getString(R.string.permission_title), a.getString(R.string.why_observe));
            return;
        }
        if (!ObserveService.running) {
            if (ObserveService.hasPending(a)) ObserveService.retrySave(a);
            else ObserveService.start(a);
        }
        shownObserve = "";
    }

    // ---------- tools ----------

    interface Job { void run(StringBuilder log, AtomicBoolean cancel) throws Exception; }

    /** Runs a tool in the background, streaming its log into the output box. */
    private void run(String title, Job job) {
        if (busy) return;
        busy = true;
        final int generation = ++taskGeneration;
        final AtomicBoolean taskCancel = new AtomicBoolean();
        cancelled = taskCancel;
        for (View b : toolButtons) b.setEnabled(false);
        cancel.setVisibility(View.VISIBLE);
        final StringBuilder log = new StringBuilder(title).append('\n');
        live = "";
        barValue = -1;
        shownLog = log.toString();
        out.setText(shownLog);
        new Thread(() -> {
            try {
                job.run(log, taskCancel);
            } catch (Exception e) {
                synchronized (log) { log.append(a.getString(R.string.tool_error, e.getClass().getSimpleName())); }
            }
            a.runOnUiThread(() -> {
                if (generation != taskGeneration) return;
                busy = false;
                for (View b : toolButtons) b.setEnabled(true);
                cancel.setVisibility(View.GONE);
                bar.setVisibility(View.GONE);
                liveText.setVisibility(View.GONE);
                barValue = -1;
                live = "";
                synchronized (log) { shownLog = log.toString(); }
                out.setText(shownLog);
            });
        }, "tool").start();
        refreshLog(log, generation);
    }

    private void refreshLog(StringBuilder log, int generation) {
        if (!busy || generation != taskGeneration) return;
        String text;
        synchronized (log) { text = log.toString(); }
        // Only touch the selectable log when its text really changed, so a selection is not reset every tick.
        if (!text.equals(shownLog)) { shownLog = text; out.setText(text); }
        int v = barValue;
        if (v >= 0) {
            bar.setVisibility(View.VISIBLE);
            bar.setProgress(v);
            liveText.setVisibility(View.VISIBLE);
            String l = live;
            if (!l.contentEquals(liveText.getText())) liveText.setText(l);
        }
        out.postDelayed(() -> refreshLog(log, generation), 400);
    }

    /** Live progress line and bar (0..1) for a running tool; shown by refreshLog(). */
    private void progress(int phase, double mbps, double phaseFraction) {
        double overall = phase == SpeedTest.PHASE_LATENCY ? 0 : phase == SpeedTest.PHASE_DOWN ? 0.05 + phaseFraction * 0.5
                : 0.55 + phaseFraction * 0.45;
        String label = a.getString(phase == SpeedTest.PHASE_LATENCY ? R.string.speed_latency
                : phase == SpeedTest.PHASE_DOWN ? R.string.speed_down : R.string.speed_up);
        live = phase == SpeedTest.PHASE_LATENCY ? label
                : label + "  " + Fmt.mbps(mbps * 1e6) + "  " + Math.round(overall * 100) + "%";
        barValue = (int) Math.round(Math.max(0, Math.min(1, overall)) * 100);
    }

    private static void add(StringBuilder log, String line) {
        synchronized (log) { log.append(line).append('\n'); }
    }

    private String defaultTarget() { return Prefs.targets(a).get(0); }

    private void ping() {
        Ui.input(a, a.getString(R.string.tool_ping), a.getString(R.string.host_hint), defaultTarget(), false, host -> {
            if (host.isEmpty()) return;
            run(a.getString(R.string.tool_ping) + " " + host, (log, cancelled) -> {
                double[] r = NetTools.probe(host, 20);
                if (r == null) add(log, a.getString(R.string.tool_cannot_run));
                else if (r[1] < 0) add(log, a.getString(R.string.no_answer) + app.wifianalyzer.data.Lang.fw(a, "（") + Fmt.pct(r[0]) + app.wifianalyzer.data.Lang.fw(a, "）"));
                else add(log, a.getString(R.string.measure, Fmt.ms(r[1]), Fmt.ms(r[2]), Fmt.pct(r[0])) + a.getString(R.string.samples_suffix, 20));
            });
        });
    }

    private void trace() {
        Ui.input(a, a.getString(R.string.tool_trace), a.getString(R.string.host_hint), "8.8.8.8", false, host -> {
            if (host.isEmpty()) return;
            run(a.getString(R.string.tool_trace) + " " + host, (log, cancelled) -> {
                boolean ok = NetTools.traceroute(host, (ttl, address, ms) ->
                        add(log, String.format(java.util.Locale.US, "%2d  %-16s %s", ttl, address.isEmpty() ? "*" : address,
                                ms.isEmpty() ? "" : ms + " ms")), cancelled);
                if (!ok) add(log, a.getString(R.string.tool_cannot_run));
                add(log, a.getString(R.string.trace_note));
            });
        });
    }

    private void dnsBench() {
        run(a.getString(R.string.tool_dns), (log, cancelled) -> {
            NetInfo.Link l = NetInfo.link(a);
            Map<String, String> servers = new java.util.LinkedHashMap<>();
            if (l != null) for (String s : l.dns.split(" ")) if (!s.isEmpty() && !s.contains(":")) servers.put(s, a.getString(R.string.dns_current));
            servers.put("168.95.1.1", "HiNet");
            servers.put("101.101.101.101", "Quad101 (TWNIC)");
            servers.put("8.8.8.8", "Google");
            servers.put("1.1.1.1", "Cloudflare");
            servers.put("9.9.9.9", "Quad9");
            List<String> hosts = Prefs.dnsHosts(a);
            List<Object[]> rows = new ArrayList<>();
            for (Map.Entry<String, String> e : servers.entrySet()) {
                if (cancelled.get()) break;
                List<Long> times = new ArrayList<>();
                int fails = 0;
                for (int round = 0; round < 2 && !cancelled.get(); round++)
                    for (String h : hosts) {
                        if (cancelled.get()) break;
                        long[] r = NetTools.dns(NetInfo.wifiNetwork(a), e.getKey(), h);
                        if (r[0] >= 0 && r[1] == 0) times.add(r[0]); else fails++;
                    }
                Collections.sort(times);
                long median = times.isEmpty() ? -1 : times.get(times.size() / 2);
                rows.add(new Object[]{median < 0 ? Long.MAX_VALUE : median, e.getKey(), e.getValue(), fails});
                add(log, String.format(java.util.Locale.US, "%-16s %-16s %s%s", e.getKey(), e.getValue(), Fmt.ms(median),
                        fails > 0 ? "  " + a.getString(R.string.dns_fails, fails) : ""));
            }
            Collections.sort(rows, (x, y) -> Long.compare((Long) x[0], (Long) y[0]));
            if (!rows.isEmpty() && (Long) rows.get(0)[0] != Long.MAX_VALUE)
                add(log, "\n" + a.getString(R.string.dns_best, rows.get(0)[1], rows.get(0)[2]));
            add(log, a.getString(R.string.dns_note));
        });
    }

    private void port() {
        Ui.input(a, a.getString(R.string.tool_port), "192.168.1.1:80", null, false, text -> {
            int i = text.lastIndexOf(':');
            if (i <= 0) return;
            String host = text.substring(0, i);
            int port;
            try {
                port = Integer.parseInt(text.substring(i + 1));
            } catch (NumberFormatException e) {
                return;
            }
            run(a.getString(R.string.tool_port) + " " + text, (log, cancelled) -> {
                long open = NetTools.tcp(null, host, port, 3000, false);
                long any = open >= 0 ? open : NetTools.tcp(null, host, port, 3000, true);
                add(log, open >= 0 ? a.getString(R.string.port_open, Fmt.ms(open))
                        : any >= 0 ? a.getString(R.string.port_closed) : a.getString(R.string.port_filtered));
            });
        });
    }

    private void mtu() {
        run(a.getString(R.string.tool_mtu), (log, cancelled) -> {
            int m = NetTools.mtu(defaultTarget());
            add(log, m < 0 ? a.getString(R.string.mtu_unknown) : a.getString(R.string.mtu_result, m));
            if (m > 0 && m < 1500) add(log, a.getString(R.string.mtu_low));
        });
    }

    private void ipv6() {
        run(a.getString(R.string.tool_ipv6), (log, cancelled) -> {
            NetInfo.Link l = NetInfo.link(a);
            add(log, l != null && l.ipv6Global ? a.getString(R.string.ipv6_addr, l.ipv6) : a.getString(R.string.ipv6_no_addr));
            long cf = NetTools.tcp(NetInfo.wifiNetwork(a), "2606:4700:4700::1111", 443, 3000, false);
            long gg = NetTools.tcp(NetInfo.wifiNetwork(a), "2001:4860:4860::8888", 443, 3000, false);
            add(log, app.wifianalyzer.data.Lang.fw(a, "Cloudflare IPv6：") + (cf >= 0 ? Fmt.ms(cf) : a.getString(R.string.unreachable)));
            add(log, app.wifianalyzer.data.Lang.fw(a, "Google IPv6：") + (gg >= 0 ? Fmt.ms(gg) : a.getString(R.string.unreachable)));
            add(log, a.getString(cf >= 0 || gg >= 0 ? R.string.ipv6_ok : R.string.ipv6_none));
        });
    }

    /** Below this the transfer effectively did not happen. */
    private static final double STALLED_MBPS = 0.05;

    private static String speed(double mbps) { return mbps < 0 ? "-" : Fmt.mbps(mbps * 1e6); }

    private void speedTest() {
        boolean metered = NetInfo.metered(a);
        new AlertDialog.Builder(a).setTitle(R.string.tool_speed)
                .setMessage(a.getString(metered ? R.string.speed_warn_metered : R.string.speed_warn, Prefs.speedServer(a)))
                .setPositiveButton(R.string.start, (d, w) -> run(a.getString(R.string.tool_speed), (log, cancelled) -> {
                    final int via = NetInfo.via(a);
                    add(log, a.getString(via == NetInfo.VIA_WIFI ? R.string.speed_via_wifi
                            : via == NetInfo.VIA_CELL ? R.string.speed_via_cell
                            : via == NetInfo.VIA_ETHERNET ? R.string.speed_via_eth : R.string.speed_via_other));
                    SpeedTest.Result r = SpeedTest.run(Prefs.speedServer(a), null, this::progress, cancelled);
                    if (r.error != null) {
                        add(log, a.getString(R.string.speed_failed));
                        return;
                    }
                    if (cancelled.get()) { add(log, a.getString(R.string.tool_cancelled)); return; }
                    add(log, a.getString(R.string.speed_result, Fmt.ms(r.idleMs), speed(r.downMbps), Fmt.ms(r.downLoadedMs),
                            speed(r.upMbps), Fmt.ms(r.upLoadedMs), Fmt.size(r.bytes)));
                    if (r.downMbps < STALLED_MBPS) add(log, a.getString(R.string.speed_down_stalled));
                    if (r.upMbps < STALLED_MBPS) add(log, a.getString(R.string.speed_up_stalled));
                    // The router advice only makes sense when the line measured is the Wi-Fi/wired one.
                    if (via != NetInfo.VIA_CELL && r.downLoadedMs > 0 && r.idleMs > 0 && r.downLoadedMs - r.idleMs > 100)
                        add(log, a.getString(R.string.speed_bloat));
                    JSONObject o = Json.obj();
                    Json.put(o, "idle", r.idleMs);
                    Json.put(o, "down", r.downMbps);
                    Json.put(o, "up", r.upMbps);
                    Json.put(o, "downLoaded", r.downLoadedMs);
                    Json.put(o, "upLoaded", r.upLoadedMs);
                    Json.put(o, "text", log.toString());
                    saveResult(log, null, o);
                }))
                .setNegativeButton(R.string.cancel, null).show();
    }

    // ---------- wired ----------

    private String wiredStatus() {
        NetInfo.Wired w = NetInfo.wired(a);
        if (w == null) return a.getString(R.string.wired_none);
        NetInfo.Link l = w.link;
        return a.getString(R.string.wired_status, w.iface.isEmpty() ? "-" : w.iface,
                l == null || l.ip == null ? "-" : l.ip + "/" + l.prefix,
                l == null || l.gateway == null ? "-" : l.gateway, l == null || l.dns.isEmpty() ? "-" : l.dns,
                w.mbps > 0 ? w.mbps + " Mbps" : a.getString(R.string.not_provided),
                a.getString(w.validated ? R.string.wired_ok : R.string.wired_no_internet));
    }

    private void compare() {
        if (NetInfo.ethernetNetwork(a) == null || NetInfo.wifiNetwork(a) == null) {
            Ui.message(a, a.getString(R.string.compare_button), a.getString(R.string.compare_need_both));
            return;
        }
        String plan = Prefs.get(a).getString("planMbps", "");
        Ui.input(a, a.getString(R.string.compare_plan_title), a.getString(R.string.compare_plan_hint), plan, true, text -> {
            Prefs.get(a).edit().putString("planMbps", text.trim()).apply();
            double planMbps;
            try {
                planMbps = text.trim().isEmpty() ? 0 : Double.parseDouble(text.trim());
            } catch (NumberFormatException e) {
                planMbps = 0;
            }
            final double p = planMbps;
            run(a.getString(R.string.compare_button), (log, cancelled) -> {
                add(log, a.getString(R.string.compare_running));
                Compare.Leg wired = leg(log, R.string.compare_leg_wired, NetInfo.ethernetNetwork(a), cancelled);
                if (cancelled.get()) return;
                Compare.Leg wifi = leg(log, R.string.compare_leg_wifi, NetInfo.wifiNetwork(a), cancelled);
                if (cancelled.get()) return;
                List<Compare.Verdict> v = Compare.judge(wired, wifi, p);
                add(log, "\n" + a.getString(R.string.compare_result));
                for (Compare.Verdict x : v) add(log, "• " + Texts.verdict(a, x));
                JSONObject o = Json.obj();
                Json.put(o, "down", wifi.down);
                Json.put(o, "up", wifi.up);
                Json.put(o, "wiredDown", wired.down);
                Json.put(o, "wiredUp", wired.up);
                Json.put(o, "text", log.toString());
                saveResult(log, a.getString(R.string.kind_compare), o);
            });
        });
    }

    private Compare.Leg leg(StringBuilder log, int name, android.net.Network n, AtomicBoolean cancelled) {
        add(log, "\n" + a.getString(name));
        Compare.Leg l = Probe.leg(a, n, this::progress, cancelled);
        if (!l.ok) {
            add(log, a.getString(R.string.unreachable));
            return l;
        }
        add(log, a.getString(R.string.compare_leg_line, l.gwMs < 0 ? "-" : a.getString(R.string.measure, Fmt.ms(l.gwMs),
                        Fmt.ms(l.gwJitter), Fmt.pct(l.gwLoss)),
                a.getString(R.string.measure, Fmt.ms(l.extMs), Fmt.ms(l.extJitter), Fmt.pct(l.extLoss)),
                l.down < 0 ? "-" : Fmt.mbps(l.down * 1e6), l.up < 0 ? "-" : Fmt.mbps(l.up * 1e6), Fmt.ms(l.loadedMs)));
        return l;
    }

    private void saveResult(StringBuilder log, String title, JSONObject summary) {
        boolean saved;
        try { saved = Store.addSession(a, Store.SPEED, System.currentTimeMillis(), System.currentTimeMillis(), title, summary.toString()) >= 0; }
        catch (RuntimeException e) { saved = false; }
        if (!saved) add(log, a.getString(R.string.result_not_saved));
    }

    // ---------- devices ----------

    private void findDevices() {
        final NetInfo.Link l = NetInfo.link(a);
        if (l == null || l.ip == null) { devices.setText(R.string.connect_wifi_first); return; }
        final String network = NetInfo.networkKey(a);
        // Lists saved by older versions used a coarser key; move this network's list over once.
        new Thread(() -> Store.migrateDevices(a, NetInfo.legacyNetworkKey(a), network)).start();
        run(a.getString(R.string.devices_scan), (log, cancelled) -> {
            String base = l.ip.substring(0, l.ip.lastIndexOf('.') + 1);
            add(log, a.getString(R.string.devices_range, base));
            Map<Integer, String> found = Collections.synchronizedMap(new TreeMap<>());
            ExecutorService pool = Executors.newFixedThreadPool(32);
            for (int i = 1; i < 255; i++) {
                final int host = i;
                pool.execute(() -> {
                    if (cancelled.get()) return;
                    String ip = base + host;
                    if (ip.equals(l.ip)) found.put(host, "");
                    else if (ip.equals(l.gateway) || NetTools.alive(ip)) found.put(host, NetTools.name(ip));
                });
            }
            pool.shutdown();
            if (!pool.awaitTermination(120, TimeUnit.SECONDS)) {
                cancelled.set(true);
                pool.shutdownNow();
            }
            List<String> fresh = new ArrayList<>();
            synchronized (found) {
                for (Map.Entry<Integer, String> e : found.entrySet())
                    if (Store.seeDevice(a, network, base + e.getKey(), e.getValue())) fresh.add(base + e.getKey());
            }
            final List<String> newOnes = fresh;
            a.runOnUiThread(() -> showDevices(network, l, newOnes));
            add(log, a.getString(R.string.devices_found, found.size()));
        });
    }

    private void showDevices(String network, NetInfo.Link l, List<String> fresh) {
        new Thread(() -> {
            List<Store.Device> list = Store.devices(a, network);
            Collections.sort(list, (x, y) -> Integer.compare(last(x.ip), last(y.ip)));
            a.runOnUiThread(() -> {
                LinearLayout box = (LinearLayout) devices.getParent();
                while (box.getChildCount() > 3) box.removeViewAt(3);
                devices.setText(a.getString(R.string.devices_summary, list.size(), fresh.size()));
                long day = System.currentTimeMillis() - 86_400_000L;
                for (Store.Device d : list) {
                    String name = d.label != null && !d.label.isEmpty() ? d.label : d.name == null ? "" : d.name;
                    String tag = d.ip.equals(l.ip) ? a.getString(R.string.this_phone) : d.ip.equals(l.gateway) ? a.getString(R.string.router)
                            : fresh.contains(d.ip) ? a.getString(R.string.new_device) : d.last < day ? a.getString(R.string.not_seen_today) : "";
                    TextView t = Ui.body(a, d.ip + "  " + name + (tag.isEmpty() ? "" : "  " + tag));
                    if (fresh.contains(d.ip)) t.setTextColor(a.getColor(R.color.warn));
                    t.setOnClickListener(v -> Ui.input(a, a.getString(R.string.device_label, d.ip), a.getString(R.string.device_label_hint),
                            d.label, false, label -> new Thread(() -> {
                                Store.labelDevice(a, network, d.ip, label);
                                a.runOnUiThread(() -> showDevices(network, l, fresh));
                            }).start()));
                    box.addView(t);
                }
                box.addView(Ui.note(a, a.getString(R.string.devices_note)));
            });
        }).start();
    }

    private static int last(String ip) {
        try {
            return Integer.parseInt(ip.substring(ip.lastIndexOf('.') + 1));
        } catch (RuntimeException e) {
            return 999;
        }
    }
}
