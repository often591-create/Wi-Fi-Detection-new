package app.wifianalyzer.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Coverage on a floor plan, from the measured points: how much of the measured area reaches the
 * target, where the weak zones are, where an extra access point or mesh node would help, and how
 * two surveys of the same plan compare. No Android dependency.
 *
 * Plan coordinates are fractions (0–1) of the plan's width and height; {@code aspect} is width / height.
 * Distances inside {@link Idw} are in plan heights, so a scale (plan width in metres) converts them.
 */
public final class Coverage {
    private Coverage() { }

    /** Signal coverage planning target; not a guarantee of application performance. */
    public static final int TARGET = -67;
    /** A cell counts as "near a strong signal" at or above this. */
    public static final int STRONG = -55;
    /** A mesh node needs at least this from the main access point to pass traffic on well. */
    public static final int BACKHAUL = -62;
    /** Interpolate no farther than this from a measured point (metres when the scale is known). */
    public static final double REACH_M = 7;
    /** Without a scale: this many plan heights. */
    public static final double REACH_PLAN = 0.35;
    public static final int COLS = 120;

    public static final class Grid {
        public final int cols, rows;
        public final double aspect, widthM;
        public final double[] v;

        Grid(int cols, int rows, double aspect, double widthM, double[] v) {
            this.cols = cols;
            this.rows = rows;
            this.aspect = aspect;
            this.widthM = widthM;
            this.v = v;
        }

        public double at(int c, int r) { return v[r * cols + c]; }

        /** Area of one cell in square metres, 0 without a scale. */
        public double cellM2() {
            if (widthM <= 0) return 0;
            double heightM = widthM / aspect;
            return widthM / cols * heightM / rows;
        }

        /** Value at plan fractions (x, y), NaN outside the measured area. */
        public double sample(double x, double y) {
            int c = (int) Math.floor(x * cols), r = (int) Math.floor(y * rows);
            if (c < 0 || r < 0 || c >= cols || r >= rows) return Double.NaN;
            return at(c, r);
        }
    }

    /** Interpolation reach in plan heights. */
    public static double reach(double aspect, double widthM) {
        if (widthM <= 0) return REACH_PLAN;
        double heightM = widthM / aspect;
        return Math.min(1.5, REACH_M / heightM);
    }

    public static Grid grid(List<Idw.Point> points, double aspect, double widthM) {
        int cols = COLS, rows = Math.max(8, (int) Math.round(COLS / Math.max(0.1, aspect)));
        return new Grid(cols, rows, aspect, widthM, Idw.grid(points, cols, rows, aspect, reach(aspect, widthM)));
    }

    public static final class Stats {
        /** Cells with a value, and those at or above the target. */
        public int cells, pass;
        public double mean = Double.NaN, worst = Double.NaN;

        /** Share of the measured area at or above the target, 0–1; -1 with nothing measured. */
        public double fraction() { return cells == 0 ? -1 : pass / (double) cells; }
    }

    /** Statistics over the cells with a value, or only where {@code mask} also has one. */
    public static Stats stats(Grid g, Grid mask, double target) {
        Stats s = new Stats();
        double sum = 0;
        for (int i = 0; i < g.v.length; i++) {
            double x = g.v[i];
            if (Double.isNaN(x) || mask != null && (i >= mask.v.length || Double.isNaN(mask.v[i]))) continue;
            s.cells++;
            if (x >= target) s.pass++;
            sum += x;
            s.worst = Double.isNaN(s.worst) ? x : Math.min(s.worst, x);
        }
        if (s.cells > 0) s.mean = sum / s.cells;
        return s;
    }

    /** A connected area below the target. */
    public static final class Zone {
        public int cells;
        /** Centre (plan fractions) and the weakest value inside. */
        public double x, y, worst;
        /** Where an extra node or the access point would help, or NaN when no point could be suggested. */
        public double nodeX = Double.NaN, nodeY = Double.NaN, nodeValue = Double.NaN;
        /** The nearest strong spot the suggestion leans on. */
        public double fromX = Double.NaN, fromY = Double.NaN;

        public boolean hasNode() { return !Double.isNaN(nodeX); }
    }

    /**
     * Weak zones, largest first. Zones smaller than {@code minShare} of the measured area are left out,
     * so one weak corner of a large floor does not turn into a recommendation.
     */
    public static List<Zone> weakZones(Grid g, double target, double minShare) {
        int n = g.v.length, measured = 0;
        for (double x : g.v) if (!Double.isNaN(x)) measured++;
        List<Zone> out = new ArrayList<>();
        if (measured == 0) return out;
        boolean[] seen = new boolean[n];
        int[] stack = new int[n];
        for (int start = 0; start < n; start++) {
            if (seen[start] || Double.isNaN(g.v[start]) || g.v[start] >= target) continue;
            Zone z = new Zone();
            z.worst = g.v[start];
            double sx = 0, sy = 0;
            int top = 0;
            stack[top++] = start;
            seen[start] = true;
            while (top > 0) {
                int i = stack[--top], c = i % g.cols, r = i / g.cols;
                z.cells++;
                sx += c + 0.5;
                sy += r + 0.5;
                z.worst = Math.min(z.worst, g.v[i]);
                int[][] next = {{c - 1, r}, {c + 1, r}, {c, r - 1}, {c, r + 1}};
                for (int[] p : next) {
                    if (p[0] < 0 || p[1] < 0 || p[0] >= g.cols || p[1] >= g.rows) continue;
                    int j = p[1] * g.cols + p[0];
                    if (!seen[j] && !Double.isNaN(g.v[j]) && g.v[j] < target) { seen[j] = true; stack[top++] = j; }
                }
            }
            if (z.cells < minShare * measured) continue;
            z.x = sx / z.cells / g.cols;
            z.y = sy / z.cells / g.rows;
            out.add(z);
        }
        java.util.Collections.sort(out, (a, b) -> Integer.compare(b.cells, a.cells));
        return out;
    }

    /**
     * Suggests a spot for an extra node: on the way from the nearest strong spot towards the weak zone,
     * as far as the signal still reaches {@link #BACKHAUL}, so the node itself is connected well.
     * Walls are unknown, so this is a starting point to measure again, not a final position.
     */
    public static void suggest(Grid g, Zone z) {
        int best = -1;
        double bestD = Double.MAX_VALUE, threshold = STRONG;
        // No strong spot at all: lean on the strongest one there is.
        double max = Double.NEGATIVE_INFINITY;
        for (double x : g.v) if (!Double.isNaN(x)) max = Math.max(max, x);
        if (max < threshold) threshold = max;
        for (int i = 0; i < g.v.length; i++) {
            if (Double.isNaN(g.v[i]) || g.v[i] < threshold) continue;
            double x = (i % g.cols + 0.5) / g.cols, y = (i / g.cols + 0.5) / g.rows;
            double d = dist(g, x, y, z.x, z.y);
            if (d < bestD) { bestD = d; best = i; }
        }
        if (best < 0) return;
        double fx = (best % g.cols + 0.5) / g.cols, fy = (best / g.cols + 0.5) / g.rows;
        z.fromX = fx;
        z.fromY = fy;
        double nx = fx, ny = fy, nv = g.v[best];
        int steps = 60;
        for (int k = 1; k <= steps; k++) {
            double t = k / (double) steps, x = fx + (z.x - fx) * t, y = fy + (z.y - fy) * t;
            double v = g.sample(x, y);
            if (Double.isNaN(v) || v < BACKHAUL) break;
            nx = x;
            ny = y;
            nv = v;
        }
        // Right next to the strong spot means the signal falls off fast (a wall): move a third of the way,
        // but only if the node would still be connected there.
        if (dist(g, nx, ny, fx, fy) < 0.25 * dist(g, fx, fy, z.x, z.y)) {
            double tx = fx + (z.x - fx) / 3, ty = fy + (z.y - fy) / 3, tv = g.sample(tx, ty);
            if (!Double.isNaN(tv) && tv >= BACKHAUL) {
                nx = tx;
                ny = ty;
                nv = tv;
            }
        }
        // Not a single step away from the strong spot keeps the backhaul: no honest suggestion to make.
        if (nx == fx && ny == fy) return;
        z.nodeX = nx;
        z.nodeY = ny;
        z.nodeValue = nv;
    }

    /** Distance between plan fractions, in metres when the scale is known, otherwise in plan heights. */
    public static double dist(Grid g, double x1, double y1, double x2, double y2) {
        double dx = (x1 - x2) * g.aspect, dy = y1 - y2, d = Math.sqrt(dx * dx + dy * dy);
        return g.widthM > 0 ? d * g.widthM / g.aspect : d;
    }

    /** Plan width in metres from two points (plan fractions) a known distance apart. */
    public static double widthFromTwoPoints(double x1, double y1, double x2, double y2, double aspect, double metres) {
        double dx = (x1 - x2) * aspect, dy = y1 - y2, d = Math.sqrt(dx * dx + dy * dy);
        if (d < 1e-6 || metres <= 0) return 0;
        return metres / d * aspect;
    }

    /** A named point measured in both surveys. */
    public static final class Pair {
        public final String name;
        public final double before, after;

        Pair(String name, double before, double after) {
            this.name = name;
            this.before = before;
            this.after = after;
        }
    }

    /** A measured point for matching: a name and a plan position (-1 when not placed). */
    public static final class Mark {
        public final String name;
        public final double x, y, value;

        public Mark(String name, double x, double y, double value) {
            this.name = name;
            this.x = x;
            this.y = y;
            this.value = value;
        }
    }

    /**
     * Reserves every reliable same-name pair before considering positions. Remaining marks must be
     * each other's unique nearest neighbour within {@code near} (plan heights); equidistant choices
     * are left unmatched. Pair selection is independent of list order; output follows the after list.
     */
    public static List<Pair> pairs(List<Mark> before, List<Mark> after, double aspect, double near) {
        List<Pair> out = new ArrayList<>();
        boolean[] used = new boolean[before.size()];
        int[] matches = new int[after.size()];
        java.util.Arrays.fill(matches, -1);
        boolean geometry = Double.isFinite(aspect) && aspect > 0 && Double.isFinite(near) && near >= 0;
        for (int aIndex = 0; aIndex < after.size(); aIndex++) {
            Mark a = after.get(aIndex);
            if (!usable(a)) continue;
            // Reused/default labels are not a location identity. When both positions exist,
            // even an identical name must agree with the measured location.
            if (uniqueName(before, a.name) && uniqueName(after, a.name))
                for (int i = 0; i < before.size(); i++) {
                    Mark b = before.get(i);
                    if (usable(b) && !used[i] && a.name.trim().equals(b.name.trim())
                            && (!placed(a) || !placed(b) || geometry && distance(a, b, aspect) <= near)) {
                        matches[aIndex] = i;
                        used[i] = true;
                        break;
                    }
                }
        }
        // Determine a whole round before consuming any candidate. Otherwise earlier rows can
        // steal a closer match and change the conclusion merely because the survey was walked backwards.
        if (geometry) {
            boolean changed;
            do {
                boolean[] matched = new boolean[after.size()];
                for (int i = 0; i < matched.length; i++) matched[i] = matches[i] >= 0;
                int[] nearestBefore = nearest(after, before, matched, used, aspect, near);
                int[] nearestAfter = nearest(before, after, used, matched, aspect, near);
                changed = false;
                for (int aIndex = 0; aIndex < after.size(); aIndex++) {
                    int bIndex = nearestBefore[aIndex];
                    if (bIndex >= 0 && nearestAfter[bIndex] == aIndex) {
                        matches[aIndex] = bIndex;
                        used[bIndex] = true;
                        changed = true;
                    }
                }
            } while (changed);
        }
        for (int i = 0; i < after.size(); i++) {
            if (matches[i] < 0) continue;
            Mark a = after.get(i);
            out.add(new Pair(a.name, before.get(matches[i]).value, a.value));
        }
        return out;
    }

    private static int[] nearest(List<Mark> from, List<Mark> to, boolean[] fromUsed, boolean[] toUsed,
                                 double aspect, double near) {
        int[] result = new int[from.size()];
        java.util.Arrays.fill(result, -1);
        for (int i = 0; i < from.size(); i++) {
            Mark a = from.get(i);
            if (fromUsed[i] || !usable(a) || !placed(a)) continue;
            double best = Double.POSITIVE_INFINITY, second = Double.POSITIVE_INFINITY;
            for (int j = 0; j < to.size(); j++) {
                Mark b = to.get(j);
                if (toUsed[j] || !usable(b) || !placed(b)) continue;
                double d = distance(a, b, aspect);
                if (d > near) continue;
                if (d < best) { second = best; best = d; result[i] = j; }
                else second = Math.min(second, d);
            }
            if (second - best <= 1e-9) result[i] = -1;
        }
        return result;
    }

    private static boolean placed(Mark m) {
        return Double.isFinite(m.x) && Double.isFinite(m.y) && m.x >= 0 && m.x <= 1 && m.y >= 0 && m.y <= 1;
    }
    private static boolean usable(Mark m) {
        return Double.isFinite(m.value) && (placed(m)
                || Double.isFinite(m.x) && Double.isFinite(m.y) && m.x < 0 && m.y < 0);
    }
    private static double distance(Mark a, Mark b, double aspect) {
        return Math.hypot((a.x - b.x) * aspect, a.y - b.y);
    }
    private static boolean uniqueName(List<Mark> marks, String name) {
        if (name == null || name.trim().isEmpty()) return false;
        int count = 0;
        for (Mark m : marks) if (m.name != null && name.trim().equals(m.name.trim())) count++;
        return count == 1;
    }

    /** An improvement claim must use a common area or the same matched points. */
    public static final class Comparison {
        public enum Basis { NONE, AREA, PAIRS }
        public final Basis basis;
        public final double before, after;
        public final int count;

        private Comparison(Basis basis, double before, double after, int count) {
            this.basis = basis; this.before = before; this.after = after; this.count = count;
        }
    }

    public static Comparison compare(Grid before, Grid after, List<Pair> pairs, double target) {
        if (before != null && after != null && before.cols == after.cols && before.rows == after.rows
                && Math.abs(before.aspect - after.aspect) < 1e-9
                && Math.abs(before.widthM - after.widthM) < 1e-9) {
            Stats b = stats(before, after, target), a = stats(after, before, target);
            if (b.cells > 0 && a.cells == b.cells)
                return new Comparison(Comparison.Basis.AREA, b.fraction(), a.fraction(), b.cells);
        }
        int count = 0, goodBefore = 0, goodAfter = 0;
        for (Pair p : pairs) {
            if (!Double.isFinite(p.before) || !Double.isFinite(p.after)) continue;
            count++;
            if (p.before >= target) goodBefore++;
            if (p.after >= target) goodAfter++;
        }
        if (count > 0) return new Comparison(Comparison.Basis.PAIRS,
                goodBefore / (double) count, goodAfter / (double) count, count);
        return new Comparison(Comparison.Basis.NONE, -1, -1, 0);
    }
}
