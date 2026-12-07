package app.wifianalyzer.data;

import android.content.Context;
import android.util.Log;
import app.wifianalyzer.BuildConfig;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Keeps the last crashes in a text file on the phone so a user can send them with "Share debug info".
 * Nothing is uploaded; the file only leaves the phone when the user shares it.
 */
public final class CrashLog {
    private CrashLog() { }

    static final int KEEP = 12_000;

    private static File file(Context c) { return new File(c.getFilesDir(), "crash.txt"); }

    public static void install(Context c) {
        Context app = c.getApplicationContext();
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                String entry = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())
                        + "  " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")  thread " + t.getName() + "\n"
                        + Log.getStackTraceString(e) + "\n";
                File f = file(app);
                String old = f.exists() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "";
                try (FileOutputStream o = new FileOutputStream(f, false)) {
                    o.write(tail(old + entry, KEEP).getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException | RuntimeException ignored) {
                // Never let the crash recorder hide the crash itself.
            }
            if (previous != null) previous.uncaughtException(t, e);
        });
    }

    /** The recorded crashes, newest last; empty when there are none. */
    public static String read(Context c) {
        File f = file(c);
        try {
            return f.exists() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            return "";
        }
    }

    /** Keeps the last {@code max} characters, starting at a line boundary so entries are not cut mid-line. */
    static String tail(String s, int max) {
        if (s.length() <= max) return s;
        String t = s.substring(s.length() - max);
        int nl = t.indexOf('\n');
        return nl >= 0 && nl + 1 < t.length() ? t.substring(nl + 1) : t;
    }
}
