package app.wifianalyzer.ui;

import android.os.Bundle;

/** Debug-only host: exercise BaseActivity's real lifecycle while the test supplies the OS response. */
public final class PermissionProbeActivity extends BaseActivity {
    public static int launches, completions, starts, lastCode;
    public static boolean allowed;
    public static String completedOperation;
    public static String[] requested;
    public static Bundle completedArgs;

    public static void reset() {
        launches = completions = starts = lastCode = 0;
        allowed = false;
        completedOperation = null;
        requested = null;
        completedArgs = null;
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(frame);
    }

    @Override public boolean has(String permission) { return allowed; }

    @Override protected void launchPermissions(String[] permissions, int code) {
        launches++;
        requested = permissions.clone();
        lastCode = code;
    }

    @Override protected void onPermissionsComplete(String operation, Bundle args) {
        completions++;
        completedOperation = operation;
        completedArgs = new Bundle(args);
        // A real caller must recheck actual permission, not trust an old result or dialog button.
        if (has(android.Manifest.permission.ACCESS_FINE_LOCATION)) starts++;
    }
}
