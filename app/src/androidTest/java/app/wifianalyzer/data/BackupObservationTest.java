package app.wifianalyzer.data;

import static org.junit.Assert.*;

import android.content.Context;
import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Restore must reject invalid imported settings and must not replace an unsaved observation. */
@RunWith(AndroidJUnit4.class)
public class BackupObservationTest {
    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private File backup, changed;
    private long marker = -1, saved = -1;

    @Before public void setup() throws Exception {
        assertFalse(Store.hasObservation());
        assertNull(PendingObservation.get(c));
        backup = File.createTempFile("observe-backup-", ".zip", c.getCacheDir());
        changed = File.createTempFile("observe-bad-settings-", ".zip", c.getCacheDir());
        Backup.export(c, Uri.fromFile(backup));
        long now = System.currentTimeMillis();
        marker = Store.addSession(c, Store.WIFI, now, now, "restore-marker-" + UUID.randomUUID(), null);
        assertTrue(marker > 0); // This row is absent from the backup; a swap would remove it.
    }

    @After public void cleanup() {
        Store.endObservation();
        if (PendingObservation.get(c) != null) saved = PendingObservation.save(c);
        if (marker > 0) Store.deleteSession(c, marker);
        if (saved > 0) Store.deleteSession(c, saved);
        if (backup != null) backup.delete();
        if (changed != null) changed.delete();
    }

    private void replaceSettings(String settings) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new FileInputStream(backup));
             ZipOutputStream out = new ZipOutputStream(new FileOutputStream(changed))) {
            byte[] buf = new byte[8192];
            for (ZipEntry entry; (entry = in.getNextEntry()) != null;) {
                out.putNextEntry(new ZipEntry(entry.getName()));
                if ("settings.json".equals(entry.getName())) out.write(settings.getBytes(StandardCharsets.UTF_8));
                else for (int n; (n = in.read(buf)) > 0;) out.write(buf, 0, n);
                out.closeEntry();
            }
        }
    }

    @Test public void wrongBooleanOrReportTypeIsRejectedBeforeReplacingData() throws Exception {
        boolean pro = Prefs.pro(c);
        // These are explicitly malformed imports, not settings written by a normal app backup.
        for (String settings : new String[]{"{\"pro\":\"true\"}", "{\"rCompany\":true}"}) {
            replaceSettings(settings);
            assertFalse(Backup.restore(c, Uri.fromFile(changed)));
            assertNotNull(Store.session(c, marker));
            assertEquals(pro, Prefs.pro(c));
        }
    }

    @Test public void activeOrPendingObservationBlocksTheDatabaseSwap() throws Exception {
        assertTrue(Store.beginObservation());
        try {
            try { Backup.restore(c, Uri.fromFile(backup)); fail("running observation must block restore"); }
            catch (IOException expected) { assertTrue(expected.getMessage().contains("analysis")); }
            assertNotNull(Store.session(c, marker));
        } finally { Store.endObservation(); }
        long now = System.currentTimeMillis();
        PendingObservation.Result result = PendingObservation.retain(c, now - 1000, now, Json.obj());
        try { Backup.restore(c, Uri.fromFile(backup)); fail("unsaved result must block restore"); }
        catch (IOException expected) { assertTrue(expected.getMessage().contains("analysis")); }
        assertSame(result, PendingObservation.get(c));
        assertNotNull(Store.session(c, marker));
        saved = PendingObservation.save(c);
        assertTrue(saved > 0);
        assertNull(PendingObservation.get(c));
    }
}
