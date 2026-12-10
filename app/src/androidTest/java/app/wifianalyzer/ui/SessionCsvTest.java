package app.wifianalyzer.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.data.Store;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Real streaming export bytes, including the BOM and quoted Unicode fields. */
@RunWith(AndroidJUnit4.class)
public class SessionCsvTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    @Test public void wifiChineseQuotedFieldsAndUnknownReadingsKeepAllColumns() throws Exception {
        Store.WifiRow measured = new Store.WifiRow();
        measured.t = 1000;
        measured.rssi = -61;
        measured.link = 866;
        measured.freq = 5180;
        measured.bssid = "aa:bb:cc:dd:ee:01";
        measured.ssid = "客廳,\"Mesh\"";
        measured.mark = "桌邊\n測點1";
        measured.x = .125;
        measured.y = .875;
        Store.WifiRow unknown = new Store.WifiRow();
        unknown.t = 2000;
        File file = File.createTempFile("wifi-csv-", ".csv", context.getCacheDir());
        try {
            assertTrue(SessionActivity.writeCsv(context, Uri.fromFile(file), Store.WIFI,
                    Arrays.asList(measured, unknown), Collections.emptyList()));
            assertEquals("time,rssi_dbm,link_mbps,freq_mhz,channel,bssid,ssid,mark,plan_x,plan_y\r\n"
                    + Fmt.iso(measured.t) + ",-61,866,5180,36,aa:bb:cc:dd:ee:01,\"客廳,\"\"Mesh\"\"\",\"桌邊\n測點1\",0.1250,0.8750\r\n"
                    + Fmt.iso(unknown.t) + ",,,,,,,,,\r\n", content(file));
        } finally {
            file.delete();
        }
    }

    @Test public void cellSinrAndCoordinatesDistinguishUnknownFromZero() throws Exception {
        Store.CellRow measured = new Store.CellRow();
        measured.t = 3000;
        measured.type = "LTE";
        measured.rsrp = -98;
        measured.rsrq = -12;
        measured.sinr = -4.5;
        measured.pci = 123;
        measured.channel = 1650;
        measured.band = "B3";
        measured.cell = "0012345";
        measured.area = 42;
        measured.plmn = "46692";
        measured.lat = 25.033964;
        measured.lon = 121.564468;
        measured.mark = "門口,\"北\"";
        Store.CellRow unknown = new Store.CellRow();
        unknown.t = 4000;
        Store.CellRow zero = new Store.CellRow();
        zero.t = 5000;
        zero.sinr = 0;
        zero.lat = zero.lon = 0;
        File file = File.createTempFile("cell-csv-", ".csv", context.getCacheDir());
        try {
            assertTrue(SessionActivity.writeCsv(context, Uri.fromFile(file), Store.CELL1,
                    Collections.emptyList(), Arrays.asList(measured, unknown, zero)));
            assertEquals("time,type,rsrp,rsrq,sinr,pci,channel,band,cell,tac_lac,plmn,lat,lon,mark\r\n"
                    + Fmt.iso(measured.t) + ",LTE,-98,-12,-4.5,123,1650,B3,0012345,42,46692,25.033964,121.564468,\"門口,\"\"北\"\"\"\r\n"
                    + Fmt.iso(unknown.t) + ",,,,,,,,,,,,,\r\n"
                    + String.join(",", Fmt.iso(zero.t), "", "", "", "0.0", "", "", "", "", "", "", "0.000000", "0.000000", "")
                    + "\r\n", content(file));
        } finally {
            file.delete();
        }
    }

    private String content(File file) throws Exception {
        byte[] bytes = Files.readAllBytes(file.toPath());
        assertTrue(bytes.length > 3);
        assertEquals(0xef, bytes[0] & 0xff);
        assertEquals(0xbb, bytes[1] & 0xff);
        assertEquals(0xbf, bytes[2] & 0xff);
        String csv = new String(bytes, StandardCharsets.UTF_8);
        assertEquals(-1, csv.indexOf('\ufeff', 1));
        return csv.substring(1);
    }
}
