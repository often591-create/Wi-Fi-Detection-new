package app.wifianalyzer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Arrays;
import org.junit.Test;

public class CsvSpreadsheetTest {
    @Test public void explicitTextColumnsNeutralizeAsciiAndFullWidthFormulaLeaders() {
        for (String text : Arrays.asList("=1+1", "+1+1", "-1+1", "@SUM(1,1)", "＝1+1", "＋1+1", "－1+1", "＠SUM(1,1)", "-61"))
            assertEquals("text: " + text, Csv.spreadsheetText(text));
    }

    @Test public void formulaLeadersCannotHideBehindWhitespaceControlsOrTextEscapes() {
        for (String prefix : Arrays.asList(" ", "\t", "\r\n", "\u0000", "\u00a0", "\u200b", "\ufeff", "'", " \t'\ufeff"))
            for (String formula : Arrays.asList("=1+1", "＋1+1", "@SUM(1,1)")) {
                String value = prefix + formula;
                assertEquals("text: " + value, Csv.spreadsheetText(value));
            }
    }

    @Test public void ordinaryTextAndCsvQuotingKeepTheOriginalContent() {
        assertNull(Csv.spreadsheetText(null));
        for (String value : Arrays.asList("", " ", "\t", "普通網路", " 客廳", "客廳,\"Mesh\"", "room\n=1+1",
                "network=1+1", "name,=1+1", "0012345", "text: =1+1"))
            assertEquals(value, Csv.spreadsheetText(value));
        assertEquals("\"text: =SUM(1,1)\"", Csv.field(Csv.spreadsheetText("=SUM(1,1)")));
        assertEquals("text: =1+1", Csv.spreadsheetText(Csv.spreadsheetText("=1+1")));
    }

    @Test public void rawCsvAndSignedNumericColumnsAreUnchanged() {
        assertEquals("=1+1,-61,-4.5,-25.033964\r\n", Csv.line("=1+1", -61, Fmt.one(-4.5), "-25.033964"));
        assertEquals("text: =1+1,-61,-4.5,-25.033964\r\n",
                Csv.line(Csv.spreadsheetText("=1+1"), -61, Fmt.one(-4.5), "-25.033964"));
        assertEquals(Arrays.asList("=1+1", "-61", "-4.5"), Csv.split("=1+1,-61,-4.5"));
    }
}
