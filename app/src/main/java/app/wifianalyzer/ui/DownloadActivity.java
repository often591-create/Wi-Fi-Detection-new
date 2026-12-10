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
    private Downloader.Cancellation probeCancellation;
    private static final String PICK_DOWNLOAD = "download-destination";
    private static final String NOTIFY_PERMISSION = "download.notify";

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
        if (saved != null) {
            url.setText(saved.getString("download.url", ""));
            hash.setText(saved.getString("download.hash", ""));
            metered.setChecked(saved.getBoolean("download.metered"));
            int selected = saved.getInt("download.threads", 8);
            for (int n = 0; n < threads.getChildCount(); n++) {
                View child = threads.getChildAt(n);
                if (Integer.valueOf(selected).equals(child.getTag())) threads.check(child.getId());
            }
        }
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)
                && !askedPermissions(NOTIFY_PERMISSION))
            ask(new String[]{Manifest.permission.POST_NOTIFICATIONS}, R.string.why_download_notify, NOTIFY_PERMISSION, null);
    }

    @Override protected void onSaveInstanceState(Bundle saved) {
        super.onSaveInstanceState(saved);
        saved.putString("download.url", url.getText().toString());
        saved.putString("download.hash", hash.getText().toString());
        saved.putBoolean("download.metered", metered.isChecked());
        saved.putInt("download.threads", chosenThreads());
    }

    @Override protected void onResume() {
        super.onResume();
        ui.post(tick);
    }

    @Override protected void onPause() {
        ui.removeCallbacks(tick);
        super.onPause();
    }

    @Override protected void onDestroy() {
        stopProbe();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override protected void onPermissionsComplete(String operation, Bundle args) {
        if (NOTIFY_PERMISSION.equals(operation)) {
            // Notifications are optional; denial does not prevent a user-started download.
            refresh();
        } else super.onPermissionsComplete(operation, args);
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
        for (int i = 0; i < threads.getChildCount(); i++) threads.getChildAt(i).setEnabled(!running && !probing);
        metered.setEnabled(!running && !probing);
        start.setEnabled(!probing);
        start.setText(running ? R.string.dl_pause : kept
                ? s.getBoolean("restart", false) ? R.string.dl_restart : R.string.dl_resume : R.string.dl_start);
        cancel.setVisibility(probing || running || kept ? View.VISIBLE : View.GONE);
        cancel.setText(probing ? R.string.cancel : R.string.dl_cancel);
        int p = DownloadService.percent;
        if (p < 0 && kept && !running) {
            long done = 0, size = s.getLong("size", -1);
            try {
                for (String x : s.getString("progress", "").split(","))
                    if (!x.isEmpty()) done = Math.addExact(done, Math.max(0, Long.parseLong(x)));
            } catch (NumberFormatException | ArithmeticException e) { done = 0; }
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
        if (probing) return;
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
        final Downloader.Cancellation cancellation = new Downloader.Cancellation();
        probeCancellation = cancellation;
        status.setText(R.string.dl_checking);
        refresh();
        final Downloader.Opener opener = DownloadService.opener(this, metered.isChecked());
        new Thread(() -> {
            Downloader.Info info = null;
            String error = null;
            try {
                info = Downloader.probe(opener, link, cancellation);
            } catch (Downloader.Fatal e) {
                error = Texts.download(this, e.getMessage());
            } catch (Exception e) {
                error = String.valueOf(e.getMessage()).contains("unmetered") ? getString(R.string.dl_no_wifi_check)
                        : getString(R.string.dl_unreachable, e.getClass().getSimpleName());
            }
            final Downloader.Info found = info;
            final String message = error;
            ui.post(() -> {
                if (probeCancellation != cancellation || cancellation.isStopped() || isFinishing() || isDestroyed()) return;
                probeCancellation = null;
                probing = false;
                DownloadService.percent = -1;
                if (found == null) DownloadService.status = message;
                else confirm(found, h);
                refresh();
            });
        }).start();
    }

    private void stopProbe() {
        Downloader.Cancellation cancellation = probeCancellation;
        probeCancellation = null;
        probing = false;
        if (cancellation != null) cancellation.stop();
    }

    private void confirm(final Downloader.Info info, final String sha) {
        DownloadService.status = "";
        boolean resumable = info.ranges && Downloader.resume(info.size, info.size, info.tag, info.tag,
                !sha.isEmpty()) == Downloader.Resume.RESUME;
        String msg = getString(R.string.dl_size, info.size < 0 ? getString(R.string.unknown) : Fmt.size(info.size))
                + "\n" + getString(!info.ranges ? R.string.dl_no_ranges
                        : resumable ? R.string.dl_ranges : R.string.dl_unverified_ranges)
                + (info.insecure ? "\n\n" + getString(R.string.dl_insecure) : "");
        new AlertDialog.Builder(this).setTitle(info.name).setMessage(msg)
                .setPositiveButton(R.string.dl_choose, (x, w) -> {
                    Bundle request = new Bundle();
                    request.putString("url", info.url);
                    request.putString("name", info.name);
                    request.putLong("size", info.size);
                    request.putString("tag", info.tag);
                    request.putString("resource", info.resource);
                    request.putString("sha256", sha);
                    request.putInt("threads", chosenThreads());
                    request.putBoolean("metered", metered.isChecked());
                    createDocument("application/octet-stream", info.name, PICK_DOWNLOAD, request);
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    @Override protected void onDocumentResult(String operation, Bundle request, android.net.Uri uri) {
        if (!PICK_DOWNLOAD.equals(operation)) { super.onDocumentResult(operation, request, uri); return; }
        // A different screen may have started a job while this picker was open.
        if (DownloadService.running || unfinished()) {
            Ui.message(this, getString(R.string.dl_title), getString(R.string.dl_existing_job));
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException ignored) { }
        boolean saved = DownloadService.state(this).edit().clear()
                .putString("url", request.getString("url", ""))
                .putString("name", request.getString("name", ""))
                .putLong("size", request.getLong("size", -1))
                .putString("tag", request.getString("tag", ""))
                .putString("resource", request.getString("resource", ""))
                .putString("sha256", request.getString("sha256", ""))
                .putInt("threads", request.getInt("threads", 8))
                .putBoolean("metered", request.getBoolean("metered"))
                .putString("uri", uri.toString()).commit();
        if (saved) Notify.start(this, new Intent(this, DownloadService.class));
        else Ui.message(this, getString(R.string.dl_title), getString(R.string.save_failed));
    }

    private void confirmCancel() {
        if (probing) {
            stopProbe();
            DownloadService.status = getString(R.string.tool_cancelled);
            refresh();
            return;
        }
        Ui.confirm(this, getString(R.string.dl_cancel_confirm), getString(R.string.delete), () -> {
            if (DownloadService.running) startService(new Intent(this, DownloadService.class).setAction(DownloadService.CANCEL));
            else DownloadService.discard(this);
        });
    }
}
