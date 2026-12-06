package app.wifianalyzer.ui;

import android.os.Build;
import android.os.Bundle;
import android.widget.LinearLayout;
import app.wifianalyzer.BuildConfig;
import app.wifianalyzer.R;

/** Version, what changed, what data the app keeps and where it sends anything. */
public class AboutActivity extends BaseActivity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout page = Ui.page(this);
        Ui.card(page, getString(R.string.app_name)).addView(Ui.body(this, getString(R.string.about_version,
                BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, Build.MANUFACTURER + " " + Build.MODEL, Build.VERSION.RELEASE,
                Build.VERSION.SDK_INT)));
        Ui.card(page, getString(R.string.about_changes_title)).addView(Ui.body(this, getString(R.string.about_changes)));
        Ui.card(page, getString(R.string.about_privacy_title)).addView(Ui.body(this, getString(R.string.about_privacy)));
        Ui.card(page, getString(R.string.about_limits_title)).addView(Ui.body(this, getString(R.string.about_limits)));
        content(getString(R.string.about), true, Ui.scroll(page));
    }
}
