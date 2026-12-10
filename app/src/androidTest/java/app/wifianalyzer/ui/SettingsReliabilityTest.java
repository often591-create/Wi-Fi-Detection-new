package app.wifianalyzer.ui;

import static org.junit.Assert.*;
import android.content.Context;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.wifianalyzer.data.Prefs;
import java.lang.reflect.Method;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class SettingsReliabilityTest {
    @Test public void lateDialogsDoNotUseDestroyedActivity() {
        SettingsActivity[] old = new SettingsActivity[1];
        try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
            scenario.onActivity(a -> old[0] = a);
            scenario.recreate();
            scenario.onActivity(a -> {
                assertTrue(old[0].isDestroyed());
                assertFalse(old[0].isFinishing());
                assertFalse(Ui.canShow(old[0]));
                Ui.message(old[0], "late result", "finished");
                Ui.confirm(old[0], "late confirmation", "apply", () -> fail("Old callback must not run"));
                Ui.input(old[0], "late input", "", null, false, s -> fail("Old callback must not run"));
                assertTrue(Ui.canShow(a));
            });
        }
    }

    @Test public void invalidManualCalibrationCannotEraseOrWrapExistingValue() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        int previous = Prefs.calibration(context);
        Method edit = SettingsActivity.class.getDeclaredMethod("manualCalibration", String.class);
        edit.setAccessible(true);
        try {
            for (String bad : new String[]{"", "NaN", "Infinity", "1000000000000000000", "21"}) {
                Prefs.get(context).edit().putInt("calib", 7).commit();
                try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
                    scenario.onActivity(a -> {
                        try { edit.invoke(a, bad); } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                        assertEquals("invalid value: " + bad, 7, Prefs.calibration(a));
                    });
                }
            }
            try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
                scenario.onActivity(a -> {
                    try { edit.invoke(a, "-3.5"); } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                    assertEquals(-3, Prefs.calibration(a));
                });
            }
        } finally { Prefs.get(context).edit().putInt("calib", previous).commit(); }
    }
}
