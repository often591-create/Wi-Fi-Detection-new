package app.wifianalyzer.ui;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Downloader;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.service.DownloadService;
import app.wifianalyzer.service.Notify;

/** Download mode: paste a direct link, choose where to save, download over several connections. */
public class DownloadActivity extends BaseActivity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText url, hash;
    private Button paste, start, cancel;
    private CheckBox metered;
    private RadioGroup threads;
    private ProgressBar bar;
    private TextView status;
    private boolean probing;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            ui.postDelayed(this, 500);
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout box = Ui.page(this);
        box.addView(Ui.note(this, getString(R.string.dl_intro)));
        url = new EditText(this);
        url.setHint("https://…");
        url.setMaxLines(4);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        box.addView(url);
        paste = Ui.button(this, getString(R.string.dl_paste), v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData c = cm == null ? null : cm.getPrimaryClip();
            if (c != null && c.getItemCount() > 0) url.setText(c.getItemAt(0).coerceToText(this));
        });
        box.addView(paste);
        hash = new EditText(this);
        hash.setHint(R.string.dl_hash_hint);
        hash.setSingleLine(true);
        box.addView(hash);
        box.addView(Ui.body(this, getString(R.string.dl_threads)));
        threads = new RadioGroup(this);
        threads.setOrientation(LinearLayout.HORIZONTAL);
        for (int n : new int[]{4, 8, 16}) {
            RadioButton r = new RadioButton(this);
            r.setText(getString(R.string.dl_threads_n, n));
            r.setTextColor(getColor(R.color.text));
            r.setId(View.generateViewId());
            r.setTag(n);
            threads.addView(r);
            if (n == 8) threads.check(r.getId());
        }
        box.addView(threads);
        metered = new CheckBox(this);
        metered.setText(R.string.dl_metered);
        metered.setTextColor(getColor(R.color.text));
        box.addView(metered);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        box.addView(bar, Ui.match(Ui.dp(this, 24)));
        status = Ui.body(this, "");
        box.addView(status);
        start = Ui.primary(this, getString(R.string.dl_start), v -> primary());
        box.addView(start);
        cancel = Ui.button(this, getString(R.string.dl_cancel), v -> confirmCancel());
        box.addView(cancel);
        content(getString(R.string.dl_title), true, Ui.scroll(box));
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS))
            ask(new String[]{Manifest.permission.POST_NOTIFICATIONS}, getString(R.string.why_download_notify), () -> { });
    }

    @Override protected void onResume() {
        super.onResume();
        ui.post(tick);
    }

    @Override protected void onPause() {
        ui.removeCallbacks(tick);
        super.onPause();
    }

    private int chosenThreads() {
        View v = threads.findViewById(threads.getCheckedRadioButtonId());
        return v != null && v.getTag() instanceof Integer ? (Integer) v.getTag() : 8;
    }

    private boolean unfinished() { return !DownloadService.state(this).getString("uri", "").isEmpty(); }

    private void refresh() {
        boolean running = DownloadService.running, kept = unfinished();
        SharedPreferences s = DownloadService.state(this);
        if (kept && !url.getText().toString().equals(s.getString("url", ""))) {
            url.setText(s.getString("url", ""));
            hash.setText(s.getString("sha256", ""));
        }
        url.setEnabled(!kept && !running && !probing);
        hash.setEnabled(!kept && !running && !probing);
        paste.setEnabled(!kept && !running && !probing);
        for (int i = 0; i < threads.getChildCount(); i++) threads.getChildAt(i).setEnabled(!running);
        metered.setEnabled(!running);
        start.setEnabled(!probing);
        start.setText(running ? R.string.dl_pause : kept ? R.string.dl_resume : R.string.dl_start);
        cancel.setVisibility(running || kept ? View.VISIBLE : View.GONE);
        int p = DownloadService.percent;
        if (p < 0 && kept && !running) {
            long done = 0, size = s.getLong("size", -1);
            for (String x : s.getString("progress", "").split(",")) if (!x.isEmpty()) done += Long.parseLong(x);
            p = size > 0 ? (int) (done * 100 / size) : 0;
        }
        bar.setProgress(Math.max(0, p));
        bar.setIndeterminate(probing || running && p < 0);
        if (!probing) status.setText(!DownloadService.status.isEmpty() ? DownloadService.status
                : kept ? getString(R.string.dl_unfinished, s.getString("name", "")) : "");
    }

    private void primary() {
        if (DownloadService.running) {
            startService(new Intent(this, DownloadService.class).setAction(DownloadService.PAUSE));
        } else if (unfinished()) {
            DownloadService.state(this).edit().putInt("threads", chosenThreads())
                    .putBoolean("metered", metered.isChecked()).apply();
            Notify.start(this, new Intent(this, DownloadService.class));
        } else {
            probe();
        }
    }

    private void probe() {
        final String link = url.getText().toString().trim();
        if (!link.startsWith("http://") && !link.startsWith("https://")) {
            DownloadService.status = getString(R.string.dl_need_link);
            return;
        }
        String h = hash.getText().toString().trim();
        if (!h.isEmpty() && !h.matches("(?i)[0-9a-f]{64}")) {
            DownloadService.status = getString(R.string.dl_hash_format);
            return;
        }
        probing = true;
        status.setText(R.string.dl_checking);
        final Downloader.Opener opener = DownloadService.opener(this, metered.isChecked());
        new Thread(() -> {
            Downloader.Info info = null;
            String error = null;
            try {
                info = Downloader.probe(opener, link);
            } catch (Downloader.Fatal e) {
                error = Texts.download(this, e.getMessage());
            } catch (Exception e) {
                error = String.valueOf(e.getMessage()).contains("unmetered") ? getString(R.string.dl_no_wifi_check)
                        : getString(R.string.dl_unreachable, e.getClass().getSimpleName());
            }
            final Downloader.Info found = info;
            final String message = error;
            ui.post(() -> {
                probing = false;
                if (isDestroyed()) return;
                DownloadService.percent = -1;
                if (found == null) DownloadService.status = message;
                else confirm(found, h);
            });
        }).start();
    }

    private void confirm(final Downloader.Info info, final String sha) {
        DownloadService.status = "";
        String msg = getString(R.string.dl_size, info.size < 0 ? getString(R.string.unknown) : Fmt.size(info.size))
                + "\n" + getString(info.ranges ? R.string.dl_ranges : R.string.dl_no_ranges)
                + (info.insecure ? "\n\n" + getString(R.string.dl_insecure) : "");
        new AlertDialog.Builder(this).setTitle(info.name).setMessage(msg)
                .setPositiveButton(R.string.dl_choose, (x, w) -> {
                    DownloadService.state(this).edit().clear()
                            .putString("url", info.url).putString("name", info.name).putLong("size", info.size)
                            .putString("tag", info.tag).putString("sha256", sha).putInt("threads", chosenThreads())
                            .putBoolean("metered", metered.isChecked()).apply();
                    create("application/octet-stream", info.name, uri -> {
                        try {
                            getContentResolver().takePersistableUriPermission(uri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                        } catch (SecurityException ignored) {
                        }
                        DownloadService.state(this).edit().putString("uri", uri.toString()).apply();
                        Notify.start(this, new Intent(this, DownloadService.class));
                    });
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void confirmCancel() {
        Ui.confirm(this, getString(R.string.dl_cancel_confirm), getString(R.string.delete), () -> {
            if (DownloadService.running) startService(new Intent(this, DownloadService.class).setAction(DownloadService.CANCEL));
            else DownloadService.discard(this);
        });
    }
}
