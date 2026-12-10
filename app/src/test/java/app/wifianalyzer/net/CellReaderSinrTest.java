package app.wifianalyzer.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class CellReaderSinrTest {
    @Test public void snapshotConversionUsesThePlatformVersion() {
        assertEquals(4, CellReader.lteSinrDb(40, 29), 0);
        assertEquals(-4, CellReader.lteSinrDb(-40, 29), 0);
        assertEquals(4, CellReader.lteSinrDb(4, 30), 0);
        assertEquals(-4, CellReader.lteSinrDb(-4, 30), 0);
    }

    @Test public void unavailableReadingsCannotBecomeAStoredNumericSinr() {
        for (int sdk : new int[]{26, 29, 30, 36}) {
            assertNull(CellReader.lteSinrDb(Integer.MAX_VALUE, sdk));
            assertNull(CellReader.lteSinrDb(Integer.MIN_VALUE, sdk));
        }
        assertNull(CellReader.lteSinrDb(40, 30));
    }
}
