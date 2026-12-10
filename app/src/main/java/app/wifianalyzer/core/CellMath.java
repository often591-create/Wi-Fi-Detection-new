package app.wifianalyzer.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** LTE / NR band and frequency lookup, signal ratings. No Android dependency. */
public final class CellMath {
    private CellMath() { }

    // band, first EARFCN, last EARFCN, downlink MHz, uplink MHz, TDD (3GPP TS 36.101)
    private static final int[][] LTE = {
            {1, 0, 599, 2110, 1920, 0}, {3, 1200, 1949, 1805, 1710, 0}, {5, 2400, 2649, 869, 824, 0},
            {7, 2750, 3449, 2620, 2500, 0}, {8, 3450, 3799, 925, 880, 0}, {20, 6150, 6449, 791, 832, 0},
            {28, 9210, 9659, 758, 703, 0}, {32, 9920, 10359, 1452, 1452, 0},
            {34, 36200, 36349, 2010, 2010, 1}, {38, 37750, 38249, 2570, 2570, 1},
            {39, 38250, 38649, 1880, 1880, 1}, {40, 38650, 39649, 2300, 2300, 1},
            {41, 39650, 41589, 2496, 2496, 1}, {42, 41590, 43589, 3400, 3400, 1}};

    // NR band, downlink low MHz, high MHz, TDD (3GPP TS 38.101-1), most specific first where they overlap
    private static final Object[][] NR = {
            {"n78", 3300.0, 3800.0, true}, {"n77", 3300.0, 4200.0, true}, {"n79", 4400.0, 5000.0, true},
            {"n41", 2496.0, 2690.0, true}, {"n38", 2570.0, 2620.0, true}, {"n7", 2620.0, 2690.0, false},
            {"n40", 2300.0, 2400.0, true}, {"n1", 2110.0, 2170.0, false}, {"n3", 1805.0, 1880.0, false},
            {"n8", 925.0, 960.0, false}, {"n28", 758.0, 803.0, false}, {"n5", 869.0, 894.0, false},
            {"n258", 24250.0, 27500.0, true}, {"n257", 26500.0, 29500.0, true}};

    /** {band text, "DL/UL MHz"} or null if unknown. */
    public static String[] lte(int earfcn) {
        for (int[] b : LTE) {
            if (earfcn < b[1] || earfcn > b[2]) continue;
            double offset = (earfcn - b[1]) / 10.0;
            return new String[]{"B" + b[0] + (b[5] == 1 ? " TDD" : " FDD"),
                    num(b[3] + offset) + "/" + num(b[4] + offset) + " MHz"};
        }
        return null;
    }

    /** NR-ARFCN to MHz (3GPP TS 38.104 global raster), -1 if out of range. */
    public static double nrMhz(int n) {
        if (n < 0 || n > 3279165) return -1;
        if (n < 600000) return n * 0.005;
        if (n < 2016667) return 3000 + (n - 600000) * 0.015;
        return 24250.08 + (n - 2016667) * 0.06;
    }

    /** Candidate NR bands for a downlink frequency, e.g. "n78" or "n41/n7". Empty if unknown. */
    public static String nrBands(double mhz) {
        List<String> out = new ArrayList<>();
        for (Object[] b : NR) {
            double lo = (Double) b[1], hi = (Double) b[2];
            if (mhz >= lo && mhz <= hi) {
                String name = (String) b[0];
                // n77 contains n78; name the narrower band only.
                if (name.equals("n77") && out.contains("n78")) continue;
                out.add(name);
            }
        }
        StringBuilder s = new StringBuilder();
        for (String x : out) s.append(s.length() == 0 ? "" : "/").append(x);
        return s.toString();
    }

    public static String num(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.US, "%.1f", v);
    }

    /** LTE/NR RSRP level: 0 excellent … 4 very poor. */
    public static int rsrpLevel(int rsrp) {
        if (rsrp >= -80) return 0;
        if (rsrp >= -90) return 1;
        if (rsrp >= -100) return 2;
        if (rsrp >= -110) return 3;
        return 4;
    }

    /** Wi-Fi RSSI level: 0 excellent … 4 very poor. */
    public static int rssiLevel(int rssi) {
        if (rssi >= -50) return 0;
        if (rssi >= -60) return 1;
        if (rssi >= -70) return 2;
        if (rssi >= -80) return 3;
        return 4;
    }

    /** LTE getRssnr(): API 26–29 returns tenths of dB; API 30+ returns dB. NaN means unavailable. */
    public static double sinrDb(int raw, int sdkInt) {
        if (raw == Integer.MAX_VALUE || raw == Integer.MIN_VALUE) return Double.NaN;
        double db = sdkInt < 30 ? raw / 10.0 : raw;
        return db >= -20 && db <= 30 ? db : Double.NaN;
    }

    /** "46692" style operator code, or "" when MCC/MNC are missing. */
    public static String plmn(String mcc, String mnc) {
        if (mcc == null || mnc == null || mcc.isEmpty() || mnc.isEmpty()) return "";
        return mcc + mnc;
    }
}
