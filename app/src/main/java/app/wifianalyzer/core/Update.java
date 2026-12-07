package app.wifianalyzer.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compares the running build with the newest GitHub Release. Pure Java so it can be unit tested.
 * Release tags look like {@code v4.2.2-build-7}; CI builds versionCode as {@link #CODE_BASE} + the build number,
 * so the tag alone tells whether it is newer than the installed app.
 */
public final class Update {
    private Update() { }

    /** Must match the base in app/build.gradle. */
    public static final int CODE_BASE = 2000;
    public static final String API = "https://api.github.com/repos/often591-create/Wi-Fi-Detection-new/releases/latest";
    public static final String PAGE = "https://github.com/often591-create/Wi-Fi-Detection-new/releases/latest";

    private static final Pattern TAG = Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern BUILD = Pattern.compile("^v?(.+?)-build-(\\d+)$");

    public static final class Result {
        public final String version;
        public final int code;
        public final boolean newer;

        Result(String version, int code, boolean newer) {
            this.version = version;
            this.code = code;
            this.newer = newer;
        }
    }

    /** Reads the release JSON; returns null when it has no tag this app can compare. */
    public static Result parse(String json, int currentCode) {
        if (json == null) return null;
        Matcher t = TAG.matcher(json);
        if (!t.find()) return null;
        Matcher b = BUILD.matcher(t.group(1));
        if (!b.matches()) return null;
        int code;
        try {
            code = CODE_BASE + Integer.parseInt(b.group(2));
        } catch (NumberFormatException e) {
            return null;
        }
        return new Result(b.group(1), code, code > currentCode);
    }
}
