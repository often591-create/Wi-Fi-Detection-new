package app.wifianalyzer.ui;

import android.os.Bundle;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.data.Backup;
import app.wifianalyzer.data.Prefs;
import app.wifianalyzer.service.MonitorService;
import app.wifianalyzer.service.RecordService;

/** Test targets, privacy, retention, and backup / restore. */
public class SettingsActivity extends BaseActivity {
    private TextView targets, dns, speed, keep, report, calib;
    private Thread calibrationWorker;
    private volatile int calibrationGeneration;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout page = Ui.page(this);

        LinearLayout lg = Ui.card(page, getString(R.string.lang_title));
        final String[] names = getResources().getStringArray(R.array.lang_names);
        lg.addView(Ui.body(this, getString(R.string.lang_now, names[app.wifianalyzer.data.Lang.index(this)])));
        lg.addView(Ui.button(this, getString(R.string.edit), v -> new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.lang_title)
                .setSingleChoiceItems(names, app.wifianalyzer.data.Lang.index(this), (d, which) -> {
                    d.dismiss();
                    if (which == app.wifianalyzer.data.Lang.index(this)) return;
                    app.wifianalyzer.data.Lang.set(this, which);
                    // Reopen every screen in the new language; running services keep theirs until they restart.
                    app.wifianalyzer.service.Notify.channels(app.wifianalyzer.data.Lang.wrap(getApplicationContext()));
                    finishAffinity();
                    startActivity(new android.content.Intent(this, MainActivity.class).addFlags(
                            android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK));
                }).show()));

        LinearLayout t = Ui.card(page, getString(R.string.set_targets));
        targets = Ui.body(this, "");
        t.addView(targets);
        t.addView(Ui.button(this, getString(R.string.edit), v -> edit("targets", R.string.set_targets, Prefs.DEFAULT_TARGETS)));
        t.addView(Ui.note(this, getString(R.string.set_targets_note)));

        LinearLayout d = Ui.card(page, getString(R.string.set_dns));
        dns = Ui.body(this, "");
        d.addView(dns);
        d.addView(Ui.button(this, getString(R.string.edit), v -> edit("dnsHosts", R.string.set_dns, Prefs.DEFAULT_DNS_HOSTS)));

        LinearLayout s = Ui.card(page, getString(R.string.set_speed));
        speed = Ui.body(this, "");
        s.addView(speed);
        s.addView(Ui.button(this, getString(R.string.edit), v -> edit("speedServer", R.string.set_speed, Prefs.DEFAULT_SPEED_SERVER)));

        LinearLayout rp = Ui.card(page, getString(R.string.report_card));
        report = Ui.body(this, "");
        rp.addView(report);
        rp.addView(Ui.pair(this, Ui.button(this, getString(R.string.report_company), v -> text("rCompany", R.string.report_company)),
                Ui.button(this, getString(R.string.report_tech), v -> text("rTech", R.string.report_tech))));
        rp.addView(Ui.pair(this, Ui.button(this, getString(R.string.report_contact), v -> text("rContact", R.string.report_contact)),
                Ui.button(this, getString(R.string.report_logo), v ->
                        openDocument(new String[]{"image/*"}, "settings.logo", null))));
        rp.addView(Ui.button(this, getString(R.string.report_logo_clear), v -> {
            Prefs.get(this).edit().remove("rLogo").apply();
            refresh();
        }));

        LinearLayout cal = Ui.card(page, getString(R.string.calib_card));
        calib = Ui.body(this, "");
        cal.addView(calib);
        cal.addView(Ui.note(this, getString(R.string.calib_how)));
        cal.addView(Ui.pair(this, Ui.button(this, getString(R.string.calib_measure), v -> calibrate()),
                Ui.button(this, getString(R.string.calib_manual), v -> Ui.input(this, getString(R.string.calib_manual),
                        getString(R.string.calib_manual_hint), String.valueOf(Prefs.calibration(this)), Ui.DECIMAL,
                        this::manualCalibration))));
        cal.addView(Ui.button(this, getString(R.string.calib_clear), v -> setCalibration(0)));

        LinearLayout p = Ui.card(page, getString(R.string.set_privacy));
        CheckBox redact = new CheckBox(this);
        redact.setText(R.string.set_redact);
        redact.setTextColor(getColor(R.color.text));
        redact.setChecked(Prefs.redact(this));
        redact.setOnCheckedChangeListener((v, on) -> Prefs.put(this, "redact", on));
        p.addView(redact);
        keep = Ui.body(this, "");
        p.addView(keep);
        p.addView(Ui.button(this, getString(R.string.edit), v -> Ui.input(this, getString(R.string.set_keep), "30",
                String.valueOf(Prefs.keepDays(this)), true, x -> {
                    try {
                        int days = Math.max(1, Math.min(365, Integer.parseInt(x)));
                        Prefs.put(this, "keepDays", days);
                    } catch (NumberFormatException ignored) {
                    }
                    refresh();
                })));

        LinearLayout bk = Ui.card(page, getString(R.string.set_backup));
        bk.addView(Ui.note(this, getString(R.string.set_backup_note)));
        Button export = Ui.button(this, getString(R.string.backup_export), v -> DocumentExport.prepare(this, "application/zip",
                "wifianalyzer-backup-" + Fmt.fileStamp(System.currentTimeMillis()) + ".zip", R.string.set_backup,
                uri -> { Backup.export(this, uri); return true; }));
        Button restore = Ui.button(this, getString(R.string.backup_restore), v -> restore());
        bk.addView(Ui.pair(this, export, restore));
        content(getString(R.string.settings), true, Ui.scroll(page));
        refresh();
    }

    private void text(String key, int title) {
        Ui.input(this, getString(title), "", Prefs.get(this).getString(key, ""), false, v -> {
            Prefs.get(this).edit().putString(key, v).apply();
            refresh();
        });
    }

    private static double number(String t) {
        try {
            return Double.parseDouble(t.replace(',', '.').replace("dBm", "").trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private void setCalibration(int db) {
        if (db < -20 || db > 20) { Ui.message(this, getString(R.string.calib_card), getString(R.string.calib_range)); return; }
        Prefs.get(this).edit().putInt("calib", db).apply();
        refresh();
    }

    private void manualCalibration(String text) {
        double db = number(text);
        // Validate before rounding/casting: NaN becomes zero and huge values can wrap an int.
        if (!Double.isFinite(db) || db < -20 || db > 20) {
            Ui.message(this, getString(R.string.calib_card), getString(R.string.calib_range));
            return;
        }
        setCalibration((int) Math.round(db));
    }

    /** Reads this phone for about 6 s next to a reference device, then offers the difference as the calibration. */
    private void calibrate() {
        Ui.input(this, getString(R.string.calib_measure), getString(R.string.calib_reference_hint), null, Ui.DECIMAL, t -> {
            final double ref = number(t);
            if (Double.isNaN(ref) || ref > -10 || ref < -110) { Ui.message(this, getString(R.string.calib_card), getString(R.string.calib_bad_reference)); return; }
            calib.setText(R.string.calib_measuring);
            final int generation = ++calibrationGeneration;
            if (calibrationWorker != null) calibrationWorker.interrupt();
            calibrationWorker = new Thread(() -> {
                int sum = 0, n = 0;
                for (int i = 0; i < 8; i++) {
                    if (generation != calibrationGeneration || Thread.currentThread().isInterrupted()) return;
                    app.wifianalyzer.net.NetInfo.Conn k = app.wifianalyzer.net.NetInfo.conn(this);
                    if (k.connected && k.rssi > -127) { sum += k.rssi; n++; }
                    try { Thread.sleep(750); } catch (InterruptedException e) { return; }
                }
                final int count = n;
                final double mine = n == 0 ? Double.NaN : sum / (double) n;
                runOnUiThread(() -> {
                    if (generation != calibrationGeneration || !Ui.canShow(this)) return;
                    calibrationWorker = null;
                    refresh();
                    if (count < 4) { Ui.message(this, getString(R.string.calib_card), getString(R.string.calib_no_wifi)); return; }
                    final int db = (int) Math.round(ref - mine);
                    Ui.confirm(this, getString(R.string.calib_result, Math.round(mine), Math.round(ref), (db > 0 ? "+" : "") + db),
                            getString(R.string.calib_apply), () -> setCalibration(db));
                });
            }, "calibrate-signal");
            calibrationWorker.start();
        });
    }

    @Override protected void onDestroy() {
        calibrationGeneration++;
        if (calibrationWorker != null) calibrationWorker.interrupt();
        calibrationWorker = null;
        super.onDestroy();
    }

    private void refresh() {
        int db = Prefs.calibration(this);
        calib.setText(db == 0 ? getString(R.string.calib_none) : getString(R.string.calib_now, (db > 0 ? "+" : "") + db));
        android.content.SharedPreferences sp = Prefs.get(this);
        String unset = getString(R.string.report_unset);
        report.setText(getString(R.string.report_status, sp.getString("rCompany", "").isEmpty() ? unset : sp.getString("rCompany", ""),
                sp.getString("rTech", "").isEmpty() ? unset : sp.getString("rTech", ""),
                sp.getString("rContact", "").isEmpty() ? unset : sp.getString("rContact", ""),
                getString(sp.getString("rLogo", "").isEmpty() ? R.string.report_unset : R.string.report_logo_set)));
        targets.setText(join(Prefs.targets(this)));
        dns.setText(join(Prefs.dnsHosts(this)));
        speed.setText(Prefs.speedServer(this));
        keep.setText(getString(R.string.set_keep_value, Prefs.keepDays(this)));
    }

    private static String join(java.util.List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) b.append(b.length() == 0 ? "" : ", ").append(s);
        return b.toString();
    }

    private void edit(String key, int title, String def) {
        Ui.input(this, getString(title), def, Prefs.get(this).getString(key, def), false, v -> {
            Prefs.put(this, key, v.isEmpty() ? def : v);
            refresh();
        });
    }

    private void restore() {
        if (app.wifianalyzer.service.ObserveService.running || app.wifianalyzer.service.ObserveService.hasPending(this)) {
            Ui.message(this, getString(R.string.backup_restore), getString(R.string.restore_stop_observe));
            return;
        }
        if (RecordService.running) {
            Ui.message(this, getString(R.string.backup_restore), getString(R.string.restore_stop_record));
            return;
        }
        Ui.confirm(this, getString(R.string.restore_confirm), getString(R.string.backup_restore), () ->
                openDocument(new String[]{"*/*"}, "settings.restore", null));
    }

    @Override protected void onDocumentResult(String operation, Bundle args, android.net.Uri uri) {
        if ("settings.logo".equals(operation)) {
            new Thread(() -> {
                String name = Plans.storeLogo(this, uri);
                if (name != null) Prefs.get(this).edit().putString("rLogo", name).apply();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (name == null) Ui.message(this, getString(R.string.report_logo), getString(R.string.plan_bad));
                    refresh();
                });
            }).start();
        } else if ("settings.restore".equals(operation)) restoreFrom(uri);
        else super.onDocumentResult(operation, args, uri);
    }

    private void restoreFrom(android.net.Uri uri) {
            if (app.wifianalyzer.service.ObserveService.running || app.wifianalyzer.service.ObserveService.hasPending(this)) {
                Ui.message(this, getString(R.string.backup_restore), getString(R.string.restore_stop_observe));
                return;
            }
            // Recording may have started in another screen while the picker was open.
            if (RecordService.running) {
                Ui.message(this, getString(R.string.backup_restore), getString(R.string.restore_stop_record));
                return;
            }
            final boolean monitor = MonitorService.running;
            if (monitor) stopService(new android.content.Intent(this, MonitorService.class));
            new Thread(() -> {
                boolean ok;
                int why = R.string.restore_bad;
                try {
                    ok = Backup.restore(this, uri);
                    if (ok && Backup.planErrors > 0) why = R.string.restore_done_plans;
                } catch (Backup.NoSpace e) {
                    ok = false;
                    why = R.string.restore_no_space;
                } catch (Exception e) {
                    ok = false;
                    why = R.string.restore_failed;
                }
                final int shown = ok ? (why == R.string.restore_done_plans ? why : R.string.restore_done) : why;
                runOnUiThread(() -> {
                    if (monitor) MonitorService.start(this);
                    if (!isDestroyed() && !isFinishing())
                        Ui.message(this, getString(R.string.backup_restore), getString(shown));
                });
            }).start();
    }
}
