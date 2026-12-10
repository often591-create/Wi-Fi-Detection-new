package app.wifianalyzer.ui;

import static org.junit.Assert.*;

import android.os.SystemClock;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Runs the actual page, including an already-queued refresh from the preceding task. */
@RunWith(AndroidJUnit4.class)
public class ToolsPageTaskTest {
    private static Object field(Object target, String name) {
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void start(ToolsPage page, String title, CountDownLatch release,
                              AtomicReference<AtomicBoolean> cancel) {
        try {
            ToolsPage.Job task = (log, token) -> {
                cancel.set(token);
                assertTrue("Test did not release worker", release.await(10, TimeUnit.SECONDS));
            };
            Method run = ToolsPage.class.getDeclaredMethod("run", String.class, ToolsPage.Job.class);
            run.setAccessible(true);
            run.invoke(page, title, task);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    @Test public void aFinishedTasksRefreshCannotOverwriteTheNextTask() throws Exception {
        CountDownLatch first = new CountDownLatch(1), second = new CountDownLatch(1);
        AtomicReference<AtomicBoolean> cancelA = new AtomicReference<>(), cancelB = new AtomicReference<>();
        AtomicReference<ToolsPage> page = new AtomicReference<>();
        int[] oldGeneration = new int[1];
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(a -> {
                a.show(MainActivity.TOOLS);
                ToolsPage p = (ToolsPage) a.page(MainActivity.TOOLS);
                page.set(p);
                start(p, "task A", first, cancelA);
                oldGeneration[0] = (Integer) field(p, "taskGeneration");
            });
            first.countDown();
            AtomicBoolean busy = new AtomicBoolean(true);
            long until = SystemClock.uptimeMillis() + 5000;
            while (busy.get() && SystemClock.uptimeMillis() < until) {
                scenario.onActivity(a -> busy.set((Boolean) field(page.get(), "busy")));
                if (busy.get()) SystemClock.sleep(10);
            }
            assertFalse("First task did not finish", busy.get());
            scenario.onActivity(a -> {
                ToolsPage p = page.get();
                start(p, "task B", second, cancelB);
                TextView out = (TextView) field(p, "out");
                String expected = out.getText().toString();
                try {
                    Method refresh = ToolsPage.class.getDeclaredMethod("refreshLog", StringBuilder.class, int.class);
                    refresh.setAccessible(true);
                    // Equivalent to A's already-queued callback running after B starts, without timer flakiness.
                    refresh.invoke(p, new StringBuilder("stale task A output"), oldGeneration[0]);
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                assertEquals(expected, out.getText().toString());
                assertTrue(expected.startsWith("task B"));
                assertNotSame(cancelA.get(), field(p, "cancelled"));
                cancelA.get().set(true);
                assertFalse(((AtomicBoolean) field(p, "cancelled")).get());
            });
        } finally {
            first.countDown();
            second.countDown();
        }
    }
}
