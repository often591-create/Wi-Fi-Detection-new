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
        try {
            String type = c.getContentResolver().getType(from);
            return "application/pdf".equals(type) || type == null && from.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".pdf");
        } catch (RuntimeException e) {
            return false;
        }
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
        Bitmap b = null;
        try (android.os.ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(from, "r")) {
            if (fd == null) return null;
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
        } finally {
            if (b != null) b.recycle();
        }
    }

    /** A company logo: PNG so a transparent background stays transparent, at most 800 px. */
    static String storeLogo(Context c, Uri from) { return store(c, from, 800, true); }

    private static String store(Context c, Uri from, int max, boolean png) {
        Bitmap b = null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = c.getContentResolver().openInputStream(from)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sampleSize(o.outWidth, o.outHeight, max);
            try (InputStream in = c.getContentResolver().openInputStream(from)) {
                b = BitmapFactory.decodeStream(in, null, d);
            }
            if (b == null) return null;
            b = downscale(b, max);
            return save(c, b, png);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return null;
        } finally {
            if (b != null) b.recycle();
        }
    }

    private static String save(Context c, Bitmap b, boolean png) throws IOException {
        File file = File.createTempFile(png ? "logo-" : "plan-", png ? ".png" : ".jpg", Backup.plans(c));
        boolean saved = false;
        try {
            try (FileOutputStream out = new FileOutputStream(file)) {
                if (!b.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, png ? 100 : 88, out))
                    throw new IOException("Image encoding failed");
            }
            saved = true;
            return file.getName();
        } finally {
            if (!saved) file.delete();
        }
    }

    static Bitmap load(Context c, String name) {
        if (name == null || name.isEmpty()) return null;
        File f = new File(Backup.plans(c), name);
        Bitmap b = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            // A long but thin legacy drawing can have very few pixels. Forcing its long side to
            // MAX would round the short side to one pixel and change its calibrated geometry.
            int sample = 1;
            while (((bounds.outWidth + (long) sample - 1) / sample)
                    * ((bounds.outHeight + (long) sample - 1) / sample) > (long) MAX * MAX) sample *= 2;
            if (bounds.outWidth < sample || bounds.outHeight < sample) return null;
            options.inSampleSize = sample;
            b = BitmapFactory.decodeFile(f.getPath(), options);
            if (b == null) return null;
            Bitmap result = b;
            b = null; // The caller owns the returned bitmap.
            return result;
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        } finally {
            if (b != null) b.recycle();
        }
    }

    private static int sampleSize(int width, int height, int max) {
        int sample = 1;
        while (width / sample > max * 2 || height / sample > max * 2) sample *= 2;
        return sample;
    }

    /** Recycles the source only after a separate scaled bitmap was successfully allocated. */
    private static Bitmap downscale(Bitmap source, int max) {
        double scale = Math.min(1, max / (double) Math.max(source.getWidth(), source.getHeight()));
        if (scale == 1) return source;
        Bitmap result = Bitmap.createScaledBitmap(source, Math.max(1, (int) Math.round(source.getWidth() * scale)),
                Math.max(1, (int) Math.round(source.getHeight() * scale)), true);
        if (result != source) source.recycle();
        return result;
    }
}
