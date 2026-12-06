package app.wifianalyzer.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import app.wifianalyzer.data.Backup;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Floor-plan images are copied into the app (scaled down), so they survive the gallery and go into backups.
 * A PDF (an architect's drawing, or a CAD layout plotted to PDF) is rendered to an image first.
 */
final class Plans {
    private Plans() { }

    static final int MAX = 2048;

    /** Copies the picked image; returns the stored file name, or null if it is not a readable image. */
    static String store(Context c, Uri from) { return store(c, from, MAX, false); }

    static boolean isPdf(Context c, Uri from) {
        String type = c.getContentResolver().getType(from);
        return "application/pdf".equals(type) || type == null && from.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".pdf");
    }

    /** Pages in a PDF, 0 if it cannot be read (encrypted, damaged). */
    static int pdfPages(Context c, Uri from) {
        try (android.os.ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(from, "r")) {
            if (fd == null) return 0;
            try (android.graphics.pdf.PdfRenderer r = new android.graphics.pdf.PdfRenderer(fd)) {
                return r.getPageCount();
            }
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }

    /** Renders one page (0-based) of a PDF on white, at most MAX pixels on its long side, and stores it. */
    static String storePdf(Context c, Uri from, int page) {
        try (android.os.ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(from, "r")) {
            if (fd == null) return null;
            Bitmap b;
            try (android.graphics.pdf.PdfRenderer r = new android.graphics.pdf.PdfRenderer(fd)) {
                if (page < 0 || page >= r.getPageCount()) return null;
                try (android.graphics.pdf.PdfRenderer.Page p = r.openPage(page)) {
                    float s = MAX / (float) Math.max(p.getWidth(), p.getHeight());
                    b = Bitmap.createBitmap(Math.max(1, Math.round(p.getWidth() * s)), Math.max(1, Math.round(p.getHeight() * s)),
                            Bitmap.Config.ARGB_8888);
                    b.eraseColor(0xffffffff);
                    android.graphics.Matrix m = new android.graphics.Matrix();
                    m.setScale(s, s);
                    p.render(b, null, m, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                }
            }
            return save(c, b, false);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    /** A company logo: PNG so a transparent background stays transparent, at most 800 px. */
    static String storeLogo(Context c, Uri from) { return store(c, from, 800, true); }

    private static String store(Context c, Uri from, int max, boolean png) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = c.getContentResolver().openInputStream(from)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            if (o.outWidth <= 0) return null;
            int sample = 1;
            while (o.outWidth / sample > max * 2 || o.outHeight / sample > max * 2) sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            Bitmap b;
            try (InputStream in = c.getContentResolver().openInputStream(from)) {
                b = BitmapFactory.decodeStream(in, null, d);
            }
            if (b == null) return null;
            float s = Math.min(1f, max / (float) Math.max(b.getWidth(), b.getHeight()));
            if (s < 1f) b = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * s), Math.round(b.getHeight() * s), true);
            return save(c, b, png);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    private static String save(Context c, Bitmap b, boolean png) throws IOException {
        String name = (png ? "logo-" : "plan-") + System.currentTimeMillis() + (png ? ".png" : ".jpg");
        try (FileOutputStream out = new FileOutputStream(new File(Backup.plans(c), name))) {
            b.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, png ? 100 : 88, out);
        }
        return name;
    }

    static Bitmap load(Context c, String name) {
        if (name == null || name.isEmpty()) return null;
        File f = new File(Backup.plans(c), name);
        return f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
    }
}
