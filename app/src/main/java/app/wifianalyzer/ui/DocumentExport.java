package app.wifianalyzer.ui;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import app.wifianalyzer.R;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.UUID;

/** Export work belongs to the screen's retained state, not to its old Activity instance. */
final class DocumentExport {
    static final String OPERATION = "export-file";
    private static final int PREPARING = 0, READY = 1, PICKER = 2, COPYING = 3, SUCCEEDED = 4, FAILED = 5;
    interface Writer { boolean write(Uri destination) throws Exception; }
    private DocumentExport() { }

    static void text(BaseActivity activity, String mime, String name, int title, String body, boolean bom) {
        Context context = activity.getApplicationContext();
        prepare(activity, mime, name, title, uri -> Share.write(context, uri, body, bom));
    }

    static void prepare(BaseActivity activity, String mime, String name, int title, Writer writer) {
        activity.exports().prepare(mime, name, title, writer);
    }

    static void finish(BaseActivity activity, Bundle args, Uri destination) {
        activity.exports().finish(args, destination);
    }

    static void cancel(BaseActivity activity, Bundle args) { activity.exports().cancel(args); }

    /** Only small keys and phases go into a Bundle. A live worker is retained across configuration changes. */
    static final class State {
        private final Context context;
        private final Handler ui = new Handler(Looper.getMainLooper());
        private final LinkedHashMap<String, Job> jobs = new LinkedHashMap<>();
        private BaseActivity owner;
        private boolean resumed, closed;

        State(Context context, Bundle saved) {
            this.context = context.getApplicationContext();
            if (saved == null) return;
            ArrayList<Bundle> requests = saved.getParcelableArrayList("jobs");
            if (requests == null) return;
            for (Bundle args : requests) {
                File staged = file(context, args);
                if (staged == null) continue;
                Job job = new Job(args);
                // No retained worker means the process ended. Never offer an incomplete .part file.
                if (job.phase == PREPARING || job.phase == READY)
                    job.phase = staged.isFile() ? READY : FAILED;
                else if (job.phase == COPYING) job.phase = FAILED;
                jobs.put(job.key(), job);
                remove(partial(staged));
            }
        }

        void attach(BaseActivity activity) { owner = activity; }
        void resume() { resumed = true; dispatch(); }
        void pause() { resumed = false; }

        void detach(BaseActivity activity, boolean changingConfiguration) {
            if (owner != activity) return;
            owner = null;
            resumed = false;
            if (changingConfiguration) return;
            closed = true;
            for (Job job : jobs.values()) {
                job.cancelled = true;
                // A running copy owns its input until it closes it. The worker will then clean up.
                if (job.phase != COPYING && job.phase != PREPARING) cleanup(job);
            }
            jobs.clear();
        }

        Bundle save() {
            Bundle out = new Bundle();
            ArrayList<Bundle> list = new ArrayList<>();
            for (Job job : jobs.values()) {
                Bundle args = new Bundle(job.args);
                args.putInt("phase", job.phase);
                list.add(args);
            }
            out.putParcelableArrayList("jobs", list);
            return out;
        }

        private void prepare(String mime, String name, int title, Writer writer) {
            Bundle args = new Bundle();
            args.putString("file", UUID.randomUUID() + ".export");
            args.putString("mime", mime);
            args.putString("name", name);
            args.putInt("title", title);
            Job job = new Job(args);
            jobs.put(job.key(), job); // Registered before the worker starts, including onSaveInstanceState.
            new Thread(() -> {
                File staged = file(context, args), part = partial(staged);
                boolean ok = false;
                try {
                    File dir = staged.getParentFile();
                    if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("export directory");
                    if (!job.cancelled && writer.write(Uri.fromFile(part)) && part.isFile()) {
                        try (FileOutputStream sync = new FileOutputStream(part, true)) { sync.getFD().sync(); }
                        ok = !job.cancelled && part.renameTo(staged);
                    }
                } catch (Exception | OutOfMemoryError ignored) { }
                finally { remove(part); }
                final boolean ready = ok;
                ui.post(() -> {
                    job.phase = ready ? READY : FAILED;
                    if (closed || job.cancelled) { cleanup(job); return; }
                    dispatch();
                });
            }, "prepare-export").start();
        }

        private void finish(Bundle args, Uri destination) {
            File staged = file(context, args);
            if (staged == null) return;
            Job job = jobs.get(staged.getName());
            if (job == null) {
                // A request opened by an earlier version, or restored directly by the picker.
                job = new Job(args);
                jobs.put(job.key(), job);
            }
            if (job.phase == COPYING || job.phase == SUCCEEDED) return;
            job.phase = COPYING;
            final Job writing = job;
            new Thread(() -> {
                boolean ok = false;
                try (FileInputStream in = new FileInputStream(staged);
                     OutputStream out = context.getContentResolver().openOutputStream(destination, "wt")) {
                    if (out == null) throw new IOException("destination unavailable");
                    byte[] buffer = new byte[32768];
                    int count;
                    while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                    out.flush();
                    ok = true;
                } catch (IOException | RuntimeException ignored) { ok = false; }
                final boolean saved = ok;
                ui.post(() -> {
                    writing.phase = saved ? SUCCEEDED : FAILED;
                    if (closed || writing.cancelled) { cleanup(writing); return; }
                    dispatch();
                });
            }, "complete-export").start();
        }

        private void cancel(Bundle args) {
            File staged = file(context, args);
            if (staged == null) return;
            Job job = jobs.remove(staged.getName());
            if (job == null) { remove(staged); remove(partial(staged)); }
            else { job.cancelled = true; cleanup(job); }
            dispatch();
        }

        private void dispatch() {
            BaseActivity activity = owner;
            if (!resumed || closed || activity == null || activity.isDestroyed() || activity.isFinishing()) return;
            for (Job job : new ArrayList<>(jobs.values())) {
                if (job.phase == SUCCEEDED || job.phase == FAILED) {
                    jobs.remove(job.key());
                    cleanup(job);
                    Ui.message(activity, activity.getString(job.args.getInt("title", R.string.saved)),
                            activity.getString(job.phase == SUCCEEDED ? R.string.saved : R.string.save_failed));
                } else if (job.phase == READY && !activity.documentsPending()) {
                    job.phase = PICKER; // Mark before launch; cancellation may dispatch synchronously.
                    activity.createDocument(job.args.getString("mime", "application/octet-stream"),
                            job.args.getString("name", "export"), OPERATION, job.args);
                }
            }
        }

        private void cleanup(Job job) {
            File staged = file(context, job.args);
            remove(staged);
            if (staged != null) remove(partial(staged));
        }
    }

    private static final class Job {
        final Bundle args;
        int phase;
        volatile boolean cancelled;
        Job(Bundle args) { this.args = new Bundle(args); phase = args.getInt("phase", PREPARING); }
        String key() { return args.getString("file", ""); }
    }

    private static File file(Context context, Bundle args) {
        String name = args.getString("file", "");
        if (!name.matches("[0-9a-fA-F-]{36}\\.export")) return null;
        return new File(new File(context.getFilesDir(), "pending-exports"), name);
    }

    private static File partial(File staged) { return new File(staged.getPath() + ".part"); }
    private static void remove(File file) { if (file != null) file.delete(); }
}
