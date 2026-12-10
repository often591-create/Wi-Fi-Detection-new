package app.wifianalyzer.ui;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.net.TrafficStats;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.data.Prefs;
import app.wifianalyzer.net.NetInfo;
import app.wifianalyzer.service.MonitorService;

/** Five tabs: home (diagnosis, monitor), Wi-Fi, survey, mobile network, tools. */
public class MainActivity extends BaseActivity {
    public static final String EXTRA_TAB = "tab";
    /** A survey to measure again after changes: opens the survey tab prepared for it. */
    public static final String EXTRA_REMEASURE = "remeasure";
    static final int HOME = 0, WIFI = 1, SURVEY = 2, CELL = 3, TOOLS = 4;
    private static final int[] TITLES = {R.string.tab_home, R.string.tab_wifi, R.string.tab_survey, R.string.tab_cell, R.string.tab_tools};
    private static final int[] ICONS = {R.drawable.ic_tab_home, R.drawable.ic_tab_wifi, R.drawable.ic_tab_survey,
            R.drawable.ic_tab_cell, R.drawable.ic_tab_tools};

    private final Page[] pages = new Page[5];
    private final LinearLayout[] tabs = new LinearLayout[5];
    /** Tabs left out in simple mode. */
    private final boolean[] off = new boolean[5];
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SwipeHost host;
    private TextView title;
    /** Traffic of the whole phone right now, top right on every tab. */
    private TextView speed;
    private long speedAt, speedRx, speedTx;
    private int current = -1;
    private boolean visible;
    private android.net.wifi.WifiManager.WifiLock latencyLock;
    /** Android 13+: back goes to the home tab first (registered only while another tab is shown). */
    private Object backToHome;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            speed();
            if (current >= 0) pages[current].tick();
            ui.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = frame;
        title = Ui.text(this, "", 22, R.color.text);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 4));
        Ui.heading(title);
        speed = Ui.text(this, "", 12, R.color.text2);
        speed.setGravity(Gravity.END);
        speed.setFontFeatureSettings("tnum");
        speed.setPadding(0, Ui.dp(this, 8), Ui.dp(this, 16), 0);
        LinearLayout head = Ui.row(this);
        head.addView(title, Ui.weight());
        head.addView(speed);
        root.addView(head);
        host = new SwipeHost(this, new SwipeHost.Pager() {
            @Override public View neighbour(int step) {
                int n = next(step);
                return n < 0 ? null : pages[n].view();
            }

            @Override public void move(int step) {
                int n = next(step);
                if (n >= 0) show(n);
            }
        });
        root.addView(host, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(getColor(R.color.surface));
        for (int i = 0; i < 5; i++) {
            final int n = i;
            LinearLayout t = Ui.column(this);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            ImageView icon = new ImageView(this);
            icon.setImageResource(ICONS[i]);
            int pad = Ui.dp(this, 4);
            icon.setPadding(pad * 3, pad, pad * 3, pad);
            t.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 30)));
            TextView label = new TextView(this);
            label.setText(TITLES[i]);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            label.setGravity(Gravity.CENTER);
            t.addView(label);
            t.setContentDescription(getString(TITLES[i]));
            t.setClickable(true);
            t.setFocusable(true);
            t.setOnClickListener(v -> show(n));
            tabs[i] = t;
            bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        }
        root.addView(bar);
        setContentView(root);
        pages[HOME] = new HomePage(this);
        pages[WIFI] = new WifiPage(this);
        pages[SURVEY] = new SurveyPage(this);
        pages[CELL] = new CellPage(this);
        pages[TOOLS] = new ToolsPage(this);
        if (b != null) ((SurveyPage) pages[SURVEY]).restoreState(b.getBundle("survey.form"));
        off[SURVEY] = !Prefs.pro(this);
        for (int i = 0; i < tabs.length; i++) tabs[i].setVisibility(off[i] ? View.GONE : View.VISIBLE);
        chooseMode();
        show(getIntent().getIntExtra(EXTRA_TAB, b == null ? HOME : b.getInt("tab", HOME)));
        if (b == null) remeasure(getIntent());
        // The monitor survives reboots via BootReceiver; this restarts it if the system stopped it.
        if (Prefs.monitorOn(this) && !MonitorService.running) {
            try {
                MonitorService.start(this);
            } catch (RuntimeException ignored) {
            }
        }
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.hasExtra(EXTRA_TAB)) show(i.getIntExtra(EXTRA_TAB, HOME));
        remeasure(i);
    }

    private void remeasure(Intent i) {
        long id = i.getLongExtra(EXTRA_REMEASURE, 0);
        if (id <= 0) return;
        i.removeExtra(EXTRA_REMEASURE);
        new Thread(() -> {
            app.wifianalyzer.data.Store.Session s = app.wifianalyzer.data.Store.session(this, id);
            runOnUiThread(() -> {
                if (s == null || off[SURVEY]) return;
                show(SURVEY);
                ((SurveyPage) pages[SURVEY]).remeasure(s);
            });
        }).start();
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("tab", current);
        b.putBundle("survey.form", ((SurveyPage) pages[SURVEY]).saveState());
    }

    @Override protected void onDocumentResult(String operation, Bundle args, android.net.Uri uri) {
        if ("survey.plan".equals(operation)) {
            show(SURVEY);
            ((SurveyPage) pages[SURVEY]).planPicked(uri);
        } else super.onDocumentResult(operation, args, uri);
    }

    @Override protected void onPermissionsComplete(String operation, Bundle args) {
        if (operation.startsWith("home.")) {
            pages[HOME].view();
            ((HomePage) pages[HOME]).permissionsComplete(operation);
        } else if ("wifi.scan".equals(operation)) {
            pages[WIFI].view();
            ((WifiPage) pages[WIFI]).permissionsComplete();
        } else if (operation.startsWith("cell.")) {
            pages[CELL].view();
            ((CellPage) pages[CELL]).permissionsComplete(operation, args);
        } else if ("survey.record".equals(operation)) {
            pages[SURVEY].view();
            ((SurveyPage) pages[SURVEY]).permissionsComplete(args);
        } else if ("tools.observe".equals(operation)) {
            pages[TOOLS].view();
            ((ToolsPage) pages[TOOLS]).permissionsComplete();
        } else super.onPermissionsComplete(operation, args);
    }

    /** The visible tab {@code step} places away from the current one, or -1. */
    private int next(int step) {
        int n = current + step;
        while (n >= 0 && n < pages.length && off[n]) n += step;
        return n < 0 || n >= pages.length ? -1 : n;
    }

    /** First start: ask who will use the app. Skipped under instrumentation so tests see the screens. */
    private void chooseMode() {
        if (Prefs.modeChosen(this)) return;
        try {
            Class.forName("androidx.test.platform.app.InstrumentationRegistry");
            return;
        } catch (ClassNotFoundException ignored) {
        }
        new android.app.AlertDialog.Builder(this).setTitle(R.string.mode_title).setMessage(R.string.mode_message)
                .setPositiveButton(R.string.mode_simple, (d, w) -> setMode(false))
                .setNegativeButton(R.string.mode_pro, (d, w) -> setMode(true))
                .setCancelable(false).show();
    }

    void setMode(boolean pro) {
        Prefs.put(this, "pro", pro);
        recreate();
    }

    void show(int n) {
        if (n < 0 || n >= pages.length || off[n]) n = HOME;
        if (current == n) return;
        if (current >= 0) pages[current].hidden();
        int dir = current < 0 ? 0 : n > current ? 1 : -1;
        current = n;
        host.show(pages[n].view(), dir);
        title.setText(TITLES[n]);
        for (int i = 0; i < tabs.length; i++) {
            int color = getColor(i == n ? R.color.accent : R.color.text2);
            ImageView icon = (ImageView) tabs[i].getChildAt(0);
            icon.setColorFilter(color);
            if (i == n) {
                android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
                pill.setColor(getColor(R.color.accent) & 0x00ffffff | 0x2e000000);
                pill.setCornerRadius(Ui.dp(this, 14));
                icon.setBackground(pill);
            } else {
                icon.setBackground(null);
            }
            ((TextView) tabs[i].getChildAt(1)).setTextColor(color);
            tabs[i].setSelected(i == n);
        }
        pages[n].shown();
        if (visible) pages[n].tick();
        backHandling(n != HOME);
    }

    private void backHandling(boolean intercept) {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        android.window.OnBackInvokedDispatcher d = getOnBackInvokedDispatcher();
        if (intercept && backToHome == null) {
            android.window.OnBackInvokedCallback cb = () -> show(HOME);
            d.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
            backToHome = cb;
        } else if (!intercept && backToHome != null) {
            d.unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) backToHome);
            backToHome = null;
        }
    }

    /** Counts what the phone already transfers; sends nothing of its own. */
    private void speed() {
        long now = SystemClock.elapsedRealtime();
        long rx = TrafficStats.getTotalRxBytes(), tx = TrafficStats.getTotalTxBytes();
        if (rx == TrafficStats.UNSUPPORTED || tx == TrafficStats.UNSUPPORTED) return;
        // The first reading, and one right after another, only set the starting point.
        if (speedAt != 0 && now - speedAt < 500) return;
        double seconds = (now - speedAt) / 1000.0;
        String down = speedAt == 0 ? "-" : Fmt.rate(Math.max(0, rx - speedRx) / seconds);
        String up = speedAt == 0 ? "-" : Fmt.rate(Math.max(0, tx - speedTx) / seconds);
        speed.setText("↓ " + down + "\n↑ " + up);
        speedAt = now;
        speedRx = rx;
        speedTx = tx;
    }

    int current() { return current; }

    /** For tests. */
    Page page(int n) { return pages[n]; }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        speedAt = 0;
        lowLatency(true);
        if (current >= 0) pages[current].shown();
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    @Override protected void onPause() {
        visible = false;
        lowLatency(false);
        if (current >= 0) pages[current].hidden();
        super.onPause();
    }

    /** Android 12 and older: back goes to the home tab first (13+ uses the callback registered in show()). */
    @Override public boolean onKeyDown(int code, android.view.KeyEvent e) {
        if (code == android.view.KeyEvent.KEYCODE_BACK && current != HOME && android.os.Build.VERSION.SDK_INT < 33) {
            show(HOME);
            return true;
        }
        return super.onKeyDown(code, e);
    }

    /** Low-latency Wi-Fi mode is only honoured while the app is in front with the screen on. */
    @SuppressWarnings("deprecation")
    void lowLatency(boolean front) {
        if (latencyLock == null) {
            int mode = android.os.Build.VERSION.SDK_INT >= 29 ? android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    : android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            latencyLock = NetInfo.wifi(this).createWifiLock(mode, "wifianalyzer:latency");
            latencyLock.setReferenceCounted(false);
        }
        if (front && Prefs.lowLatency(this)) latencyLock.acquire();
        else if (latencyLock.isHeld()) latencyLock.release();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (latencyLock != null && latencyLock.isHeld()) latencyLock.release();
        super.onDestroy();
    }
}
