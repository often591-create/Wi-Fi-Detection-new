package app.wifianalyzer.ui;

import android.view.View;

/** One tab of the main screen. */
abstract class Page {
    final MainActivity a;
    private View view;

    Page(MainActivity a) { this.a = a; }

    abstract View build();

    View view() {
        if (view == null) view = build();
        return view;
    }

    /** The tab became visible. */
    void shown() { }

    void hidden() { }

    /** Once a second while visible and the app is in front. */
    void tick() { }
}
