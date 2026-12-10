package app.wifianalyzer.net;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CellReaderPlmnTest {
    @Test public void androidEightNumericIdentityMatchesTheRegisteredOperator() {
        assertTrue(CellReader.legacyPlmnMatches("46692", 466, 92));
        assertTrue(CellReader.legacyPlmnMatches("310260", 310, 260));
    }

    @Test public void leadingZeroesDoNotLoseTheMccMncBoundary() {
        assertTrue(CellReader.legacyPlmnMatches("00101", 1, 1));
        assertTrue(CellReader.legacyPlmnMatches("310007", 310, 7));
        assertFalse(CellReader.legacyPlmnMatches("46692", 46, 692));
    }

    @Test public void anotherSimOperatorAndUnavailableIdentityDoNotMatch() {
        assertFalse(CellReader.legacyPlmnMatches("46692", 466, 97));
        assertFalse(CellReader.legacyPlmnMatches("46692", 460, 92));
        assertFalse(CellReader.legacyPlmnMatches("46692", Integer.MAX_VALUE, 92));
        assertFalse(CellReader.legacyPlmnMatches("46692", 466, Integer.MAX_VALUE));
        assertFalse(CellReader.legacyPlmnMatches("46692", -1, 92));
    }

    @Test public void missingOrMalformedOperatorIsNotALegacyPlmnMatch() {
        assertFalse(CellReader.legacyPlmnMatches(null, 466, 92));
        assertFalse(CellReader.legacyPlmnMatches("", 466, 92));
        assertFalse(CellReader.legacyPlmnMatches("466", 466, 92));
        assertFalse(CellReader.legacyPlmnMatches("466x2", 466, 92));
    }
}
