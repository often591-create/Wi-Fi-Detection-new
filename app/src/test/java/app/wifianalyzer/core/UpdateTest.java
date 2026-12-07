package app.wifianalyzer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UpdateTest {
    private static String release(String tag) {
        return "{\"url\":\"https://api.github.com/x\",\"html_url\":\"https://github.com/x/releases/tag/" + tag
                + "\",\"tag_name\":\"" + tag + "\",\"name\":\"WiFi\",\"assets\":[{\"name\":\"WiFiAnalyzer.apk\"}]}";
    }

    @Test public void newerBuildIsReported() {
        Update.Result r = Update.parse(release("v4.2.2-build-7"), 2003);
        assertNotNull(r);
        assertTrue(r.newer);
        assertEquals("4.2.2", r.version);
        assertEquals(2007, r.code);
    }

    @Test public void sameBuildIsNotNewer() {
        assertFalse(Update.parse(release("v4.2.1-build-3"), 2003).newer);
    }

    @Test public void olderBuildIsNotNewer() {
        assertFalse(Update.parse(release("v4.2.1-build-2"), 2003).newer);
    }

    @Test public void tagWithoutBuildNumberIsIgnored() {
        assertNull(Update.parse(release("v5"), 2003));
        assertNull(Update.parse(release("latest"), 2003));
    }

    @Test public void brokenOrEmptyJsonIsIgnored() {
        assertNull(Update.parse(null, 2003));
        assertNull(Update.parse("", 2003));
        assertNull(Update.parse("{\"message\":\"Not Found\"}", 2003));
        assertNull(Update.parse("<html>rate limited</html>", 2003));
    }

    @Test public void hugeBuildNumberDoesNotCrash() {
        assertNull(Update.parse(release("v1.0-build-99999999999999"), 2003));
    }
}
