package app.wifianalyzer.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.SparseArray;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.wifianalyzer.R;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Restores only persisted state, without a retained preparation worker. */
@RunWith(AndroidJUnit4.class)
public class ExportRecoveryStateTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final Context context = instrumentation.getTargetContext();

    private Instrumentation.ActivityMonitor blockPicker() throws Exception {
        IntentFilter filter = new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);
        filter.addDataType("*/*");
        return instrumentation.addMonitor(filter, null, true);
    }

    private File exportFile() {
        File directory = new File(context.getFilesDir(), "pending-exports");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        return new File(directory, UUID.randomUUID() + ".export");
    }

    private Bundle preparingState(File staged) {
        Bundle job = new Bundle();
        job.putString("file", staged.getName());
        job.putString("mime", "text/plain");
        job.putString("name", "recovered.txt");
        job.putInt("title", R.string.export_csv);
        job.putInt("phase", 0); // The process last saved the job while PREPARING.
        ArrayList<Bundle> jobs = new ArrayList<>();
        jobs.add(job);
        Bundle state = new Bundle();
        state.putParcelableArrayList("jobs", jobs);
        Parcel parcel = Parcel.obtain();
        try {
            parcel.writeBundle(state);
            parcel.setDataPosition(0);
            return parcel.readBundle(DocumentExport.class.getClassLoader());
        } finally {
            parcel.recycle();
        }
    }

    private void restore(SettingsActivity activity, Bundle saved) {
        try {
            activity.exports().detach(activity, false);
            DocumentExport.State recovered = new DocumentExport.State(context, saved);
            java.lang.reflect.Field field = BaseActivity.class.getDeclaredField("exports");
            field.setAccessible(true);
            field.set(activity, recovered);
            recovered.attach(activity);
            recovered.resume();
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    @SuppressWarnings("unchecked")
    private SparseArray<Bundle> pending(BaseActivity activity) {
        try {
            java.lang.reflect.Field field = BaseActivity.class.getDeclaredField("documents");
            field.setAccessible(true);
            return (SparseArray<Bundle>) field.get(activity);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    @Test public void incompletePartFromEndedProcessIsRemovedAndNeverOffered() throws Exception {
        File staged = exportFile(), part = new File(staged.getPath() + ".part");
        Files.write(part.toPath(), "unfinished export".getBytes(StandardCharsets.UTF_8));
        Bundle saved = preparingState(staged);
        Instrumentation.ActivityMonitor monitor = blockPicker();
        try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(a -> restore(a, saved));
            instrumentation.waitForIdleSync();
            assertFalse(part.exists());
            assertFalse(staged.exists());
            assertEquals(0, monitor.getHits());
            scenario.onActivity(a -> assertEquals(0, pending(a).size()));
            scenario.recreate();
            assertEquals(0, monitor.getHits());
        } finally {
            instrumentation.removeMonitor(monitor);
            part.delete();
            staged.delete();
        }
    }

    @Test public void completedRenameAfterSavedPreparingStateCanBeDeliveredExactlyOnce() throws Exception {
        File staged = exportFile(), destination = File.createTempFile("recovered-export-", ".txt", context.getCacheDir());
        String body = "completed before process death\n場勘結果,-51\n";
        Files.write(staged.toPath(), body.getBytes(StandardCharsets.UTF_8));
        Bundle saved = preparingState(staged);
        Instrumentation.ActivityMonitor monitor = blockPicker();
        try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(a -> restore(a, saved));
            assertEquals(1, monitor.getHits());
            assertTrue(staged.isFile());
            scenario.recreate(); // The recovered state now participates in real retain/detach/attach callbacks.
            scenario.onActivity(a -> {
                assertEquals(1, pending(a).size());
                int code = pending(a).keyAt(0);
                Intent result = new Intent().setData(Uri.fromFile(destination));
                a.onActivityResult(code, Activity.RESULT_OK, result);
                a.onActivityResult(code, Activity.RESULT_OK, result);
            });
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (staged.exists() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(25);
            assertFalse(staged.exists());
            assertEquals(body, new String(Files.readAllBytes(destination.toPath()), StandardCharsets.UTF_8));
            assertEquals(1, monitor.getHits());
        } finally {
            instrumentation.removeMonitor(monitor);
            staged.delete();
            destination.delete();
        }
    }
}
