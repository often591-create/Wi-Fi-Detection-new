package app.wifianalyzer.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import app.wifianalyzer.R;
import app.wifianalyzer.core.WifiMath;
import java.util.ArrayList;
import java.util.List;

/** Networks of one band drawn as trapezoids over their real spectrum (centre and width). */
public class ChannelGraph extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final List<Object[]> labels = new ArrayList<>();
    private final List<float[]> used = new ArrayList<>();
    private final float d;
    private List<WifiMath.Net> nets = new ArrayList<>();
    private int band;
    private String mine;
    private static final int[] TICKS_24 = {1, 3, 6, 9, 11, 13}, TICKS_5 = {36, 52, 100, 124, 149, 165}, TICKS_6 = {1, 21, 41, 61, 81, 93};
    private static final int[] COLORS = {0xff4fc3f7, 0xffffb74d, 0xffba68c8, 0xffe57373, 0xffd4c64a, 0xff7986cb, 0xfff06292, 0xffa1887f};

    public ChannelGraph(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
    }

    public void set(List<WifiMath.Net> n, int b, String mineBssid) {
        nets = n;
        band = b;
        mine = mineBssid;
        int count = 0;
        for (WifiMath.Net x : n) if (WifiMath.band(x.freq) == b) count++;
        setContentDescription(String.valueOf(count));
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        Context x = getContext();
        float lo = band == 0 ? 2400 : band == 1 ? 5150 : 5925;
        float hi = band == 0 ? 2495 : band == 1 ? 5850 : 6425;
        float left = 34 * d, right = getWidth() - 6 * d, top = 14 * d, base = getHeight() - 22 * d;
        float sx = (right - left) / (hi - lo);
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(10 * d);
        p.setStrokeWidth(d);
        for (int r = -90; r <= -30; r += 20) {
            float y = base - (r + 100) / 80f * (base - top);
            p.setColor(x.getColor(R.color.grid));
            c.drawLine(left, y, right, y, p);
            p.setColor(x.getColor(R.color.text2));
            c.drawText(String.valueOf(r), 2 * d, y + 3 * d, p);
        }
        int[] ticks = band == 0 ? TICKS_24 : band == 1 ? TICKS_5 : TICKS_6;
        p.setColor(x.getColor(R.color.text2));
        for (int ch : ticks) {
            float px = left + (WifiMath.frequency(band, ch) - lo) * sx;
            c.drawText(String.valueOf(ch), px - 5 * d, base + 14 * d, p);
        }
        if (band == 1) {
            // DFS range 52–144 shaded, so radar channels are easy to tell apart.
            float a = left + (WifiMath.frequency(1, 52) - 10 - lo) * sx, b = left + (WifiMath.frequency(1, 144) + 10 - lo) * sx;
            p.setColor(0x12808080);
            c.drawRect(a, top, b, base, p);
            p.setColor(x.getColor(R.color.text2));
            c.drawText("DFS", (a + b) / 2 - 8 * d, top + 10 * d, p);
        }
        int i = 0;
        labels.clear();
        used.clear();
        for (WifiMath.Net n : nets) {
            if (WifiMath.band(n.freq) != band) continue;
            boolean own = mine != null && mine.equalsIgnoreCase(n.bssid);
            int color = own ? x.getColor(R.color.own) : COLORS[i++ % COLORS.length];
            float x0 = left + (float) (n.low() - lo) * sx, x1 = left + (float) (n.high() - lo) * sx;
            float y = base - Math.max(0, Math.min(80, n.rssi + 100)) / 80f * (base - top);
            // A true 80+80 channel occupies two separate blocks: draw both.
            for (int seg = 0; seg < (n.center2 > 0 ? 2 : 1); seg++) {
                float s0 = seg == 0 ? x0 : left + (float) (n.low2() - lo) * sx, s1 = seg == 0 ? x1 : left + (float) (n.high2() - lo) * sx;
                float edge = Math.min((s1 - s0) * 0.18f, 10 * d);
                path.reset();
                path.moveTo(s0, base);
                path.lineTo(s0 + edge, y);
                path.lineTo(s1 - edge, y);
                path.lineTo(s1, base);
                p.setStyle(Paint.Style.FILL);
                p.setColor((color & 0x00ffffff) | 0x30000000);
                c.drawPath(path, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(own ? 3 * d : d);
                p.setColor(color);
                c.drawPath(path, p);
            }
            p.setStyle(Paint.Style.FILL);
            String name = n.hidden ? "?" : n.ssid.length() > 12 ? n.ssid.substring(0, 12) + "…" : n.ssid;
            // Strongest networks come first; skip a label that would cover an earlier one.
            float w = p.measureText(name), tx = (x0 + x1) / 2 - w / 2, ty = y - 3 * d;
            boolean clash = false;
            for (float[] u : used) if (tx < u[0] + u[2] && u[0] < tx + w && Math.abs(ty - u[1]) < 11 * d) clash = true;
            if (!clash || own) {
                used.add(new float[]{tx, ty, w});   // a few small arrays per frame, only for drawn labels
                labels.add(new Object[]{name, tx, ty, color});
            }
        }
        p.setStyle(Paint.Style.FILL);
        for (Object[] l : labels) {
            p.setColor((Integer) l[3]);
            c.drawText((String) l[0], (Float) l[1], (Float) l[2], p);
        }
    }
}
