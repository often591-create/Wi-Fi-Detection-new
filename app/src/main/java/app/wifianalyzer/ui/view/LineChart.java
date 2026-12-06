package app.wifianalyzer.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import app.wifianalyzer.R;

/** A single series over time with a labelled scale. NaN values leave a gap; flagged points are marked red. */
public class LineChart extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private float[] values = new float[0];
    private boolean[] flags;
    private float low, high, step;
    private int window;
    private String empty = "";

    public LineChart(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        scale(-100, -20, 20);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    /** Vertical range and grid spacing. */
    public LineChart scale(float low, float high, float step) {
        this.low = low; this.high = high; this.step = step;
        invalidate();
        return this;
    }

    /** Show only the last n points stretched to the full width (0 = all points). */
    public LineChart window(int n) { window = n; invalidate(); return this; }

    public LineChart emptyText(String s) { empty = s; return this; }

    public void set(float[] v, boolean[] flagged) {
        values = v == null ? new float[0] : v;
        flags = flagged;
        invalidate();
    }

    public void set(java.util.List<? extends Number> v, float gap) {
        float[] f = new float[v.size()];
        for (int i = 0; i < f.length; i++) {
            float x = v.get(i).floatValue();
            f[i] = x <= gap ? Float.NaN : x;
        }
        set(f, null);
    }

    @Override protected void onDraw(Canvas c) {
        Context x = getContext();
        float left = 34 * d, right = getWidth() - 6 * d, top = 8 * d, base = getHeight() - 10 * d;
        p.setTextSize(10 * d);
        p.setStrokeWidth(d);
        for (float r = low; r <= high + 0.01f; r += step) {
            float y = base - (r - low) / (high - low) * (base - top);
            p.setColor(x.getColor(R.color.grid));
            c.drawLine(left, y, right, y, p);
            p.setColor(x.getColor(R.color.text2));
            c.drawText(String.valueOf(Math.round(r)), 2 * d, y + 3.5f * d, p);
        }
        int count = window > 0 ? Math.min(window, values.length) : values.length;
        int start = values.length - count;
        if (count == 0) {
            p.setColor(x.getColor(R.color.text2));
            p.setTextSize(13 * d);
            c.drawText(empty, left + 8 * d, (top + base) / 2, p);
            return;
        }
        float stepX = (right - left) / Math.max(1, (window > 0 ? window : count) - 1);
        p.setStrokeWidth(2 * d);
        float px = 0, py = 0;
        boolean has = false;
        for (int i = 0; i < count; i++) {
            float v = values[start + i];
            if (Float.isNaN(v)) { has = false; continue; }
            float xx = left + i * stepX;
            float y = base - Math.max(0, Math.min(high - low, v - low)) / (high - low) * (base - top);
            p.setColor(x.getColor(R.color.accent));
            if (has) c.drawLine(px, py, xx, y, p); else c.drawCircle(xx, y, 1.5f * d, p);
            if (flags != null && start + i < flags.length && flags[start + i]) {
                p.setColor(x.getColor(R.color.bad));
                c.drawCircle(xx, y, 3 * d, p);
            }
            px = xx; py = y; has = true;
        }
        float last = values[values.length - 1];
        setContentDescription(Float.isNaN(last) ? empty : String.valueOf(Math.round(last)));
    }
}
