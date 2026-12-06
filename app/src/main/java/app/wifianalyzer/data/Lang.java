package app.wifianalyzer.data;

import android.content.Context;
import android.content.res.Configuration;
import android.os.LocaleList;
import java.util.Locale;

/**
 * The app's own language setting: English (values), Traditional Chinese with Taiwan terms
 * (values-b+zh+Hant) or Simplified Chinese with mainland terms (values-zh-rCN).
 */
public final class Lang {
    private Lang() { }

    /** Same order as the lang_names array. */
    public static final String[] TAGS = {"zh-CN", "zh-TW", "en"};

    /** The chosen language, or -1 when none was chosen and the app follows the phone. */
    private static int saved(Context c) {
        String tag = prefs(c).getString("lang", "");
        for (int i = 0; i < TAGS.length; i++) if (TAGS[i].equals(tag)) return i;
        return -1;
    }

    /** The language shown: the chosen one, otherwise the one matching the phone. */
    public static int index(Context c) {
        int i = saved(c);
        if (i >= 0) return i;
        Locale l = android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0);
        if (!"zh".equals(l.getLanguage())) return 2;
        String r = l.getCountry();
        return "Hant".equals(l.getScript()) || "TW".equals(r) || "HK".equals(r) || "MO".equals(r) ? 1 : 0;
    }

    public static void set(Context c, int i) { prefs(c).edit().putString("lang", TAGS[i]).commit(); }

    // Read directly: in attachBaseContext the application context may not be ready yet.
    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    /** A context that uses the chosen language, or {@code base} when following the system. */
    public static Context wrap(Context base) {
        int i = saved(base);
        // Nothing chosen (or a choice that no longer exists): follow the phone.
        if (i < 0) return base;
        String tag = TAGS[i];
        Locale l = Locale.forLanguageTag(tag);
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.setLocales(new LocaleList(l));
        return base.createConfigurationContext(cfg);
    }

    /** True when the text shown is Chinese, which uses full-width punctuation. */
    public static boolean chinese(Context c) {
        Locale l = c.getResources().getConfiguration().getLocales().get(0);
        return "zh".equals(l.getLanguage());
    }

    /** Turns full-width Chinese punctuation in a code-built label into ASCII when the text is not Chinese. */
    public static String fw(Context c, String s) {
        if (chinese(c)) return s;
        return s.replace("　", "  ").replace("：", ": ").replace("（", " (").replace("）", ")").replace("，", ", ");
    }
}
