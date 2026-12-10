package app.wifianalyzer.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import app.wifianalyzer.R;

/** The app's small widget kit: every screen is built from these, so look and spacing stay consistent. */
public final class Ui {
    private Ui() { }
    private static final java.util.Map<Activity, java.util.List<AlertDialog>> dialogs = new java.util.IdentityHashMap<>();

    public interface Text { void done(String value); }

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static int color(Context c, int id) { return c.getColor(id); }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }

    public static LinearLayout.LayoutParams match(int height) { return new LinearLayout.LayoutParams(-1, height); }

    /** Page container: vertical, padded, scrollable. */
    public static LinearLayout page(Context c) {
        LinearLayout l = column(c);
        int p = dp(c, 12);
        l.setPadding(p, p / 2, p, dp(c, 24));
        return l;
    }

    public static ScrollView scroll(View v) {
        ScrollView s = new ScrollView(v.getContext());
        s.setFillViewport(true);
        s.addView(v);
        return s;
    }

    public static TextView text(Context c, CharSequence s, float sp, int colorId) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color(c, colorId));
        t.setLineSpacing(0, 1.12f);
        int p = dp(c, 4);
        t.setPadding(p, p, p, p);
        return t;
    }

    public static TextView body(Context c, CharSequence s) { return text(c, s, 14, R.color.text); }

    public static TextView note(Context c, CharSequence s) { return text(c, s, 12.5f, R.color.text2); }

    public static TextView title(Context c, CharSequence s) {
        TextView t = text(c, s, 16, R.color.text);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        heading(t);
        return t;
    }

    /** Big headline number, e.g. "-58 dBm". */
    public static TextView big(Context c) {
        TextView t = text(c, "", 34, R.color.text);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    public static Button button(Context c, CharSequence s, View.OnClickListener l) {
        return button(c, s, false, l);
    }

    /** Filled accent button for the main action of a screen. */
    public static Button primary(Context c, CharSequence s, View.OnClickListener l) {
        return button(c, s, true, l);
    }

    private static Button button(Context c, CharSequence s, boolean primary, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(color(c, primary ? R.color.on_accent : R.color.text));
        b.setOnClickListener(l);
        b.setMinHeight(dp(c, 48));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color(c, primary ? R.color.accent : R.color.surface2));
        shape.setCornerRadius(dp(c, 12));
        RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(0x33808080), shape, null);
        b.setBackground(new InsetDrawable(ripple, dp(c, 3)));
        b.setStateListAnimator(null);
        return b;
    }

    /** Rounded card with a title; returns the card so callers add content to it. */
    public static LinearLayout card(ViewGroup parent, CharSequence title) {
        Context c = parent.getContext();
        LinearLayout card = column(c);
        GradientDrawable g = new GradientDrawable();
        g.setColor(color(c, R.color.surface));
        g.setCornerRadius(dp(c, 18));
        g.setStroke(1, color(c, R.color.line));
        card.setBackground(g);
        card.setElevation(dp(c, 1));
        int p = dp(c, 14);
        card.setPadding(p, p, p, p);
        if (title != null) card.addView(title(c, title));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 12);
        parent.addView(card, lp);
        return card;
    }

    /** Two buttons side by side. */
    public static LinearLayout pair(Context c, View a, View b) {
        LinearLayout r = row(c);
        r.addView(a, weight());
        r.addView(b, weight());
        return r;
    }

    /** Colour for a 0 (excellent) … 4 (very poor) level. */
    public static int levelColor(Context c, int level) {
        return color(c, level <= 1 ? R.color.good : level == 2 ? R.color.accent : level == 3 ? R.color.warn : R.color.bad);
    }

    public static void message(Context c, CharSequence title, CharSequence body) {
        if (!canShow(c)) return;
        showDialog(c, new AlertDialog.Builder(c).setTitle(title).setMessage(body).setPositiveButton(R.string.ok, null).create());
    }

    public static void confirm(Context c, CharSequence message, CharSequence action, final Runnable yes) {
        if (!canShow(c)) return;
        showDialog(c, new AlertDialog.Builder(c).setMessage(message)
                .setPositiveButton(action, (DialogInterface d, int w) -> yes.run())
                .setNegativeButton(R.string.cancel, null).create());
    }

    public static void input(Context c, CharSequence title, CharSequence hint, String initial, boolean number, final Text done) {
        input(c, title, hint, initial, number ? InputType.TYPE_CLASS_NUMBER : 0, done);
    }

    /** A decimal number that may be negative (dBm, metres). */
    public static final int DECIMAL = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED;

    public static void input(Context c, CharSequence title, CharSequence hint, String initial, int type, final Text done) {
        if (!canShow(c)) return;
        final EditText e = new EditText(c);
        e.setHint(hint);
        e.setSingleLine(true);
        if (initial != null) e.setText(initial);
        if (type != 0) e.setInputType(type);
        LinearLayout box = column(c);
        int p = dp(c, 20);
        box.setPadding(p, dp(c, 8), p, 0);
        box.addView(e);
        showDialog(c, new AlertDialog.Builder(c).setTitle(title).setView(box)
                .setPositiveButton(R.string.ok, (DialogInterface d, int w) -> done.done(e.getText().toString().trim()))
                .setNegativeButton(R.string.cancel, null).create());
    }

    /** A delayed result must never add a window to an Activity destroyed by rotation or Back. */
    static boolean canShow(Context context) {
        Activity activity = activity(context);
        return activity == null || !activity.isFinishing() && !activity.isDestroyed();
    }

    private static Activity activity(Context context) {
        Context c = context;
        while (c instanceof android.content.ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            Context base = ((android.content.ContextWrapper) c).getBaseContext();
            if (base == c) break;
            c = base;
        }
        return null;
    }

    private static void showDialog(Context context, AlertDialog dialog) {
        Activity activity = activity(context);
        if (activity != null) {
            java.util.List<AlertDialog> owned = dialogs.get(activity);
            if (owned == null) { owned = new java.util.ArrayList<>(); dialogs.put(activity, owned); }
            owned.add(dialog);
            dialog.setOnDismissListener(d -> {
                java.util.List<AlertDialog> active = dialogs.get(activity);
                if (active == null) return;
                active.remove(dialog);
                if (active.isEmpty()) dialogs.remove(activity);
            });
        }
        dialog.show();
    }

    static void dismiss(Activity activity) {
        java.util.List<AlertDialog> owned = dialogs.remove(activity);
        if (owned != null) for (AlertDialog dialog : owned) dialog.dismiss();
    }

    /** Keeps content clear of the status and navigation bars (edge-to-edge is enforced from Android 15). */
    public static void applyInsets(View root) {
        root.setOnApplyWindowInsetsListener((View v, WindowInsets in) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
                top = i.top; bottom = i.bottom; left = i.left; right = i.right;
            } else {
                top = in.getSystemWindowInsetTop(); bottom = in.getSystemWindowInsetBottom();
                left = in.getSystemWindowInsetLeft(); right = in.getSystemWindowInsetRight();
            }
            v.setPadding(left, top, right, bottom);
            return in;
        });
    }

    /** Marks a text view as a heading for screen readers (API 28+). */
    static void heading(TextView t) {
        if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
    }
}
