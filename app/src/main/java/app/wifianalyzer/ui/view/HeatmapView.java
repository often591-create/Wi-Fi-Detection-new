package app.wifianalyzer.ui.view;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Coverage;
import app.wifianalyzer.core.Idw;
import java.util.ArrayList;
import java.util.List;

/** Floor plan with measured points and an interpolated signal map; taps report plan coordinates (0–1). */
public class HeatmapView extends View {
    public interface Tap { void at(double x, double y); }

    private final RectF frame = new RectF();
    private final float d;
    private Bitmap plan, heat;
    private List<Idw.Point> points = new ArrayList<>();
    private List<String> labels = new ArrayList<>();
    private Tap tap;
    private boolean showHeat = true;
    /** Plan width in metres, 0 when unknown. */
    private double widthM;
    private List<Coverage.Zone> zones = new ArrayList<>();
    /** Two points picked while setting the scale. */
    private float[] ruler;

    public HeatmapView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
    }

    public void plan(Bitmap b) { plan = b; heat = null; requestLayout(); invalidate(); }

    public void points(List<Idw.Point> pts, List<String> names) {
        points = pts;
        labels = names;
        heat = null;
        // TalkBack cannot read a drawing; say what it holds.
        setContentDescription(getContext().getString(R.string.heat_desc, pts == null ? 0 : pts.size()));
        invalidate();
    }

    public void onTap(Tap t) { tap = t; }

    public void scale(double metres) { widthM = metres; heat = null; invalidate(); }

    /** Weak zones and suggested spots to draw over the map; an empty list hides them. */
    public void zones(List<Coverage.Zone> z) { zones = z; invalidate(); }

    /** Marks the scale's end points (plan fractions); null clears them. */
    public void ruler(float[] xy) { ruler = xy; invalidate(); }

    public void heat(boolean on) { showHeat = on; invalidate(); }

    /** Green at -50 dBm or better, yellow around -67, red at -80 or worse. */
    public static int color(double rssi, int alpha) {
        float t = (float) Math.max(0, Math.min(1, (-50 - rssi) / 30.0));
        float hue = 120 * (1 - t);
        return Color.HSVToColor(alpha, new float[]{hue, 0.85f, 0.9f});
    }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        int height = plan == null ? (int) (240 * d) : (int) (width * plan.getHeight() / (float) plan.getWidth());
        setMeasuredDimension(width, Math.min(height, (int) (560 * d)));
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        heat = null;
    }

    private void fit() {
        float w = getWidth(), h = getHeight();
        if (plan == null) { frame.set(0, 0, w, h); return; }
        float s = Math.min(w / plan.getWidth(), h / plan.getHeight());
        float pw = plan.getWidth() * s, ph = plan.getHeight() * s;
        frame.set((w - pw) / 2, (h - ph) / 2, (w + pw) / 2, (h + ph) / 2);
    }

    /** Heat layer at a coarse grid for a frame of the given size; null with fewer than two points. */
    static Bitmap heatLayer(List<Idw.Point> points, float width, float height, double widthM) {
        if (points.size() < 2) return null;
        int cols = 160, rows = Math.max(24, (int) (160 * height / Math.max(1, width)));
        double aspect = width / Math.max(1, height);
        double[] g = Idw.grid(points, cols, rows, aspect, Coverage.reach(aspect, widthM));
        Bitmap b = Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888);
        for (int r = 0; r < rows; r++)
            for (int c = 0; c < cols; c++) {
                double v = g[r * cols + c];
                b.setPixel(c, r, Double.isNaN(v) ? 0 : color(v, 110));
            }
        // Smooth it here: a PDF canvas embeds the bitmap as is and viewers scale it without filtering.
        Bitmap smooth = Bitmap.createScaledBitmap(b, cols * 4, rows * 4, true);
        if (smooth != b) b.recycle();
        return smooth;
    }

    /** Draws plan, heat layer and labelled points into frame. Needs no View, so reports can use it off the UI thread. */
    static void paint(Canvas c, RectF frame, Bitmap plan, Bitmap heat, List<Idw.Point> points, List<String> labels, float d,
                      double widthM, List<Coverage.Zone> zones, String weakLabel, String nodeLabel) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xffeeeeee);
        if (plan != null) c.drawBitmap(plan, null, frame, p); else c.drawRect(frame, p);
        if (heat != null) c.drawBitmap(heat, null, frame, new Paint(Paint.FILTER_BITMAP_FLAG));
        p.setTextSize(11 * d);
        // Fix the measured/node positions first. Text is placed only after all rings and tags are
        // known, so a later suggested node cannot paint over an earlier measurement's RSSI.
        List<RectF> occupied = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            Idw.Point pt = points.get(i);
            float x = frame.left + (float) pt.x * frame.width(), y = frame.top + (float) pt.y * frame.height();
            occupied.add(new RectF(x - 8 * d, y - 8 * d, x + 8 * d, y + 8 * d));
            p.setStyle(Paint.Style.FILL);
            p.setColor(color(pt.value, 255));
            c.drawCircle(x, y, 7 * d, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.5f * d);
            p.setColor(0xff000000);
            c.drawCircle(x, y, 7 * d, p);
        }
        if (zones != null) {
            for (Coverage.Zone z : zones) if (z.hasNode()) {
                float x = frame.left + (float) z.nodeX * frame.width(), y = frame.top + (float) z.nodeY * frame.height();
                occupied.add(new RectF(x - 10 * d, y - 10 * d, x + 10 * d, y + 10 * d));
                node(c, frame, z, d);
            }
        }
        // Keep annotations out of the existing scale legend too.
        if (widthM > 0) occupied.add(new RectF(frame.left + 6 * d, frame.bottom - 28 * d,
                frame.left + (float) (scaleLength(widthM) / widthM * frame.width()) + 14 * d, frame.bottom - 5 * d));
        if (zones != null) for (int i = 0; i < zones.size(); i++)
            zoneTags(c, frame, zones.get(i), (char) ('A' + i), d, weakLabel, nodeLabel, occupied);
        p.setStyle(Paint.Style.FILL);
        Paint.FontMetrics metrics = p.getFontMetrics();
        float height = metrics.descent - metrics.ascent + 4 * d;
        for (int i = 0; i < points.size(); i++) {
            Idw.Point pt = points.get(i);
            float x = frame.left + (float) pt.x * frame.width(), y = frame.top + (float) pt.y * frame.height();
            String name = i < labels.size() && labels.get(i) != null ? labels.get(i).replace('\n', ' ').replace('\r', ' ').trim() : "";
            String value = (name.isEmpty() ? "" : " ") + Math.round(pt.value);
            String label = fitLabel(p, name, value, Math.min(120 * d, frame.width() - 8 * d));
            float width = p.measureText(label) + 4 * d;
            RectF box = placeLabel(frame, new RectF(x + 10 * d, y - height / 2, x + 10 * d + width, y + height / 2),
                    x, y, 10 * d, occupied, d);
            occupied.add(box);
            p.setColor(0xccffffff);
            c.drawRect(box, p);
            p.setColor(0xff000000);
            c.drawText(label, box.left + 2 * d, box.top + 2 * d - metrics.ascent, p);
        }
        if (widthM > 0) scaleBar(c, frame, widthM, d);
    }

    private static void tag(Canvas c, Paint p, String s, RectF box, int fg, int bg, float d) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(bg);
        c.drawRoundRect(box, 3 * d, 3 * d, p);
        p.setColor(fg);
        c.drawText(s, box.left + 4 * d, box.top + 2 * d - p.getFontMetrics().ascent, p);
    }

    /** Suggested coordinates and the arrow are geometry, independent of annotation placement. */
    private static void node(Canvas c, RectF f, Coverage.Zone z, float d) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float nx = f.left + (float) z.nodeX * f.width(), ny = f.top + (float) z.nodeY * f.height();
        if (!Double.isNaN(z.fromX)) {
            float fx = f.left + (float) z.fromX * f.width(), fy = f.top + (float) z.fromY * f.height();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.5f * d);
            p.setColor(0xcc0b72b9);
            p.setPathEffect(new android.graphics.DashPathEffect(new float[]{5 * d, 4 * d}, 0));
            c.drawLine(fx, fy, nx, ny, p);
            p.setPathEffect(null);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xff0b72b9);
        c.drawCircle(nx, ny, 9 * d, p);
        p.setColor(0xffffffff);
        c.drawCircle(nx, ny, 4 * d, p);
    }

    private static void zoneTags(Canvas c, RectF f, Coverage.Zone z, char letter, float d, String weakLabel, String nodeLabel,
                                 List<RectF> occupied) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(11 * d);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        float height = p.getFontMetrics().descent - p.getFontMetrics().ascent + 4 * d;
        String weak = fitLabel(p, weakLabel == null ? "" : weakLabel, String.valueOf(letter), f.width() - 12 * d);
        float width = p.measureText(weak) + 8 * d;
        float x = f.left + (float) z.x * f.width(), y = f.top + (float) z.y * f.height();
        RectF box = placeLabel(f, new RectF(x - width / 2, y - height / 2, x + width / 2, y + height / 2),
                x, y, 3 * d, occupied, d);
        tag(c, p, weak, box, 0xffffffff, 0xddc53030, d);
        occupied.add(box);
        if (!z.hasNode()) return;
        String node = fitLabel(p, nodeLabel == null ? "" : nodeLabel, String.valueOf(letter), f.width() - 12 * d);
        width = p.measureText(node) + 8 * d;
        x = f.left + (float) z.nodeX * f.width(); y = f.top + (float) z.nodeY * f.height();
        box = placeLabel(f, new RectF(x - width / 2, y - 13 * d - height, x + width / 2, y - 13 * d),
                x, y, 13 * d, occupied, d);
        tag(c, p, node, box, 0xffffffff, 0xdd0b72b9, d);
        occupied.add(box);
    }

    /** Truncate only the name/prefix; the RSSI or zone letter remains visible. */
    private static String fitLabel(Paint p, String prefix, String suffix, float width) {
        if (p.measureText(prefix + suffix) <= width) return prefix + suffix;
        String tail = "…" + suffix;
        if (p.measureText(tail) > width) return suffix.trim();
        int length = p.breakText(prefix, true, Math.max(0, width - p.measureText(tail)), null);
        if (length > 0 && Character.isHighSurrogate(prefix.charAt(length - 1))) length--;
        return prefix.substring(0, length) + tail;
    }

    /** Try nearby sides/corners, clamped inside the plan; use the least overlap on a crowded map. */
    private static RectF placeLabel(RectF f, RectF preferred, float x, float y, float gap, List<RectF> occupied, float d) {
        float w = preferred.width(), h = preferred.height();
        float[][] positions = {{preferred.left, preferred.top}, {x + gap, y - h / 2}, {x - gap - w, y - h / 2},
                {x - w / 2, y - gap - h}, {x - w / 2, y + gap},
                {x + gap, y - gap - h}, {x - gap - w, y - gap - h}, {x + gap, y + gap}, {x - gap - w, y + gap}};
        RectF best = null;
        float least = Float.MAX_VALUE;
        for (float[] position : positions) {
            float left = Math.max(f.left + 2 * d, Math.min(position[0], f.right - 2 * d - w));
            float top = Math.max(f.top + 2 * d, Math.min(position[1], f.bottom - 2 * d - h));
            RectF candidate = new RectF(left, top, left + w, top + h);
            float overlap = 0;
            for (RectF used : occupied) {
                float dx = Math.min(candidate.right, used.right + d) - Math.max(candidate.left, used.left - d);
                float dy = Math.min(candidate.bottom, used.bottom + d) - Math.max(candidate.top, used.top - d);
                if (dx > 0 && dy > 0) overlap += dx * dy;
            }
            if (overlap < least) { best = candidate; least = overlap; }
            if (overlap == 0) break;
        }
        return best;
    }

    private static double scaleLength(double widthM) {
        double target = widthM / 5, len = 1;
        for (double step : new double[]{0.5, 1, 2, 5, 10, 20, 50, 100}) if (step <= target) len = step;
        return len;
    }

    /** A 1-2-5 length of about a fifth of the plan, bottom left. */
    private static void scaleBar(Canvas c, RectF f, double widthM, float d) {
        double len = scaleLength(widthM);
        float px = (float) (len / widthM * f.width()), x = f.left + 10 * d, y = f.bottom - 10 * d;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xccffffff);
        c.drawRect(x - 4 * d, y - 18 * d, x + px + 4 * d, y + 5 * d, p);
        p.setColor(0xff1b2128);
        p.setStrokeWidth(2 * d);
        c.drawLine(x, y, x + px, y, p);
        c.drawLine(x, y - 4 * d, x, y + 3 * d, p);
        c.drawLine(x + px, y - 4 * d, x + px, y + 3 * d, p);
        p.setTextSize(10 * d);
        String s = (len < 1 ? "0.5" : String.valueOf((int) len)) + " m";
        c.drawText(s, x + px / 2 - p.measureText(s) / 2, y - 6 * d, p);
    }

    @Override protected void onDraw(Canvas c) {
        fit();
        if (showHeat && heat == null) heat = heatLayer(points, frame.width(), frame.height(), widthM);
        paint(c, frame, plan, showHeat ? heat : null, points, labels, d, widthM, zones,
                getContext().getString(app.wifianalyzer.R.string.zone_weak_short), getContext().getString(app.wifianalyzer.R.string.zone_node_short));
        if (ruler != null) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0xffd9480f);
            p.setStrokeWidth(2.5f * d);
            float x1 = frame.left + ruler[0] * frame.width(), y1 = frame.top + ruler[1] * frame.height();
            c.drawCircle(x1, y1, 5 * d, p);
            if (ruler.length >= 4) {
                float x2 = frame.left + ruler[2] * frame.width(), y2 = frame.top + ruler[3] * frame.height();
                c.drawLine(x1, y1, x2, y2, p);
                c.drawCircle(x2, y2, 5 * d, p);
            }
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (tap == null) return false;
        if (e.getAction() == MotionEvent.ACTION_UP && frame.contains(e.getX(), e.getY())) {
            performClick();
            tap.at((e.getX() - frame.left) / frame.width(), (e.getY() - frame.top) / frame.height());
        }
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }

    /** Draws the plan with the heat layer, points, zones and scale into a bitmap of the given width (for the PDF report). */
    public static Bitmap render(Bitmap plan, List<Idw.Point> pts, List<String> names, int width, double widthM,
                                List<Coverage.Zone> zones, String weakLabel, String nodeLabel) {
        int height = plan == null ? width * 2 / 3 : width * plan.getHeight() / plan.getWidth();
        Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        RectF frame = new RectF(0, 0, width, height);
        paint(new Canvas(out), frame, plan, heatLayer(pts, width, height, widthM), pts, names, width / 360f, widthM, zones,
                weakLabel, nodeLabel);
        return out;
    }
}
