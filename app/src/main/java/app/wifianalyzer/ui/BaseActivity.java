package app.wifianalyzer.ui;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.wifianalyzer.R;

/** Shared screen frame: title bar with back, window insets, permission and document-picker callbacks. */
public abstract class BaseActivity extends Activity {
    public interface Result { void done(Uri uri); }

    private final SparseArray<Result> results = new SparseArray<>();
    private final SparseArray<Runnable> granted = new SparseArray<>();
    private int nextCode = 100;

    protected LinearLayout frame;

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(app.wifianalyzer.data.Lang.wrap(base));
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        frame = Ui.column(this);
        frame.setBackgroundColor(getColor(R.color.bg));
        Ui.applyInsets(frame);
    }

    /** Sets the screen content under a title bar; back is shown when {@code back} is true. */
    protected void content(CharSequence title, boolean back, View body) {
        frame.removeAllViews();
        LinearLayout bar = Ui.row(this);
        int p = Ui.dp(this, 4);
        bar.setPadding(p, p, p, p);
        if (back) {
            ImageButton up = new ImageButton(this);
            up.setImageResource(R.drawable.ic_back);
            up.setColorFilter(getColor(R.color.text));
            up.setBackground(null);
            up.setContentDescription(getString(R.string.back));
            up.setOnClickListener(v -> finish());
            bar.addView(up, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        }
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(getColor(R.color.text));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(back ? 0 : Ui.dp(this, 12), 0, 0, 0);
        Ui.heading(t);
        bar.addView(t, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1));
        frame.addView(bar);
        frame.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(frame);
    }

    /** Opens a system picker / creator and calls back with the chosen document. */
    public void pick(Intent i, Result r) {
        int code = nextCode++;
        results.put(code, r);
        try {
            startActivityForResult(i, code);
        } catch (RuntimeException e) {
            results.remove(code);
            Ui.message(this, getString(R.string.error), getString(R.string.no_picker));
        }
    }

    /** Asks for a new document to write, e.g. a CSV or PDF export. */
    public void create(String mime, String name, Result r) {
        pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime)
                .putExtra(Intent.EXTRA_TITLE, name), r);
    }

    public void open(String mime, Result r) {
        pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime), r);
    }

    /** Opens a file of any of the given types. */
    public void open(String[] mimes, Result r) {
        pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, mimes), r);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        Result r = results.get(code);
        results.remove(code);
        if (r != null && result == RESULT_OK && data != null && data.getData() != null) r.done(data.getData());
        else super.onActivityResult(code, result, data);
    }

    public boolean has(String permission) { return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }

    /**
     * Explains why, then asks for the permissions; {@code then} runs afterwards whatever the answer,
     * so callers re-check what they got.
     */
    public void ask(String[] permissions, CharSequence why, Runnable then) {
        boolean all = true;
        for (String p : permissions) all &= has(p);
        if (all) { then.run(); return; }
        int code = nextCode++;
        granted.put(code, then);
        if (why == null) {
            requestPermissions(permissions, code);
            return;
        }
        new android.app.AlertDialog.Builder(this).setTitle(R.string.permission_title).setMessage(why)
                .setPositiveButton(R.string.continue_, (d, w) -> requestPermissions(permissions, code))
                .setNegativeButton(R.string.cancel, (d, w) -> { granted.remove(code); then.run(); })
                .setCancelable(false).show();
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        Runnable then = granted.get(code);
        granted.remove(code);
        if (then != null) then.run();
    }

    /** App details in system settings, for permissions the user denied permanently. */
    public void appSettings() {
        startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
    }
}
