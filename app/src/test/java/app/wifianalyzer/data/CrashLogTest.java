package app.wifianalyzer.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CrashLogTest {
    @Test public void shortTextIsKept() {
        assertEquals("a\nb\n", CrashLog.tail("a\nb\n", 100));
    }

    @Test public void longTextKeepsTheNewestLinesWithoutCuttingOne() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 200; i++) s.append("line ").append(i).append('\n');
        String t = CrashLog.tail(s.toString(), 100);
        assertTrue(t.length() <= 100);
        assertTrue(t.startsWith("line "));
        assertTrue(t.endsWith("line 199\n"));
    }

    @Test public void oneHugeLineIsStillTrimmed() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 300; i++) s.append('x');
        assertEquals(100, CrashLog.tail(s.toString(), 100).length());
    }
}
