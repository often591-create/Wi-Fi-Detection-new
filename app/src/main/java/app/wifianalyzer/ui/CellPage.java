package app.wifianalyzer.ui;

import android.Manifest;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.wifianalyzer.R;
import app.wifianalyzer.core.CellMath;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.net.CellReader;
import app.wifianalyzer.service.RecordService;
import app.wifianalyzer.ui.view.LineChart;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Mobile network of SIM 1 or 2: operator, serving cell, signal with rating, neighbours, recording. */
final class CellPage extends Page {
    private final Button[] sims = new Button[2];
    private TextView operator, serving, signal, neighbours, rating;
    private LineChart chart;
    private Button record;
    private int slot;
    private boolean reading;
    private final List<Integer>[] history = newHistory();
    private CellReader.Snapshot last;

    @SuppressWarnings("unchecked")
    private static List<Integer>[] newHistory() { return new List[]{new ArrayList<Integer>(), new ArrayList<Integer>()}; }

    CellPage(MainActivity a) { super(a); }

    @Override View build() {
        LinearLayout page = Ui.page(a);
        LinearLayout bar = Ui.row(a);
        for (int i = 0; i < 2; i++) {
            final int n = i;
            sims[i] = Ui.button(a, a.getString(R.string.sim_n, i + 1), v -> select(n));
            bar.addView(sims[i], Ui.weight());
        }
        page.addView(bar);
        operator = Ui.body(a, "");
        Ui.card(page, a.getString(R.string.cell_operator)).addView(operator);
        serving = Ui.body(a, "");
        serving.setTextIsSelectable(true);
        Ui.card(page, a.getString(R.string.cell_serving)).addView(serving);
        LinearLayout sig = Ui.card(page, a.getString(R.string.cell_signal));
        rating = Ui.big(a);
        rating.setTextSize(26);
        sig.addView(rating);
        signal = Ui.body(a, "");
        sig.addView(signal);
        chart = new LineChart(a).scale(-140, -60, 20).window(300).emptyText(a.getString(R.string.cell_waiting));
        sig.addView(chart, Ui.match(Ui.dp(a, 160)));
        sig.addView(Ui.note(a, a.getString(R.string.rsrp_legend)));
        record = Ui.primary(a, "", v -> toggleRecord());
        sig.addView(record);
        neighbours = Ui.body(a, "");
        LinearLayout nb = Ui.card(page, a.getString(R.string.cell_neighbours));
        nb.addView(neighbours);
        if (!app.wifianalyzer.data.Prefs.pro(a)) nb.setVisibility(View.GONE);
        page.addView(Ui.pair(a, Ui.button(a, a.getString(R.string.share_state), v -> share()),
                Ui.button(a, a.getString(R.string.open_history), v -> a.startActivity(new android.content.Intent(a, HistoryActivity.class)))));
        return Ui.scroll(page);
    }

    private void select(int n) {
        CellReader.unwatch(slot);
        slot = n;
        last = null;
        CellReader.watch(a, slot);
        render();
        read();
    }

    @Override void shown() {
        if (!CellReader.permitted(a) && !a.askedPermissions("cell.read")) {
            Bundle args = new Bundle();
            args.putInt("slot", slot);
            a.ask(new String[]{Manifest.permission.READ_PHONE_STATE, Manifest.permission.ACCESS_FINE_LOCATION},
                    R.string.why_cell, "cell.read", args);
        } else {
            CellReader.watch(a, slot);
            read();
        }
        render();
    }

    @Override void hidden() { CellReader.unwatch(slot); }

    @Override void tick() {
        boolean rec = RecordService.running && RecordService.slot == slot && !Store.WIFI.equals(RecordService.kind);
        if (rec && RecordService.lastCell != null) {
            last = RecordService.lastCell;
            add(last);
            render();
        } else if (!reading) {
            read();
        }
        record.setText(rec ? R.string.record_stop : R.string.record_cell);
        record.setEnabled(rec || !RecordService.running);
    }

    private void read() {
        reading = true;
        final int s = slot;
        CellReader.read(a, s, snap -> {
            reading = false;
            if (s != slot) return;
            last = snap;
            add(snap);
            render();
        });
    }

    private void add(CellReader.Snapshot s) {
        List<Integer> h = history[slot];
        h.add(s.rsrp == null ? -999 : s.rsrp);
        if (h.size() > 900) h.remove(0);
    }

    private void render() {
        if (operator == null) return;
        for (int i = 0; i < 2; i++) sims[i].setTextColor(a.getColor(i == slot ? R.color.accent : R.color.text));
        chart.set(history[slot], -998);
        CellReader.Snapshot s = last;
        if (s == null) { operator.setText(R.string.cell_waiting); return; }
        if (s.problem != null) {
            int msg = "no_sim".equals(s.problem) ? R.string.cell_no_sim
                    : "no_permission".equals(s.problem) ? R.string.why_cell : R.string.cell_failed;
            operator.setText(msg);
            serving.setText("");
            signal.setText("");
            rating.setText("");
            neighbours.setText("");
            return;
        }
        operator.setText(a.getString(R.string.cell_operator_text, Texts.operator(a, s.simOperator, ""),
                Texts.operator(a, s.netOperator, s.plmn), s.plmn.length() > 3 ? s.plmn.substring(0, 3) : "-",
                s.plmn.length() > 3 ? s.plmn.substring(3) : "-"));
        StringBuilder b = new StringBuilder(a.getString(R.string.cell_data_type, Texts.network(a, s.dataType, s.nrNsa)));
        if (s.type.isEmpty()) {
            b.append('\n').append(a.getString(R.string.cell_no_serving));
        } else {
            b.append('\n').append(a.getString(R.string.cell_type, s.type));
            line(b, "PCI", s.pci);
            line(b, s.type.equals("LTE") || s.type.equals("NR") ? "TAC" : "LAC", s.area);
            if (!s.cellId.isEmpty()) b.append('\n').append(s.type.equals("NR") ? app.wifianalyzer.data.Lang.fw(a, "NCI：") : app.wifianalyzer.data.Lang.fw(a, "CI：")).append(s.cellId);
            line(b, s.type.equals("NR") ? "NR-ARFCN" : s.type.equals("LTE") ? "EARFCN" : "ARFCN", s.channel);
            if (!s.band.isEmpty()) b.append('\n').append(a.getString(R.string.cell_band, s.band));
            if (!s.freq.isEmpty())
                b.append('\n').append(a.getString(s.freqDownOnly ? R.string.cell_freq_dl : R.string.cell_freq, s.freq));
            if (s.bandwidthMhz != null) b.append('\n').append(a.getString(R.string.cell_bandwidth, s.bandwidthMhz));
        }
        if (!Double.isNaN(s.lat))
            b.append('\n').append(a.getString(R.string.cell_location, String.format(Locale.US, "%.5f, %.5f", s.lat, s.lon),
                    s.locationAgeMs / 60000));
        if (s.ageMs >= 0) b.append('\n').append(a.getString(R.string.cell_age, Fmt.one(s.ageMs / 1000.0)));
        if (Build.VERSION.SDK_INT < 29) b.append('\n').append(a.getString(R.string.cell_old_android));
        serving.setText(b);
        if (s.rsrp != null) {
            int level = CellMath.rsrpLevel(s.rsrp);
            rating.setText("RSRP " + s.rsrp + "  " + Texts.level(a, level));
            rating.setTextColor(Ui.levelColor(a, level));
        } else {
            rating.setText(s.dbm == null ? "-" : s.dbm + " dBm");
            rating.setTextColor(a.getColor(R.color.text));
        }
        signal.setText(a.getString(R.string.cell_signal_text, show(s.rssi), show(s.rsrp), show(s.rsrq),
                s.sinr == null ? "-" : Fmt.one(s.sinr)));
        StringBuilder nb = new StringBuilder();
        for (CellReader.Neighbour n : s.neighbours)
            nb.append(n.type).append(app.wifianalyzer.data.Lang.fw(a, "　PCI ")).append(show(n.pci)).append(app.wifianalyzer.data.Lang.fw(a, "　")).append(a.getString(R.string.cell_channel_short))
                    .append(' ').append(show(n.channel)).append(app.wifianalyzer.data.Lang.fw(a, "　")).append(show(n.dbm)).append(" dBm\n");
        neighbours.setText(nb.length() == 0 ? a.getString(R.string.cell_no_neighbours) : nb.toString().trim());
    }

    private static String show(Integer v) { return v == null ? "-" : String.valueOf(v); }

    private void line(StringBuilder b, String name, Integer v) {
        if (v != null) b.append('\n').append(name).append(app.wifianalyzer.data.Lang.fw(a, "：")).append(v);
    }

    private void toggleRecord() {
        if (RecordService.running) {
            RecordService.stop(a);
            return;
        }
        List<String> need = new ArrayList<>();
        need.add(Manifest.permission.READ_PHONE_STATE);
        need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS);
        Bundle args = new Bundle();
        args.putInt("slot", slot);
        a.ask(need.toArray(new String[0]), R.string.why_record, "cell.record", args);
    }

    void permissionsComplete(String operation, Bundle args) {
        int selected = Math.max(0, Math.min(1, args.getInt("slot")));
        if ("cell.read".equals(operation)) {
            if (slot != selected) { CellReader.unwatch(slot); slot = selected; last = null; }
            if (CellReader.permitted(a)) CellReader.watch(a, slot);
            read(); // The denied case renders the existing permission explanation, without reasking.
        } else if ("cell.record".equals(operation)) {
            if (!CellReader.permitted(a)) {
                Ui.message(a, a.getString(R.string.permission_title), a.getString(R.string.why_cell));
                return;
            }
            if (!RecordService.running)
                RecordService.start(a, selected == 0 ? Store.CELL1 : Store.CELL2, null, null, null, selected);
        }
    }

    private void share() {
        List<String> names = new ArrayList<>();
        Share.text(a, a.getString(R.string.sim_n, slot + 1) + "\n" + operator.getText() + "\n\n" + serving.getText() + "\n\n"
                + rating.getText() + "\n" + signal.getText() + "\n\n" + a.getString(R.string.cell_neighbours) + "\n"
                + neighbours.getText(), names);
    }
}
