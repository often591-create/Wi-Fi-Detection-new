package app.wifianalyzer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class CoverageTest {
    /** A 20 m × 10 m floor: strong on the left, weak on the right. */
    private static List<Idw.Point> leftStrong() {
        return Arrays.asList(new Idw.Point(0.1, 0.5, -42), new Idw.Point(0.3, 0.3, -52), new Idw.Point(0.3, 0.7, -55),
                new Idw.Point(0.5, 0.5, -63), new Idw.Point(0.7, 0.3, -72), new Idw.Point(0.9, 0.5, -82),
                new Idw.Point(0.7, 0.7, -74));
    }

    @Test public void scaleFromTwoPoints() {
        // Plan 2:1; two points half the width apart are 10 m apart → the plan is 20 m wide.
        assertEquals(20, Coverage.widthFromTwoPoints(0.25, 0.5, 0.75, 0.5, 2, 10), 1e-9);
        // Vertical: half the height (= a quarter of the width at 2:1) is 5 m → 20 m wide.
        assertEquals(20, Coverage.widthFromTwoPoints(0.5, 0.25, 0.5, 0.75, 2, 5), 1e-9);
        assertEquals(0, Coverage.widthFromTwoPoints(0.5, 0.5, 0.5, 0.5, 2, 5), 0);
    }

    @Test public void gridAndStats() {
        Coverage.Grid g = Coverage.grid(leftStrong(), 2, 20);
        assertEquals(Coverage.COLS, g.cols);
        assertEquals(60, g.rows);
        assertEquals(20.0 / 120 * 10.0 / 60, g.cellM2(), 1e-9);
        Coverage.Stats s = Coverage.stats(g, null, Coverage.TARGET);
        assertTrue(s.cells > 0);
        double f = s.fraction();
        assertTrue("about half passes: " + f, f > 0.3 && f < 0.8);
        assertTrue(s.worst <= -80);
        // Without a scale the reach falls back to plan heights.
        assertEquals(Coverage.REACH_PLAN, Coverage.reach(2, 0), 0);
        assertEquals(0.7, Coverage.reach(2, 20), 1e-9);
    }

    @Test public void weakZoneAndSuggestion() {
        Coverage.Grid g = Coverage.grid(leftStrong(), 2, 20);
        List<Coverage.Zone> zones = Coverage.weakZones(g, Coverage.TARGET, 0.02);
        assertEquals(1, zones.size());
        Coverage.Zone z = zones.get(0);
        assertTrue("zone on the right: " + z.x, z.x > 0.6);
        Coverage.suggest(g, z);
        assertTrue(z.hasNode());
        // The node sits between the strong side and the zone, where the signal still carries.
        assertTrue("node between: " + z.nodeX, z.nodeX > z.fromX && z.nodeX < z.x);
        assertTrue("node connected: " + z.nodeValue, z.nodeValue >= Coverage.BACKHAUL - 6);
    }

    @Test public void suggestionNeverLeavesTheNodeWithoutBackhaul() {
        // The signal collapses right next to the strong spot (a wall): a node a third of the way would be unreachable.
        List<Idw.Point> p = Arrays.asList(new Idw.Point(0.1, 0.5, -42), new Idw.Point(0.2, 0.5, -80),
                new Idw.Point(0.9, 0.5, -85), new Idw.Point(0.9, 0.2, -85), new Idw.Point(0.9, 0.8, -85));
        Coverage.Grid g = Coverage.grid(p, 2, 20);
        List<Coverage.Zone> zones = Coverage.weakZones(g, Coverage.TARGET, 0.02);
        assertFalse(zones.isEmpty());
        for (Coverage.Zone z : zones) {
            Coverage.suggest(g, z);
            if (z.hasNode()) assertTrue("node value " + z.nodeValue, z.nodeValue >= Coverage.BACKHAUL);
        }
    }

    @Test public void allGoodHasNoZones() {
        List<Idw.Point> p = Arrays.asList(new Idw.Point(0.2, 0.2, -45), new Idw.Point(0.8, 0.8, -50), new Idw.Point(0.5, 0.5, -48));
        Coverage.Grid g = Coverage.grid(p, 1, 0);
        assertTrue(Coverage.weakZones(g, Coverage.TARGET, 0.02).isEmpty());
        assertEquals(1.0, Coverage.stats(g, null, Coverage.TARGET).fraction(), 0);
    }

    @Test public void tinyZoneIgnored() {
        List<Idw.Point> p = new ArrayList<>();
        for (int i = 0; i < 10; i++) p.add(new Idw.Point(0.05 + i * 0.1, 0.5, -48));
        p.add(new Idw.Point(0.97, 0.97, -85));
        Coverage.Grid g = Coverage.grid(p, 1, 0);
        assertTrue(Coverage.weakZones(g, Coverage.TARGET, 0.2).isEmpty());
    }

    @Test public void beforeAfter() {
        Coverage.Grid before = Coverage.grid(leftStrong(), 2, 20);
        List<Idw.Point> fixed = new ArrayList<>();
        for (Idw.Point p : leftStrong()) fixed.add(new Idw.Point(p.x, p.y, Math.max(p.value, -60)));
        Coverage.Grid after = Coverage.grid(fixed, 2, 20);
        Coverage.Stats a = Coverage.stats(after, before, Coverage.TARGET), b = Coverage.stats(before, after, Coverage.TARGET);
        assertEquals(a.cells, b.cells);
        assertEquals(1.0, a.fraction(), 0);
        assertTrue(b.fraction() < 0.8);
        assertTrue(Coverage.weakZones(after, Coverage.TARGET, 0.02).isEmpty());
    }

    @Test public void pairsByNameThenPosition() {
        List<Coverage.Mark> before = Arrays.asList(new Coverage.Mark("客廳", 0.2, 0.2, -50),
                new Coverage.Mark("主臥", 0.8, 0.8, -80), new Coverage.Mark("點3", 0.5, 0.5, -70));
        List<Coverage.Mark> after = Arrays.asList(new Coverage.Mark("主臥", 0.8, 0.8, -60),
                new Coverage.Mark("走廊", 0.51, 0.52, -58), new Coverage.Mark("陽台", 0.95, 0.05, -66));
        List<Coverage.Pair> p = Coverage.pairs(before, after, 1, 0.08);
        assertEquals(2, p.size());
        assertEquals("主臥", p.get(0).name);
        assertEquals(-80, p.get(0).before, 0);
        assertEquals(-60, p.get(0).after, 0);
        assertEquals("走廊", p.get(1).name);
        assertEquals(-70, p.get(1).before, 0);
        assertFalse(p.get(1).before == p.get(1).after);
    }

    @Test public void separateAreasCannotProveImprovement() {
        List<Idw.Point> left = Arrays.asList(new Idw.Point(0.05, 0.2, -80),
                new Idw.Point(0.05, 0.5, -80), new Idw.Point(0.05, 0.8, -80));
        List<Idw.Point> right = Arrays.asList(new Idw.Point(0.95, 0.2, -45),
                new Idw.Point(0.95, 0.5, -45), new Idw.Point(0.95, 0.8, -45));
        Coverage.Comparison result = Coverage.compare(Coverage.grid(left, 2, 100),
                Coverage.grid(right, 2, 100), java.util.Collections.emptyList(), Coverage.TARGET);
        assertEquals(Coverage.Comparison.Basis.NONE, result.basis);
        assertEquals(-1, result.before, 0);
        assertEquals(-1, result.after, 0);
    }

    @Test public void extraUnmatchedPointsCannotInflatePairedConclusion() {
        List<Coverage.Mark> before = Arrays.asList(new Coverage.Mark("desk", 0.2, 0.2, -80));
        List<Coverage.Mark> after = Arrays.asList(new Coverage.Mark("desk", 0.2, 0.2, -80),
                new Coverage.Mark("new point", 0.9, 0.9, -40));
        Coverage.Comparison result = Coverage.compare(null, null, Coverage.pairs(before, after, 1, .05), Coverage.TARGET);
        assertEquals(Coverage.Comparison.Basis.PAIRS, result.basis);
        assertEquals(1, result.count);
        assertEquals(0, result.before, 0);
        assertEquals(0, result.after, 0);
    }

    @Test public void laterNamedPointCannotBeConsumedByAnEarlierNewPoint() {
        List<Coverage.Mark> before = Arrays.asList(new Coverage.Mark("desk", .10, .50, -40));
        Coverage.Mark extra = new Coverage.Mark("new point", .12, .50, -40);
        Coverage.Mark desk = new Coverage.Mark("desk", .10, .50, -80);
        for (List<Coverage.Mark> after : permutations(Arrays.asList(extra, desk))) {
            List<Coverage.Pair> pairs = Coverage.pairs(before, after, 1, 1.5 / 20);
            assertEquals(1, pairs.size());
            assertEquals("desk", pairs.get(0).name);
            assertEquals(-40, pairs.get(0).before, 0);
            assertEquals(-80, pairs.get(0).after, 0);
            Coverage.Comparison result = Coverage.compare(null, null, pairs, Coverage.TARGET);
            assertEquals(Coverage.Comparison.Basis.PAIRS, result.basis);
            assertEquals(1, result.before, 0);
            assertEquals(0, result.after, 0);
        }
    }

    @Test public void pairingDoesNotDependOnEitherSurveysRecordingOrder() {
        List<Coverage.Mark> before = Arrays.asList(new Coverage.Mark("desk", .10, .50, -40),
                new Coverage.Mark("old east", .50, .50, -75), new Coverage.Mark("old west", .70, .50, -60));
        List<Coverage.Mark> after = Arrays.asList(new Coverage.Mark("new point", .12, .50, -40),
                new Coverage.Mark("desk", .10, .50, -80), new Coverage.Mark("east", .51, .50, -50),
                new Coverage.Mark("west", .69, .50, -80));
        for (List<Coverage.Mark> b : permutations(before)) for (List<Coverage.Mark> a : permutations(after)) {
            List<Coverage.Pair> pairs = Coverage.pairs(b, a, 1, .075);
            assertEquals(3, pairs.size());
            java.util.Map<String, Double> oldValues = new java.util.HashMap<>();
            for (Coverage.Pair pair : pairs) oldValues.put(pair.name, pair.before);
            assertEquals(-40, oldValues.get("desk"), 0);
            assertEquals(-75, oldValues.get("east"), 0);
            assertEquals(-60, oldValues.get("west"), 0);
            Coverage.Comparison result = Coverage.compare(null, null, pairs, Coverage.TARGET);
            assertEquals(2.0 / 3, result.before, 0);
            assertEquals(1.0 / 3, result.after, 0);
        }
    }

    @Test public void geometricPairsAlsoReserveTheClosestMatchBeforeTheNextRound() {
        List<Coverage.Mark> before = Arrays.asList(new Coverage.Mark("old left", 0, .5, -80),
                new Coverage.Mark("old right", .09, .5, -40));
        List<Coverage.Mark> after = Arrays.asList(new Coverage.Mark("new middle", .04, .5, -60),
                new Coverage.Mark("new left", 0, .5, -85));
        for (List<Coverage.Mark> b : permutations(before)) for (List<Coverage.Mark> a : permutations(after)) {
            List<Coverage.Pair> pairs = Coverage.pairs(b, a, 1, .1);
            assertEquals(2, pairs.size());
            for (Coverage.Pair pair : pairs)
                assertEquals(pair.name.equals("new left") ? -80 : -40, pair.before, 0);
        }
    }

    @Test public void equidistantPositionsCannotBeArbitrarilyPaired() {
        List<Coverage.Mark> sides = Arrays.asList(new Coverage.Mark("left", .4, .5, -80),
                new Coverage.Mark("right", .6, .5, -40));
        List<Coverage.Mark> middle = Arrays.asList(new Coverage.Mark("middle", .5, .5, -60));
        for (List<Coverage.Mark> order : permutations(sides)) {
            assertTrue(Coverage.pairs(order, middle, 1, .15).isEmpty());
            assertTrue(Coverage.pairs(middle, order, 1, .15).isEmpty());
        }
        // Floating point rounding must not make a near-tie depend on which candidate was visited first.
        List<Coverage.Mark> almostSame = Arrays.asList(new Coverage.Mark("a", .4, .5, -80),
                new Coverage.Mark("b", .4 + .5e-9, .5, -40), new Coverage.Mark("c", .4 + 1.1e-9, .5, -60));
        for (List<Coverage.Mark> order : permutations(almostSame))
            assertTrue(Coverage.pairs(order, middle, 1, .15).isEmpty());
    }

    @Test public void unknownPositionsCanMatchByUniqueNameButMalformedMarksCannot() {
        List<Coverage.Mark> before = Arrays.asList(new Coverage.Mark("desk", .2, .2, -80));
        assertEquals(1, Coverage.pairs(before,
                Arrays.asList(new Coverage.Mark("desk", -1, -1, -60)), 1, .05).size());
        for (Coverage.Mark bad : Arrays.asList(new Coverage.Mark("desk", Double.NaN, .2, -60),
                new Coverage.Mark("desk", -1, .2, -60), new Coverage.Mark("desk", 1.2, .2, -60),
                new Coverage.Mark("desk", .2, .2, Double.NaN)))
            assertTrue(Coverage.pairs(before, Arrays.asList(bad), 1, .05).isEmpty());
    }

    private static List<List<Coverage.Mark>> permutations(List<Coverage.Mark> marks) {
        List<List<Coverage.Mark>> out = new ArrayList<>();
        permutations(new ArrayList<>(marks), 0, out);
        return out;
    }

    private static void permutations(List<Coverage.Mark> marks, int index, List<List<Coverage.Mark>> out) {
        if (index == marks.size()) { out.add(new ArrayList<>(marks)); return; }
        for (int i = index; i < marks.size(); i++) {
            java.util.Collections.swap(marks, index, i);
            permutations(marks, index + 1, out);
            java.util.Collections.swap(marks, index, i);
        }
    }

    @Test public void repeatedNameAtDifferentPositionIsNotTheSameSpot() {
        List<Coverage.Mark> before = Arrays.asList(new Coverage.Mark("point 1", 0.1, 0.1, -80));
        List<Coverage.Mark> after = Arrays.asList(new Coverage.Mark("point 1", 0.9, 0.9, -40));
        assertTrue(Coverage.pairs(before, after, 1, .05).isEmpty());
    }

    @Test public void ambiguousUnplacedNamesAreNotReliablePairs() {
        List<Coverage.Mark> before = Arrays.asList(new Coverage.Mark("room", -1, -1, -80),
                new Coverage.Mark("room", -1, -1, -50));
        assertTrue(Coverage.pairs(before, Arrays.asList(new Coverage.Mark("room", -1, -1, -40)), 1, .05).isEmpty());
    }

    @Test public void commonAreaRemainsAValidComparison() {
        Coverage.Grid before = Coverage.grid(leftStrong(), 2, 20);
        List<Idw.Point> improved = new ArrayList<>();
        for (Idw.Point p : leftStrong()) improved.add(new Idw.Point(p.x, p.y, -50));
        Coverage.Comparison result = Coverage.compare(before, Coverage.grid(improved, 2, 20),
                java.util.Collections.emptyList(), Coverage.TARGET);
        assertEquals(Coverage.Comparison.Basis.AREA, result.basis);
        assertTrue(result.count > 0);
        assertTrue(result.after > result.before);
    }

    @Test public void changedScaleAloneCannotProveSignalImprovement() {
        List<Idw.Point> points = Arrays.asList(new Idw.Point(.1, .2, -67), new Idw.Point(.1, .5, -67),
                new Idw.Point(.1, .8, -67), new Idw.Point(.4, .2, -85),
                new Idw.Point(.4, .5, -85), new Idw.Point(.4, .8, -85));
        List<Coverage.Pair> pairs = new ArrayList<>();
        for (Idw.Point p : points) pairs.add(new Coverage.Pair("same spot", p.value, p.value));
        Coverage.Comparison result = Coverage.compare(Coverage.grid(points, 2, 20),
                Coverage.grid(points, 2, 100), pairs, Coverage.TARGET);
        assertEquals(Coverage.Comparison.Basis.PAIRS, result.basis);
        assertEquals(result.before, result.after, 0);
    }
}
