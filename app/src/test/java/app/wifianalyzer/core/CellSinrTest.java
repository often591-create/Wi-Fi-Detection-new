package app.wifianalyzer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** getRssnr changed from tenths of dB to dB in Android 11; the magnitude cannot identify the unit. */
public class CellSinrTest {
    @Test public void androidEightThroughTenAlwaysUseTenthsOfADb() {
        for (int sdk : new int[]{26, 27, 28, 29})
            for (int raw : new int[]{-200, -51, -50, -40, -1, 0, 1, 40, 50, 51, 125, 300})
                assertEquals("API " + sdk + ", raw " + raw, raw / 10.0, CellMath.sinrDb(raw, sdk), 0);
    }

    @Test public void androidElevenAndLaterAlreadyReturnDb() {
        for (int sdk : new int[]{30, 31, 34, 36})
            for (int raw : new int[]{-20, -4, -1, 0, 1, 4, 5, 12, 30})
                assertEquals("API " + sdk + ", raw " + raw, raw, CellMath.sinrDb(raw, sdk), 0);
    }

    @Test public void unavailableAndOutOfContractValuesStayUnknown() {
        for (int sdk : new int[]{26, 29, 30, 36}) {
            assertTrue(Double.isNaN(CellMath.sinrDb(Integer.MAX_VALUE, sdk)));
            assertTrue(Double.isNaN(CellMath.sinrDb(Integer.MIN_VALUE, sdk)));
        }
        for (int raw : new int[]{-201, 301}) assertTrue(Double.isNaN(CellMath.sinrDb(raw, 29)));
        for (int raw : new int[]{-21, 31, 40, 125}) assertTrue(Double.isNaN(CellMath.sinrDb(raw, 30)));
    }
}
