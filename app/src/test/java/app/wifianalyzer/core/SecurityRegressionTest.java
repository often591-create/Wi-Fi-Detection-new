package app.wifianalyzer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class SecurityRegressionTest {
    @Test public void androidRsnOweIsEnhancedOpenNotWpa2() {
        String caps = "[RSN-OWE-CCMP][ESS]";
        assertEquals(Security.Kind.OWE, Security.kind(caps));
        assertTrue(Security.issues(caps).isEmpty());
    }

    @Test public void oweTransitionExplainsTheUnencryptedCompatibilityOption() {
        String caps = "[RSN-OWE_TRANSITION-CCMP][ESS]";
        assertEquals(Security.Kind.OWE_TRANSITION, Security.kind(caps));
        List<Security.Issue> issues = Security.issues(caps);
        assertEquals(Arrays.asList(Security.Issue.OWE_TRANSITION), issues);
        assertFalse(issues.contains(Security.Issue.NO_WPA3));
    }

    @Test public void ordinaryPasswordAndEnterpriseModesKeepTheirClassification() {
        assertEquals(Security.Kind.WPA2, Security.kind("[RSN-PSK-CCMP][ESS]"));
        assertTrue(Security.issues("[RSN-PSK-CCMP][ESS]").contains(Security.Issue.NO_WPA3));
        assertEquals(Security.Kind.WPA3, Security.kind("[RSN-SAE-CCMP][ESS]"));
        assertEquals(Security.Kind.WPA2_WPA3, Security.kind("[RSN-PSK+SAE-CCMP][ESS]"));
        assertEquals(Security.Kind.ENTERPRISE, Security.kind("[RSN-EAP/SHA1-CCMP][ESS]"));
    }

    @Test public void aLegitimateOpenOwePairIsNotCalledAPasswordMismatch() {
        WifiMath.Net open = new WifiMath.Net(), owe = new WifiMath.Net();
        open.ssid = owe.ssid = "Guest";
        open.caps = "[ESS]";
        owe.caps = "[RSN-OWE_TRANSITION-CCMP][ESS]";
        assertTrue(Security.twins(Arrays.asList(open, owe)).isEmpty());
        owe.caps = "[RSN-PSK-CCMP][ESS]";
        assertTrue(Security.twins(Arrays.asList(open, owe)).containsKey("Guest"));
    }
}
