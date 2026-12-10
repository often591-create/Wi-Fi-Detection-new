package app.wifianalyzer.ui;

import static org.junit.Assert.*;

import android.Manifest;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Parcel;
import android.util.SparseArray;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.lang.reflect.Field;
import java.util.Arrays;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Activity recreation and parcelled pending state, with a controlled permission-response boundary. */
@RunWith(AndroidJUnit4.class)
public class PermissionLifecycleTest {
    private static final String OPERATION = "test.record";
    private static final String[] LOCATION = {Manifest.permission.ACCESS_FINE_LOCATION};

    @Before public void resetHost() { PermissionProbeActivity.reset(); }

    private static int request(PermissionProbeActivity a, int why) {
        Bundle arguments = new Bundle();
        arguments.putInt("slot", 1);
        arguments.putString("site", "Office before permission");
        arguments.putDouble("scale", 12.5);
        arguments.putLong("before", 42);
        a.ask(LOCATION, why, OPERATION, arguments);
        arguments.putInt("slot", 0); // Mutating the form/request source cannot change the saved intent.
        Bundle saved = new Bundle();
        a.onSaveInstanceState(saved);
        Parcel parcel = Parcel.obtain();
        try {
            parcel.writeBundle(saved);
            parcel.setDataPosition(0);
            Bundle restored = parcel.readBundle(BaseActivity.class.getClassLoader());
            assertNotNull(restored);
            SparseArray<Bundle> requests = restored.getSparseParcelableArray("request.permissions");
            assertNotNull(requests);
            assertEquals(1, requests.size());
            Bundle request = requests.valueAt(0);
            assertEquals(OPERATION, request.getString("operation"));
            assertEquals(1, request.getBundle("args").getInt("slot"));
            assertTrue(restored.getStringArrayList("request.prompted").contains(OPERATION));
            return requests.keyAt(0);
        } finally { parcel.recycle(); }
    }

    @Test public void pendingSystemRequestSurvivesRecreationAndDispatchesOnlyOnce() {
        try (ActivityScenario<PermissionProbeActivity> scenario = ActivityScenario.launch(PermissionProbeActivity.class)) {
            int[] code = new int[1];
            scenario.onActivity(a -> code[0] = request(a, 0));
            assertEquals(1, PermissionProbeActivity.launches);
            assertTrue(Arrays.asList(PermissionProbeActivity.requested).contains(Manifest.permission.ACCESS_COARSE_LOCATION));
            scenario.recreate();
            scenario.onActivity(a -> {
                assertTrue(a.askedPermissions(OPERATION));
                assertEquals(1, PermissionProbeActivity.launches);
                // Even after a grant, an automatic duplicate ask must wait for its original result.
                PermissionProbeActivity.allowed = true;
                a.ask(LOCATION, 0, OPERATION, new Bundle());
                assertEquals(0, PermissionProbeActivity.completions);
                a.onRequestPermissionsResult(code[0], LOCATION, new int[]{PackageManager.PERMISSION_GRANTED});
                a.onRequestPermissionsResult(code[0], LOCATION, new int[]{PackageManager.PERMISSION_GRANTED});
            });
            assertEquals(1, PermissionProbeActivity.completions);
            assertEquals(1, PermissionProbeActivity.starts);
            assertEquals(OPERATION, PermissionProbeActivity.completedOperation);
            assertEquals(1, PermissionProbeActivity.completedArgs.getInt("slot"));
            assertEquals("Office before permission", PermissionProbeActivity.completedArgs.getString("site"));
            assertEquals(12.5, PermissionProbeActivity.completedArgs.getDouble("scale"), 0);
            assertEquals(42, PermissionProbeActivity.completedArgs.getLong("before"));
            scenario.recreate();
            assertEquals(1, PermissionProbeActivity.completions);
            assertEquals(1, PermissionProbeActivity.launches);
        }
    }

    @Test public void denialAfterRecreationCompletesWithoutStartingOrRequestingAgain() {
        try (ActivityScenario<PermissionProbeActivity> scenario = ActivityScenario.launch(PermissionProbeActivity.class)) {
            int[] code = new int[1];
            scenario.onActivity(a -> code[0] = request(a, 0));
            scenario.recreate();
            scenario.onActivity(a -> a.onRequestPermissionsResult(code[0], LOCATION,
                    new int[]{PackageManager.PERMISSION_DENIED}));
            assertEquals(1, PermissionProbeActivity.completions);
            assertEquals(0, PermissionProbeActivity.starts);
            assertEquals(1, PermissionProbeActivity.launches);
            scenario.recreate();
            scenario.onActivity(a -> {
                assertTrue(a.askedPermissions(OPERATION));
                a.onRequestPermissionsResult(code[0], LOCATION, new int[]{PackageManager.PERMISSION_DENIED});
            });
            assertEquals(1, PermissionProbeActivity.completions);
            assertEquals(0, PermissionProbeActivity.starts);
            assertEquals(1, PermissionProbeActivity.launches);
        }
    }

    @Test public void explanationCancellationSurvivesRecreationAndRechecksPermission() {
        try (ActivityScenario<PermissionProbeActivity> scenario = ActivityScenario.launch(PermissionProbeActivity.class)) {
            scenario.onActivity(a -> request(a, app.wifianalyzer.R.string.why_location));
            assertEquals(0, PermissionProbeActivity.launches);
            scenario.recreate();
            scenario.onActivity(a -> {
                try {
                    Field dialog = BaseActivity.class.getDeclaredField("permissionDialog");
                    dialog.setAccessible(true);
                    AlertDialog restored = (AlertDialog) dialog.get(a);
                    assertNotNull(restored);
                    assertTrue(restored.isShowing());
                    restored.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            });
            // AlertDialog delivers its button callback through the UI message queue.
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(1, PermissionProbeActivity.completions);
            assertEquals(0, PermissionProbeActivity.starts);
            assertEquals(0, PermissionProbeActivity.launches);
            scenario.recreate();
            assertEquals(1, PermissionProbeActivity.completions);
        }
    }
}
