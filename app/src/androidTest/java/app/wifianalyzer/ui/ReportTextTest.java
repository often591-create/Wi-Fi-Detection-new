package app.wifianalyzer.ui;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Analyzer;
import app.wifianalyzer.core.Roaming;
import app.wifianalyzer.data.Json;
import app.wifianalyzer.data.Store;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ReportTextTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    private String report(int count, boolean measured) throws Exception {
        List<Analyzer.Sample> samples = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Analyzer.Sample s = new Analyzer.Sample();
            s.rx = 8_000_000; s.rssi = -45; s.link = 500;
            if (measured) { s.gwLoss = s.extLoss = 0; s.gwMs = 2; s.extMs = 15; }
            samples.add(s);
        }
        JSONObject summary = new JSONObject();
        summary.put("samples", count);
        summary.put("findings", Json.findings(Analyzer.findings(samples)));
        summary.put("complete", new Analyzer.Summary(samples).complete());
        return Texts.observeReport(context, summary.toString());
    }

    @Test public void missingAndShortObservationsNeverGetAHealthyHeadline() throws Exception {
        for (String report : new String[]{report(40, false), report(3, true)}) {
            assertTrue(report.startsWith(context.getString(R.string.no_data_headline)));
            assertFalse(report.startsWith(context.getString(R.string.no_problem)));
        }
        assertTrue(report(40, true).startsWith(context.getString(R.string.no_problem)));
    }

    @Test public void oldEmptySummaryWithNoProbeDataDoesNotClaimHealth() {
        String report = Texts.observeReport(context, "{\"samples\":40,\"findings\":[],\"gwIdle\":-1,\"gwBusy\":-1,\"extIdle\":-1,\"extBusy\":-1}");
        assertTrue(report.startsWith(context.getString(R.string.no_data_headline)));
    }

    @Test public void observedOutageIsStillReportedWhenProbesAreIncomplete() throws Exception {
        List<Analyzer.Sample> samples = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            Analyzer.Sample sample = new Analyzer.Sample();
            sample.wifi = false;
            samples.add(sample);
        }
        JSONObject summary = new JSONObject();
        summary.put("samples", samples.size());
        summary.put("findings", Json.findings(Analyzer.findings(samples)));
        summary.put("complete", new Analyzer.Summary(samples).complete());
        assertTrue(Texts.observeReport(context, summary.toString()).startsWith(
                context.getString(R.string.main_problem, context.getString(R.string.f_dropped))));
    }

    @Test public void oneOfflineSampleHasUnknownDuration() {
        Roaming roaming = new Roaming();
        roaming.offer(1000, "aa:bb:cc:dd:ee:01", -60);
        roaming.offer(1500, null, -127);
        roaming.offer(2000, "aa:bb:cc:dd:ee:02", -50);
        assertEquals(1, roaming.events().size());
        Roaming.Event event = roaming.events().get(0);
        assertTrue(event.sawOffline);
        assertEquals(0, event.downMs);
        assertEquals(context.getString(R.string.roam_line_unknown, app.wifianalyzer.core.Fmt.time(event.time),
                event.from, event.to, event.rssiBefore, event.rssiAfter), Texts.roam(context, event));
    }

    @Test public void markedOnlySurveyTextCountsValidMarksWithoutClaimingContinuousEvidence() {
        List<Store.WifiRow> rows = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            Store.WifiRow row = new Store.WifiRow();
            row.mark = "Point " + i;
            row.rssi = -50;
            rows.add(row);
        }
        Store.WifiRow unavailable = new Store.WifiRow();
        unavailable.mark = "Unavailable";
        unavailable.rssi = -127;
        rows.add(unavailable);
        assertEquals(context.getString(R.string.pdf_marks_only, 7), Texts.surveyNoSamples(context, rows));
        assertEquals(context.getString(R.string.pdf_advice_marks_only, 7), Texts.surveyAdviceNoSamples(context, rows));
        rows.clear();
        rows.add(unavailable);
        assertEquals(context.getString(R.string.pdf_no_samples), Texts.surveyNoSamples(context, rows));
        assertEquals(context.getString(R.string.pdf_advice_no_data), Texts.surveyAdviceNoSamples(context, rows));
    }

    @Test public void markedOnlySessionKeepsMarksOutOfContinuousStatistics() {
        long id = Store.newSession(context, Store.WIFI, "Marked-only summary regression", "", null);
        assertTrue(id > 0);
        try {
            for (int i = 0; i < 8; i++) {
                Store.WifiRow row = new Store.WifiRow();
                row.t = 1000 + i;
                row.mark = "Point " + i;
                row.rssi = i < 7 ? -50 : -127;
                assertTrue(Store.addWifi(context, id, row) > 0);
            }
            Store.endSession(context, id, null);
            assertSessionSummary(id, R.string.pdf_marks_only, 7);

            // Adding real continuous samples changes their statistics only; marks stay out of the denominator.
            for (int rssi : new int[]{-90, -60}) {
                Store.WifiRow row = new Store.WifiRow();
                row.t = 3000 + rssi;
                row.rssi = rssi;
                assertTrue(Store.addWifi(context, id, row) > 0);
            }
            assertSessionSummary(id, R.string.pdf_summary, 2, -90, -75, -60, 50, 8, 0);
        } finally {
            Store.deleteSession(context, id);
        }
    }

    private void assertSessionSummary(long id, int textId, Object... args) {
        Intent intent = new Intent(context, SessionActivity.class).putExtra(SessionActivity.ID, id);
        try (ActivityScenario<SessionActivity> scenario = ActivityScenario.launch(intent)) {
            boolean[] found = {false};
            long deadline = SystemClock.elapsedRealtime() + 10_000;
            while (!found[0] && SystemClock.elapsedRealtime() < deadline) {
                scenario.onActivity(activity -> found[0] = DeviceTest.find(activity.getWindow().getDecorView(),
                        activity.getString(textId, args)) != null);
                if (!found[0]) SystemClock.sleep(25);
            }
            assertTrue("Session summary did not reflect its actual sample types", found[0]);
        }
    }

    @Test public void storedTcpFindingsKeepTheConnectionFailureLabel() {
        app.wifianalyzer.core.Judge.Net network = new app.wifianalyzer.core.Judge.Net();
        network.wifi = network.internet = network.dnsOk = true;
        network.rssi = -45;
        network.gwLoss = network.extLoss = 20;
        network.gwAvg = 50; network.extAvg = 200;
        network.gwJitter = network.extJitter = 10;
        network.gwTcpMethod = network.extTcp = true;
        List<app.wifianalyzer.core.Finding> restored = Json.findings(
                Json.findings(app.wifianalyzer.core.Judge.network(network)));
        int tcpFindings = 0;
        for (app.wifianalyzer.core.Finding finding : restored) {
            if (finding.code == app.wifianalyzer.core.Finding.Code.ROUTER_UNSTABLE
                    || finding.code == app.wifianalyzer.core.Finding.Code.EXT_SLOW) {
                assertTrue(Texts.detail(context, finding).startsWith("TCP"));
                tcpFindings++;
            }
        }
        assertEquals(2, tcpFindings);
    }
}
