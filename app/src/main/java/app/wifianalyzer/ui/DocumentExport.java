package app.wifianalyzer.ui;

import android.net.Uri;
import android.os.Bundle;
import app.wifianalyzer.R;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.UUID;

/** Stages an export before opening the picker. Only its durable file key is saved with the request. */
final class DocumentExport {
    static final String OPERATION = "export-file";
    interface Writer { boolean write(Uri destination) throws Exception; }
    private DocumentExport() { }

    static void text(BaseActivity activity, String mime, String name, int title, String body, boolean bom) {
        prepare(activity, mime, name, title, uri -> Share.write(activity, uri, body, bom));
    }

    static void prepare(BaseActivity activity, String mime, String name, int title, Writer writer) {
        new Thread(() -> {
            File staged = null;
            boolean ok = false;
            try {
                File dir = new File(activity.getFilesDir(), "pending-exports");
                if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("export directory");
                staged = new File(dir, UUID.randomUUID() + ".export");
                ok = writer.write(Uri.fromFile(staged)) && staged.isFile();
            } catch (Exception ignored) { }
            final File file = staged;
            final boolean ready = ok;
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed() || activity.isFinishing()) { remove(file); return; }
                if (!ready) {
                    remove(file);
                    Ui.message(activity, activity.getString(title), activity.getString(R.string.save_failed));
                    return;
                }
                Bundle args = new Bundle();
                args.putString("file", file.getName());
                args.putInt("title", title);
                activity.createDocument(mime, name, OPERATION, args);
            });
        }, "prepare-export").start();
    }

    static void finish(BaseActivity activity, Bundle args, Uri destination) {
        new Thread(() -> {
            File file = file(activity, args);
            boolean ok = false;
            if (file != null) {
                try (FileInputStream in = new FileInputStream(file);
                     OutputStream out = activity.getContentResolver().openOutputStream(destination, "wt")) {
                    if (out == null) throw new IOException("destination unavailable");
                    byte[] buffer = new byte[32768];
                    int count;
                    while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                    out.flush();
                    ok = true;
                } catch (IOException | RuntimeException ignored) { ok = false; }
            }
            remove(file);
            final boolean saved = ok;
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed())
                    Ui.message(activity, activity.getString(args.getInt("title", R.string.saved)),
                            activity.getString(saved ? R.string.saved : R.string.save_failed));
            });
        }, "complete-export").start();
    }

    static void cancel(BaseActivity activity, Bundle args) { remove(file(activity, args)); }

    private static File file(BaseActivity activity, Bundle args) {
        String name = args.getString("file", "");
        if (!name.matches("[0-9a-fA-F-]{36}\\.export")) return null;
        return new File(new File(activity.getFilesDir(), "pending-exports"), name);
    }

    private static void remove(File file) { if (file != null) file.delete(); }
}
