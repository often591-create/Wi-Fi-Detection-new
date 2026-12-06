package app.wifianalyzer.ui;

import android.graphics.Bitmap;
import app.wifianalyzer.core.Coverage;
import app.wifianalyzer.core.Idw;
import app.wifianalyzer.data.Store;
import java.util.ArrayList;
import java.util.List;

/** What the floor-plan screen and the reports both need from a survey: its points, coverage grid and weak zones. */
final class Surveys {
    private Surveys() { }

    /** At most this many weak zones are reported, largest first. */
    static final int MAX_ZONES = 3;
    /** A zone must cover at least this share of the measured area to be reported. */
    static final double MIN_ZONE = 0.03;

    /** Marked points placed on the plan, calibrated; names go into {@code names} when it is not null. */
    static List<Idw.Point> points(Store.Session s, List<Store.WifiRow> rows, List<String> names) {
        List<Idw.Point> pts = new ArrayList<>();
        for (Store.WifiRow r : rows) {
            if (r.mark == null || r.x < 0 || r.y < 0 || r.rssi <= -127) continue;
            pts.add(new Idw.Point(r.x, r.y, s.adjust(r.rssi)));
            if (names != null) names.add(r.mark);
        }
        return pts;
    }

    /** Marked points (placed or not) for pairing two surveys, calibrated. */
    static List<Coverage.Mark> marks(Store.Session s, List<Store.WifiRow> rows) {
        List<Coverage.Mark> out = new ArrayList<>();
        for (Store.WifiRow r : rows)
            if (r.mark != null && r.rssi > -127) out.add(new Coverage.Mark(r.mark, r.x, r.y, s.adjust(r.rssi)));
        return out;
    }

    static double aspect(Bitmap plan) {
        return plan == null ? 1.5 : plan.getWidth() / (double) Math.max(1, plan.getHeight());
    }

    /** The coverage grid, or null with fewer than three placed points. */
    static Coverage.Grid grid(List<Idw.Point> pts, Bitmap plan, double widthM) {
        return pts.size() < 3 ? null : Coverage.grid(pts, aspect(plan), widthM);
    }

    /** The largest weak zones, each with a suggested spot where one can be found. */
    static List<Coverage.Zone> zones(Coverage.Grid g) {
        List<Coverage.Zone> out = new ArrayList<>();
        if (g == null) return out;
        for (Coverage.Zone z : Coverage.weakZones(g, Coverage.TARGET, MIN_ZONE)) {
            if (out.size() >= MAX_ZONES) break;
            Coverage.suggest(g, z);
            out.add(z);
        }
        return out;
    }
}
