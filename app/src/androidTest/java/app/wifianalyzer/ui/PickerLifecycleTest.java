package app.wifianalyzer.ui;

import static org.junit.Assert.*;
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
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Real Activity recreation with a pending picker; no external provider or network is required. */
@RunWith(AndroidJUnit4.class)
public class PickerLifecycleTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final Context context = instrumentation.getTargetContext();

    private Instrumentation.ActivityMonitor blockPicker() throws Exception {
        IntentFilter filter = new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);
        filter.addDataType("*/*");
        return instrumentation.addMonitor(filter, null, true);
    }

    private File stage(String text) throws Exception {
        File directory = new File(context.getFilesDir(), "pending-exports");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File file = new File(directory, UUID.randomUUID() + ".export");
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    @SuppressWarnings("unchecked")
    private SparseArray<Bundle> pending(BaseActivity activity) {
        try {
            java.lang.reflect.Field field = BaseActivity.class.getDeclaredField("documents");
            field.setAccessible(true);
            return (SparseArray<Bundle>) field.get(activity);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    @Test public void preparingExportSurvivesRecreationAndOpensOnePicker() throws Exception {
        String body = "prepared across rotation\n訊號,-51\n";
        CountDownLatch entered = new CountDownLatch(1), finish = new CountDownLatch(1);
        File destination = new File(context.getCacheDir(), "prepare-recreation.csv");
        destination.delete();
        Instrumentation.ActivityMonitor monitor = blockPicker();
        try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(a -> DocumentExport.prepare(a, "text/csv", "prepare.csv",
                    app.wifianalyzer.R.string.export_csv, uri -> {
                        Files.write(new File(uri.getPath()).toPath(), body.getBytes(StandardCharsets.UTF_8));
                        entered.countDown();
                        return finish.await(10, TimeUnit.SECONDS);
                    }));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            scenario.onActivity(a -> {
                Bundle state = a.exports().save();
                assertEquals(1, state.<Bundle>getParcelableArrayList("jobs").size());
                assertEquals(0, pending(a).size());
            });
            scenario.recreate();
            finish.countDown();
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (monitor.getHits() == 0 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(25);
            assertEquals(1, monitor.getHits());
            int[] code = new int[1];
            File[] staged = new File[1];
            scenario.onActivity(a -> {
                assertEquals(1, pending(a).size());
                code[0] = pending(a).keyAt(0);
                staged[0] = new File(new File(context.getFilesDir(), "pending-exports"),
                        pending(a).valueAt(0).getString("file"));
                assertTrue(staged[0].isFile());
                a.onActivityResult(code[0], Activity.RESULT_OK, new Intent().setData(Uri.fromFile(destination)));
            });
            deadline = SystemClock.elapsedRealtime() + 5000;
            while ((!destination.isFile() || staged[0].exists()) && SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(25);
            assertEquals(body, new String(Files.readAllBytes(destination.toPath()), StandardCharsets.UTF_8));
            assertFalse(staged[0].exists());
            assertEquals(1, monitor.getHits());
        } finally {
            finish.countDown();
            instrumentation.removeMonitor(monitor);
            destination.delete();
        }
    }

    @Test public void leavingDuringPreparationCleansFilesAndDoesNotOpenPicker() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), finish = new CountDownLatch(1), written = new CountDownLatch(1);
        File[] part = new File[1];
        Instrumentation.ActivityMonitor monitor = blockPicker();
        try {
            try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
                scenario.onActivity(a -> DocumentExport.prepare(a, "text/plain", "cancel.txt",
                        app.wifianalyzer.R.string.saved, uri -> {
                            part[0] = new File(uri.getPath());
                            entered.countDown();
                            boolean released = finish.await(10, TimeUnit.SECONDS);
                            Files.write(part[0].toPath(), "discarded".getBytes(StandardCharsets.UTF_8));
                            written.countDown();
                            return released;
                        }));
                assertTrue(entered.await(5, TimeUnit.SECONDS));
            }
            finish.countDown();
            assertTrue(written.await(5, TimeUnit.SECONDS));
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (part[0].exists() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(25);
            assertFalse(part[0].exists());
            File staged = new File(part[0].getPath().substring(0, part[0].getPath().length() - 5));
            assertFalse(staged.exists());
            assertEquals(0, monitor.getHits());
        } finally {
            finish.countDown();
            instrumentation.removeMonitor(monitor);
        }
    }

    private int request(SettingsActivity activity, File file) {
        Bundle args = new Bundle();
        args.putString("file", file.getName());
        args.putInt("title", app.wifianalyzer.R.string.export_csv);
        activity.createDocument("text/csv", "recreation.csv", DocumentExport.OPERATION, args);
        Bundle saved = new Bundle();
        activity.onSaveInstanceState(saved);
        // Parcel round-trip models the state boundary used for process recreation as well.
        Parcel parcel = Parcel.obtain();
        try {
            parcel.writeBundle(saved);
            parcel.setDataPosition(0);
            Bundle restored = parcel.readBundle(BaseActivity.class.getClassLoader());
            assertNotNull(restored);
            SparseArray<Bundle> documents = restored.getSparseParcelableArray("request.documents");
            assertNotNull(documents);
            assertEquals(1, documents.size());
            assertEquals(file.getName(), documents.valueAt(0).getString("file"));
            return documents.keyAt(0);
        } finally { parcel.recycle(); }
    }

    @Test public void exportSurvivesRecreationAndIsConsumedExactlyOnce() throws Exception {
        String body = "time,訊號\n2026-12-10,-51\n";
        File staged = stage(body), destination = new File(context.getCacheDir(), "picker-result.csv");
        destination.delete();
        Instrumentation.ActivityMonitor monitor = blockPicker();
        try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
            int[] code = new int[1];
            scenario.onActivity(a -> code[0] = request(a, staged));
            scenario.recreate();
            Intent result = new Intent().setData(Uri.fromFile(destination));
            scenario.onActivity(a -> a.onActivityResult(code[0], Activity.RESULT_OK, result));
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while ((!destination.isFile() || staged.exists()) && SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(25);
            assertTrue(destination.isFile());
            assertFalse(staged.exists());
            assertEquals(body, new String(Files.readAllBytes(destination.toPath()), StandardCharsets.UTF_8));
            // A duplicate delivery must not run the same operation again.
            Files.write(staged.toPath(), "second write".getBytes(StandardCharsets.UTF_8));
            scenario.onActivity(a -> a.onActivityResult(code[0], Activity.RESULT_OK, result));
            instrumentation.waitForIdleSync();
            assertTrue(staged.exists());
            assertEquals(body, new String(Files.readAllBytes(destination.toPath()), StandardCharsets.UTF_8));
        } finally {
            instrumentation.removeMonitor(monitor);
            staged.delete(); destination.delete();
        }
    }

    @Test public void cancelledPickerAfterRecreationDiscardsOnlyItsOwnStagedExport() throws Exception {
        File staged = stage("cancelled"), unrelated = stage("keep");
        Instrumentation.ActivityMonitor monitor = blockPicker();
        try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
            int[] code = new int[1];
            scenario.onActivity(a -> code[0] = request(a, staged));
            scenario.recreate();
            scenario.onActivity(a -> a.onActivityResult(code[0], Activity.RESULT_CANCELED, null));
            assertFalse(staged.exists());
            assertTrue(unrelated.exists());
        } finally {
            instrumentation.removeMonitor(monitor);
            staged.delete(); unrelated.delete();
        }
    }
}
