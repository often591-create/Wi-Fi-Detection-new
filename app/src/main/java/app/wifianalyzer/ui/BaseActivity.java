package app.wifianalyzer.ui;

import android.app.Activity;
import android.app.AlertDialog;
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
import java.util.ArrayList;

/** Shared screen frame: title bar with back, window insets, permission and document-picker callbacks. */
public abstract class BaseActivity extends Activity {
    // Only small operation identifiers/arguments live in saved state; never captured Activities,
    // Bitmaps or export bodies. Results can then be dispatched to a newly created Activity.
    private SparseArray<Bundle> documents = new SparseArray<>();
    private SparseArray<Bundle> permissions = new SparseArray<>();
    private ArrayList<String> prompted = new ArrayList<>();
    private AlertDialog permissionDialog;
    private boolean resumed;
    private int nextCode = 100;
    private DocumentExport.State exports;

    protected LinearLayout frame;

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(app.wifianalyzer.data.Lang.wrap(base));
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Object retained = getLastNonConfigurationInstance();
        exports = retained instanceof DocumentExport.State ? (DocumentExport.State) retained
                : new DocumentExport.State(this, b == null ? null : b.getBundle("request.exports"));
        exports.attach(this);
        if (b != null) {
            nextCode = b.getInt("request.next", 100);
            SparseArray<Bundle> restored = b.getSparseParcelableArray("request.documents");
            if (restored != null) documents = restored;
            restored = b.getSparseParcelableArray("request.permissions");
            if (restored != null) permissions = restored;
            ArrayList<String> asked = b.getStringArrayList("request.prompted");
            if (asked != null) prompted = asked;
        }
        frame = Ui.column(this);
        frame.setBackgroundColor(getColor(R.color.bg));
        Ui.applyInsets(frame);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("request.next", nextCode);
        out.putSparseParcelableArray("request.documents", documents);
        out.putSparseParcelableArray("request.permissions", permissions);
        out.putStringArrayList("request.prompted", prompted);
        out.putBundle("request.exports", exports.save());
        exports.pause();
    }

    @Override public Object onRetainNonConfigurationInstance() { return exports; }
    DocumentExport.State exports() { return exports; }
    boolean documentsPending() { return documents.size() != 0; }

    public void createDocument(String mime, String name, String operation, Bundle args) {
        pickDocument(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime).putExtra(Intent.EXTRA_TITLE, name), operation, args);
    }

    public void openDocument(String[] mimes, String operation, Bundle args) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
        if (mimes.length == 1) intent.setType(mimes[0]);
        else intent.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, mimes);
        pickDocument(intent, operation, args);
    }

    private void pickDocument(Intent intent, String operation, Bundle args) {
        int code = nextCode++;
        Bundle request = args == null ? new Bundle() : new Bundle(args);
        request.putString("operation", operation);
        documents.put(code, request);
        try { startActivityForResult(intent, code); }
        catch (RuntimeException e) {
            documents.remove(code);
            onDocumentCancelled(operation, request);
            Ui.message(this, getString(R.string.error), getString(R.string.no_picker));
        }
    }

    /** Stable operation dispatch, called after onCreate even following process recreation. */
    protected void onDocumentResult(String operation, Bundle args, Uri uri) {
        if (DocumentExport.OPERATION.equals(operation)) DocumentExport.finish(this, args, uri);
    }
    protected void onDocumentCancelled(String operation, Bundle args) {
        if (DocumentExport.OPERATION.equals(operation)) DocumentExport.cancel(this, args);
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

    @Override protected void onActivityResult(int code, int result, Intent data) {
        Bundle request = documents.get(code);
        if (request != null) {
            documents.remove(code); // Consume first, so duplicate delivery cannot repeat a write/start.
            String operation = request.getString("operation", "");
            if (result == RESULT_OK && data != null && data.getData() != null)
                onDocumentResult(operation, request, data.getData());
            else onDocumentCancelled(operation, request);
            return;
        }
        super.onActivityResult(code, result, data);
    }

    public boolean has(String permission) { return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }

    /**
     * Explains why, then requests permissions. Only the operation and its small arguments are saved;
     * the current Activity dispatches the continuation after either answer and rechecks permission.
     */
    public void ask(String[] requested, int why, String operation, Bundle args) {
        for (int n = 0; n < permissions.size(); n++)
            if (operation.equals(permissions.valueAt(n).getString("operation"))) return;
        Bundle arguments = args == null ? new Bundle() : new Bundle(args);
        ArrayList<String> requestNames = new ArrayList<>();
        for (String name : requested) if (!requestNames.contains(name)) requestNames.add(name);
        // Android 12+ expects coarse and fine together when offering the precise-location choice.
        if (requestNames.contains(android.Manifest.permission.ACCESS_FINE_LOCATION)
                && !requestNames.contains(android.Manifest.permission.ACCESS_COARSE_LOCATION))
            requestNames.add(android.Manifest.permission.ACCESS_COARSE_LOCATION);
        boolean all = true;
        for (String p : requestNames) all &= has(p);
        if (all) { onPermissionsComplete(operation, arguments); return; }
        if (!prompted.contains(operation)) prompted.add(operation);
        int code = nextCode++;
        Bundle request = new Bundle();
        request.putString("operation", operation);
        request.putBundle("args", arguments);
        request.putStringArray("permissions", requestNames.toArray(new String[0]));
        request.putInt("why", why);
        request.putBoolean("system", false);
        permissions.put(code, request);
        advancePermissions();
    }

    /** Automatic prompts use this to avoid asking again merely because the Activity was rebuilt. */
    public boolean askedPermissions(String operation) { return prompted.contains(operation); }

    /** Called exactly once per completed request, including explanation cancellation or denial. */
    protected void onPermissionsComplete(String operation, Bundle args) { }

    /** Kept separate so lifecycle tests can control the system response without opening OS UI. */
    protected void launchPermissions(String[] requested, int code) { requestPermissions(requested, code); }

    private void advancePermissions() {
        if (!resumed || isFinishing() || isDestroyed() || permissionDialog != null) return;
        // Android accepts one permission request at a time. Restored system requests keep waiting
        // for the framework result; relaunching one could cancel it or request a denial repeatedly.
        for (int n = 0; n < permissions.size(); n++)
            if (permissions.valueAt(n).getBoolean("system")) return;
        if (permissions.size() == 0) return;
        final int code = permissions.keyAt(0);
        Bundle request = permissions.valueAt(0);
        int why = request.getInt("why");
        if (why == 0) { requestSystemPermissions(code); return; }
        permissionDialog = new AlertDialog.Builder(this).setTitle(R.string.permission_title).setMessage(why)
                .setPositiveButton(R.string.continue_, (d, w) -> {
                    permissionDialog = null;
                    requestSystemPermissions(code);
                })
                .setNegativeButton(R.string.cancel, (d, w) -> {
                    permissionDialog = null;
                    completePermissions(code);
                })
                .setCancelable(false).show();
    }

    private void requestSystemPermissions(int code) {
        Bundle request = permissions.get(code);
        if (request == null || request.getBoolean("system")) return;
        request.putBoolean("system", true);
        try { launchPermissions(request.getStringArray("permissions"), code); }
        catch (RuntimeException e) { completePermissions(code); }
    }

    private void completePermissions(int code) {
        Bundle request = permissions.get(code);
        if (request != null) {
            permissions.remove(code); // Consume before dispatch; duplicate results cannot restart work.
            onPermissionsComplete(request.getString("operation", ""), request.getBundle("args"));
        }
        advancePermissions();
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (permissions.get(code) != null) completePermissions(code);
        else super.onRequestPermissionsResult(code, p, r);
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        resumed = true;
        advancePermissions();
        exports.resume();
    }

    @Override protected void onPause() {
        resumed = false;
        exports.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        Ui.dismiss(this);
        exports.detach(this, isChangingConfigurations());
        if (permissionDialog != null) {
            permissionDialog.dismiss();
            permissionDialog = null;
        }
        super.onDestroy();
    }

    /** App details in system settings, for permissions the user denied permanently. */
    public void appSettings() {
        startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
    }
}
