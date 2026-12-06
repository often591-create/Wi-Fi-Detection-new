package app.wifianalyzer.core;

import java.util.List;

/** Inverse distance weighting for the floor-plan heat map. No Android dependency. */
public final class Idw {
    private Idw() { }

    /** A measured point; x and y are fractions (0–1) of the plan's width and height. */
    public static final class Point {
        public final double x, y, value;

        public Point(double x, double y, double value) { this.x = x; this.y = y; this.value = value; }
    }

    /**
     * Value at (x, y): measured points weighted by 1/d^2, ignoring points beyond maxDistance.
     * Returns NaN where no point is near enough, so the map does not invent coverage far from any measurement.
     */
    public static double at(List<Point> points, double x, double y, double aspect, double maxDistance) {
        double num = 0, den = 0;
        for (Point p : points) {
            double dx = (p.x - x) * aspect, dy = p.y - y, d2 = dx * dx + dy * dy;
            if (d2 < 1e-9) return p.value;
            if (d2 > maxDistance * maxDistance) continue;
            double w = 1 / d2;
            num += w * p.value;
            den += w;
        }
        return den == 0 ? Double.NaN : num / den;
    }

    /** Grid of cols × rows values, row-major. */
    public static double[] grid(List<Point> points, int cols, int rows, double aspect, double maxDistance) {
        double[] out = new double[cols * rows];
        for (int r = 0; r < rows; r++)
            for (int c = 0; c < cols; c++)
                out[r * cols + c] = at(points, (c + 0.5) / cols, (r + 0.5) / rows, aspect, maxDistance);
        return out;
    }
}
