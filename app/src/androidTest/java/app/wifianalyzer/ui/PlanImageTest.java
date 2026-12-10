package app.wifianalyzer.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.wifianalyzer.core.Idw;
import app.wifianalyzer.data.Backup;
import app.wifianalyzer.data.Store;
import app.wifianalyzer.ui.view.HeatmapView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Actual image/PDF imports and report rendering, including legal one-pixel-wide plans. */
@RunWith(AndroidJUnit4.class)
public class PlanImageTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    @Test public void thinPngPlansImportAndExportWithoutZeroOrUnboundedBitmaps() throws Exception {
        for (int[] size : new int[][]{{2048, 1}, {1, 2048}}) {
            File source = File.createTempFile("thin-plan-", ".png", context.getCacheDir());
            String stored = null;
            try {
                png(source, size[0], size[1]);
                stored = Plans.store(context, Uri.fromFile(source));
                assertNotNull(stored);
                checkReport(stored, size[0], size[1]);
            } finally {
                source.delete();
                if (stored != null) new File(Backup.plans(context), stored).delete();
            }
        }
    }

    @Test public void thinPdfPlansImportAndExportWithTheSameGeometry() throws Exception {
        for (int[] size : new int[][]{{2048, 1}, {1, 2048}}) {
            File source = File.createTempFile("thin-plan-", ".pdf", context.getCacheDir());
            String stored = null;
            try {
                PdfDocument document = new PdfDocument();
                try {
                    PdfDocument.Page page = document.startPage(new PdfDocument.PageInfo.Builder(size[0], size[1], 1).create());
                    page.getCanvas().drawColor(0xffeeeeee);
                    document.finishPage(page);
                    try (FileOutputStream output = new FileOutputStream(source)) { document.writeTo(output); }
                } finally {
                    document.close();
                }
                assertEquals(1, Plans.pdfPages(context, Uri.fromFile(source)));
                stored = Plans.storePdf(context, Uri.fromFile(source), 0);
                assertNotNull(stored);
                checkReport(stored, size[0], size[1]);
            } finally {
                source.delete();
                if (stored != null) new File(Backup.plans(context), stored).delete();
            }
        }
    }

    @Test public void lowPixelCountLegacyPlansKeepTheirCalibratedAspect() throws Exception {
        // A long edge alone is not a memory problem. Shrinking these images to 2048 × 1 (or its
        // transpose) would change the aspect by four, and invalidate the stored floor-plan scale.
        for (int[] size : new int[][]{{8192, 1}, {1, 8192}}) {
            File stored = File.createTempFile("legacy-plan-", ".png", Backup.plans(context));
            Bitmap image = null;
            try {
                png(stored, size[0], size[1]);
                image = Plans.load(context, stored.getName());
                assertNotNull(image);
                assertEquals(size[0], image.getWidth());
                assertEquals(size[1], image.getHeight());
                assertEquals(size[0] / (double) size[1], Surveys.aspect(image), 0);
            } finally {
                if (image != null) image.recycle();
                stored.delete();
            }
        }
    }

    private static void png(File file, int width, int height) throws Exception {
        Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try (FileOutputStream output = new FileOutputStream(file)) {
            image.eraseColor(0xffeeeeee);
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            image.recycle();
        }
    }

    private void checkReport(String name, int width, int height) throws Exception {
        Bitmap plan = Plans.load(context, name), rendered = null;
        File report = File.createTempFile("thin-report-", ".pdf", context.getCacheDir());
        try {
            assertNotNull(plan);
            assertEquals(width, plan.getWidth());
            assertEquals(height, plan.getHeight());
            List<Idw.Point> points = Arrays.asList(new Idw.Point(.2, .2, -50), new Idw.Point(.5, .5, -65),
                    new Idw.Point(.8, .8, -80));
            rendered = HeatmapView.render(plan, points, Arrays.asList("A", "B", "C"), 760, .5,
                    Collections.emptyList(), "Weak", "Node");
            assertTrue(rendered.getWidth() > 0 && rendered.getWidth() <= 2048);
            assertTrue(rendered.getHeight() > 0 && rendered.getHeight() <= 2048);
            assertFalse(rendered.isRecycled());
            assertFalse(plan.isRecycled());

            Store.Session session = new Store.Session();
            session.title = "Thin plan";
            session.kind = Store.WIFI;
            session.device = "Regression test";
            session.started = 1000;
            session.ended = 2000;
            session.plan = name;
            session.scale = .5;
            List<Store.WifiRow> rows = new ArrayList<>();
            for (int i = 0; i < points.size(); i++) {
                Store.WifiRow row = new Store.WifiRow();
                row.t = 1000 + i;
                row.mark = String.valueOf((char) ('A' + i));
                row.x = points.get(i).x;
                row.y = points.get(i).y;
                row.rssi = (int) points.get(i).value;
                rows.add(row);
            }
            assertTrue(PdfReport.write(context, session, rows, null, Uri.fromFile(report)));
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(report, ParcelFileDescriptor.MODE_READ_ONLY);
                 PdfRenderer pdf = new PdfRenderer(fd)) {
                assertTrue(pdf.getPageCount() >= 2);
            }
        } finally {
            if (rendered != null) rendered.recycle();
            if (plan != null) plan.recycle();
            report.delete();
        }
    }
}
