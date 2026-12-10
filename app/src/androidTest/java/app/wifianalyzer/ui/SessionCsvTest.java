package app.wifianalyzer.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.wifianalyzer.core.Csv;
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

    @Test public void formulaProtectionChangesOnlyExportedTextAndKeepsSignedNumbers() throws Exception {
        Store.WifiRow wifi = new Store.WifiRow();
        wifi.t = 6000;
        wifi.rssi = -61;
        wifi.link = 0;
        wifi.bssid = "@mac";
        wifi.ssid = " \t=1+1";
        wifi.mark = "\ufeff＋1+1";
        wifi.x = .125;
        wifi.y = .875;
        Store.CellRow cell = new Store.CellRow();
        cell.t = 7000;
        cell.type = "=1+1";
        cell.rsrp = -99;
        cell.rsrq = -12;
        cell.sinr = -4.5;
        cell.band = "+B3";
        cell.cell = "＠id";
        cell.plmn = "@carrier";
        cell.lat = -25.033964;
        cell.lon = -121.564468;
        cell.mark = "\t-1+1";
        File file = File.createTempFile("text-only-protection-", ".csv", context.getCacheDir());
        try {
            assertTrue(SessionActivity.writeCsv(context, Uri.fromFile(file), Store.WIFI,
                    Collections.singletonList(wifi), Collections.emptyList()));
            assertEquals(Arrays.asList(Fmt.iso(wifi.t), "-61", "0", "", "", "text: @mac", "text:  \t=1+1",
                    "text: \ufeff＋1+1", "0.1250", "0.8750"), Csv.split(content(file).split("\r\n")[1]));
            assertEquals(" \t=1+1", wifi.ssid);
            assertEquals("\ufeff＋1+1", wifi.mark);
            assertTrue(SessionActivity.writeCsv(context, Uri.fromFile(file), Store.CELL1,
                    Collections.emptyList(), Collections.singletonList(cell)));
            assertEquals(Arrays.asList(Fmt.iso(cell.t), "text: =1+1", "-99", "-12", "-4.5", "", "", "text: +B3",
                    "text: ＠id", "", "text: @carrier", "-25.033964", "-121.564468", "text: \t-1+1"),
                    Csv.split(content(file).split("\r\n")[1]));
            assertEquals("=1+1", cell.type);
            assertEquals("@carrier", cell.plmn);
            assertEquals("\t-1+1", cell.mark);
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
        // User text can itself contain U+FEFF; the encoding marker belongs only to the start.
        return csv.substring(1);
    }
}
