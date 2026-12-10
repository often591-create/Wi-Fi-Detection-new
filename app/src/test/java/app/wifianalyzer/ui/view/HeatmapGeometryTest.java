package app.wifianalyzer.ui.view;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HeatmapGeometryTest {
    @Test public void scaleBarAndLabelAgreeForSmallPlans() {
        assertEquals(.1, HeatmapView.scaleLength(.5), 1e-12);
        assertEquals("0.1 m", HeatmapView.scaleText(HeatmapView.scaleLength(.5)));
        assertEquals("0.01 m", HeatmapView.scaleText(HeatmapView.scaleLength(.05)));
        assertEquals("0.5 m", HeatmapView.scaleText(HeatmapView.scaleLength(2.5)));
        assertEquals("2 m", HeatmapView.scaleText(HeatmapView.scaleLength(20)));
        for (double width : new double[]{.005, .05, .1, .5, 1, 2, 2.5, 10, 20, 100, 2000}) {
            double bar = HeatmapView.scaleLength(width);
            assertTrue(bar > 0);
            assertTrue("bar must fit within one fifth of the plan: " + width, bar <= width / 5 + 1e-12);
        }
        for (double invalid : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY})
            assertEquals(0, HeatmapView.scaleLength(invalid), 0);
    }

    @Test public void thinImportedPlansCannotCreateZeroOrHugeExportBitmaps() {
        assertArrayEquals(new int[]{760, 380}, HeatmapView.renderSize(2048, 1024, 760));
        assertArrayEquals(new int[]{760, 1}, HeatmapView.renderSize(2048, 1, 760));
        assertArrayEquals(new int[]{760, 2048}, HeatmapView.renderSize(1, 2048, 760));
        for (int[] dimensions : new int[][]{{1, Integer.MAX_VALUE}, {Integer.MAX_VALUE, 1}, {1, 1}}) {
            int[] output = HeatmapView.renderSize(dimensions[0], dimensions[1], Integer.MAX_VALUE);
            assertTrue(output[0] > 0 && output[0] <= HeatmapView.MAX_RENDER_SIDE);
            assertTrue(output[1] > 0 && output[1] <= HeatmapView.MAX_RENDER_SIDE);
        }
    }

    @Test public void thinViewFramesCannotCreateUnboundedHeatLayers() {
        // Fitting a 1 × 2048 plan into a 560 px-high screen leaves a subpixel-wide plan frame.
        assertEquals(320, HeatmapView.heatRows(560f / 2048, 560));
        assertEquals(320, HeatmapView.heatRows(1, 2048));
        assertEquals(24, HeatmapView.heatRows(2048, 1));
        assertEquals(80, HeatmapView.heatRows(760, 380));
        assertEquals(160, HeatmapView.heatRows(760, 760));
    }
}
