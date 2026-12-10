package app.wifianalyzer.net;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellIdentityWcdma;
import android.telephony.CellInfo;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoWcdma;
import android.telephony.CellSignalStrength;
import android.telephony.CellSignalStrengthLte;
import android.telephony.CellSignalStrengthNr;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;
import app.wifianalyzer.core.CellMath;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/** Reads one SIM slot's serving cell, signal and neighbours. Needs phone and precise location permission. */
public final class CellReader {
    private CellReader() { }

    public static final class Neighbour {
        public String type;
        public Integer pci, channel, dbm;
    }

    public static final class Snapshot {
        public long time = System.currentTimeMillis();
        /** null = fine; otherwise a reason code: no_permission, no_sim, failed */
        public String problem;
        public String simOperator = "", netOperator = "", plmn = "";
        public int dataType;
        /** 5G NR attached to an LTE cell (non-standalone), from the display info; null if unknown. */
        public Boolean nrNsa;
        public String type = "";
        public Integer pci, area, channel, bandwidthMhz, rsrp, rsrq, rssi, dbm;
        public Double sinr;
        public String cellId = "", band = "", freq = "";
        /** freq holds only the downlink (NR), not "downlink/uplink" (LTE). */
        public boolean freqDownOnly;
        public int level = -1;
        public long ageMs = -1;
        public final List<Neighbour> neighbours = new ArrayList<>();
        public double lat = Double.NaN, lon = Double.NaN;
        public long locationAgeMs = -1;
    }

    public interface Callback { void done(Snapshot s); }

    /** Last override network type per slot, from the display-info listener. */
    private static final int[] override = {-1, -1};
    private static final Object[] watchers = new Object[2];

    public static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private static Integer v(int x) { return x == Integer.MAX_VALUE || x == Integer.MIN_VALUE ? null : x; }

    /** Keep unavailable LTE measurements null in the snapshot, so neither the screen nor storage invents a value. */
    static Double lteSinrDb(int raw, int sdkInt) {
        double db = CellMath.sinrDb(raw, sdkInt);
        return Double.isNaN(db) ? null : db;
    }

    @SuppressLint("MissingPermission")
    private static TelephonyManager forSlot(Context c, int slot, Snapshot s) {
        TelephonyManager tm = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
        SubscriptionManager sm = c.getSystemService(SubscriptionManager.class);
        SubscriptionInfo sub = sm == null ? null : sm.getActiveSubscriptionInfoForSimSlotIndex(slot);
        if (sub == null) { s.problem = "no_sim"; return null; }
        tm = tm.createForSubscriptionId(sub.getSubscriptionId());
        String sim = tm.getSimOperatorName();
        s.simOperator = sim != null && !sim.trim().isEmpty() ? sim
                : sub.getCarrierName() == null ? "" : sub.getCarrierName().toString();
        String net = tm.getNetworkOperatorName();
        s.netOperator = net != null && !net.trim().isEmpty() ? net
                : sub.getDisplayName() == null ? "" : sub.getDisplayName().toString();
        s.plmn = tm.getNetworkOperator() == null ? "" : tm.getNetworkOperator();
        if (s.simOperator.isEmpty()) s.simOperator = tm.getSimOperator() == null ? "" : tm.getSimOperator();
        return tm;
    }

    /** Reads the slot; the callback runs on the main thread. On Android 10+ a fresh modem reading is requested. */
    @SuppressLint("MissingPermission")
    public static void read(Context ctx, int slot, Callback cb) {
        final Context c = ctx.getApplicationContext();
        final Snapshot s = new Snapshot();
        final Handler main = new Handler(Looper.getMainLooper());
        if (!permitted(c)) {
            s.problem = "no_permission";
            main.post(() -> cb.done(s));
            return;
        }
        final TelephonyManager tm;
        try {
            tm = forSlot(c, slot, s);
        } catch (SecurityException e) {
            s.problem = "no_permission";
            main.post(() -> cb.done(s));
            return;
        }
        if (tm == null) {
            main.post(() -> cb.done(s));
            return;
        }
        if (Build.VERSION.SDK_INT >= 29) {
            Executor exec = main::post;
            try {
                tm.requestCellInfoUpdate(exec, new TelephonyManager.CellInfoCallback() {
                    @Override public void onCellInfo(List<CellInfo> cells) { finish(c, tm, slot, s, cells, cb); }

                    @Override public void onError(int code, Throwable detail) { finish(c, tm, slot, s, cached(tm), cb); }
                });
                return;
            } catch (RuntimeException e) {
                // fall through to the cached list
            }
        }
        finish(c, tm, slot, s, cached(tm), cb);
    }

    @SuppressLint("MissingPermission")
    private static List<CellInfo> cached(TelephonyManager tm) {
        try {
            List<CellInfo> l = tm.getAllCellInfo();
            return l == null ? new ArrayList<>() : l;
        } catch (SecurityException e) {
            return new ArrayList<>();
        }
    }

    @SuppressLint("MissingPermission")
    private static void finish(Context c, TelephonyManager tm, int slot, Snapshot s, List<CellInfo> cells, Callback cb) {
        try {
            s.dataType = tm.getDataNetworkType();
            int o = override[slot];
            if (o >= 0) s.nrNsa = o == 3 || o == 4 || o == 5;
            CellInfo serving = null;
            for (CellInfo ci : cells) {
                if (ci.isRegistered()) {
                    if (serving == null && (s.plmn.isEmpty() || matchesOperator(ci, s.plmn))) serving = ci;
                    continue;
                }
                Neighbour n = new Neighbour();
                fill(ci, null, n);
                if (n.type != null) s.neighbours.add(n);
            }
            if (serving != null) fill(serving, s, null);
            signal(tm, s);
            location(c, s);
        } catch (RuntimeException e) {
            s.problem = "failed";
        }
        new Handler(Looper.getMainLooper()).post(() -> cb.done(s));
    }

    @SuppressWarnings("deprecation")
    private static boolean matchesOperator(CellInfo ci, String operator) {
        if (ci instanceof CellInfoLte) {
            CellIdentityLte id = ((CellInfoLte) ci).getCellIdentity();
            return Build.VERSION.SDK_INT >= 28
                    ? operator.equals(CellMath.plmn(id.getMccString(), id.getMncString()))
                    : legacyPlmnMatches(operator, id.getMcc(), id.getMnc());
        }
        if (Build.VERSION.SDK_INT >= 29 && ci instanceof CellInfoNr) {
            CellIdentityNr id = (CellIdentityNr) ((CellInfoNr) ci).getCellIdentity();
            return operator.equals(CellMath.plmn(id.getMccString(), id.getMncString()));
        }
        if (ci instanceof CellInfoWcdma) {
            CellIdentityWcdma id = ((CellInfoWcdma) ci).getCellIdentity();
            return Build.VERSION.SDK_INT >= 28
                    ? operator.equals(CellMath.plmn(id.getMccString(), id.getMncString()))
                    : legacyPlmnMatches(operator, id.getMcc(), id.getMnc());
        }
        if (ci instanceof CellInfoGsm) {
            CellIdentityGsm id = ((CellInfoGsm) ci).getCellIdentity();
            return Build.VERSION.SDK_INT >= 28
                    ? operator.equals(CellMath.plmn(id.getMccString(), id.getMncString()))
                    : legacyPlmnMatches(operator, id.getMcc(), id.getMnc());
        }
        return false;
    }

    /** Android 8 exposes numeric MCC/MNC only. Compare their parts without guessing the MNC's width. */
    static boolean legacyPlmnMatches(String operator, int mcc, int mnc) {
        if (operator == null || (operator.length() != 5 && operator.length() != 6)
                || mcc < 0 || mcc > 999 || mnc < 0 || mnc > 999) return false;
        for (int i = 0; i < operator.length(); i++)
            if (operator.charAt(i) < '0' || operator.charAt(i) > '9') return false;
        return Integer.parseInt(operator.substring(0, 3)) == mcc
                && Integer.parseInt(operator.substring(3)) == mnc;
    }

    /** Fills either the serving-cell snapshot or a neighbour entry. */
    private static void fill(CellInfo ci, Snapshot s, Neighbour n) {
        String type = null;
        Integer pci = null, area = null, channel = null, dbm = null;
        if (ci instanceof CellInfoLte) {
            type = "LTE";
            CellIdentityLte id = ((CellInfoLte) ci).getCellIdentity();
            CellSignalStrengthLte ss = ((CellInfoLte) ci).getCellSignalStrength();
            pci = v(id.getPci());
            area = v(id.getTac());
            channel = v(id.getEarfcn());
            dbm = v(ss.getDbm());
            if (s != null) {
                Integer ci2 = v(id.getCi());
                if (ci2 != null) s.cellId = ci2 + " (eNB " + (ci2 >> 8) + "-" + (ci2 & 255) + ")";
                if (Build.VERSION.SDK_INT >= 28) {
                    Integer bw = v(id.getBandwidth());
                    if (bw != null) s.bandwidthMhz = bw / 1000;
                }
                s.rsrp = v(ss.getRsrp());
                s.rsrq = v(ss.getRsrq());
                s.sinr = lteSinrDb(ss.getRssnr(), Build.VERSION.SDK_INT);
                if (Build.VERSION.SDK_INT >= 29) s.rssi = v(ss.getRssi());
                if (channel != null) {
                    String[] b = CellMath.lte(channel);
                    if (b != null) { s.band = b[0]; s.freq = b[1]; }
                }
                if (Build.VERSION.SDK_INT >= 30 && id.getBands().length > 0) s.band = "B" + id.getBands()[0]
                        + (s.band.contains("TDD") ? " TDD" : s.band.contains("FDD") ? " FDD" : "");
            }
        } else if (Build.VERSION.SDK_INT >= 29 && ci instanceof CellInfoNr) {
            type = "NR";
            CellIdentityNr id = (CellIdentityNr) ((CellInfoNr) ci).getCellIdentity();
            CellSignalStrengthNr ss = (CellSignalStrengthNr) ((CellInfoNr) ci).getCellSignalStrength();
            pci = v(id.getPci());
            area = v(id.getTac());
            channel = v(id.getNrarfcn());
            dbm = v(ss.getDbm());
            if (s != null) {
                long nci = id.getNci();
                if (nci != Long.MAX_VALUE) s.cellId = String.valueOf(nci);
                s.rsrp = v(ss.getSsRsrp());
                s.rsrq = v(ss.getSsRsrq());
                Integer snr = v(ss.getSsSinr());
                if (snr != null) s.sinr = (double) snr;
                if (channel != null) {
                    double mhz = CellMath.nrMhz(channel);
                    if (mhz > 0) { s.freq = CellMath.num(mhz) + " MHz"; s.band = CellMath.nrBands(mhz); s.freqDownOnly = true; }
                }
                if (Build.VERSION.SDK_INT >= 30 && id.getBands().length > 0) s.band = "n" + id.getBands()[0];
            }
        } else if (ci instanceof CellInfoWcdma) {
            type = "WCDMA";
            CellIdentityWcdma id = ((CellInfoWcdma) ci).getCellIdentity();
            pci = v(id.getPsc());
            area = v(id.getLac());
            channel = v(id.getUarfcn());
            dbm = v(((CellInfoWcdma) ci).getCellSignalStrength().getDbm());
            if (s != null && v(id.getCid()) != null) s.cellId = String.valueOf(id.getCid());
        } else if (ci instanceof CellInfoGsm) {
            type = "GSM";
            CellIdentityGsm id = ((CellInfoGsm) ci).getCellIdentity();
            area = v(id.getLac());
            channel = v(id.getArfcn());
            dbm = v(((CellInfoGsm) ci).getCellSignalStrength().getDbm());
            if (s != null && v(id.getCid()) != null) s.cellId = String.valueOf(id.getCid());
        }
        if (n != null) {
            n.type = type;
            n.pci = pci;
            n.channel = channel;
            n.dbm = dbm;
            return;
        }
        if (s == null || type == null) return;
        s.type = type;
        s.pci = pci;
        s.area = area;
        s.channel = channel;
        s.dbm = dbm;
        if (Build.VERSION.SDK_INT >= 30) {
            s.ageMs = Math.max(0, SystemClock.elapsedRealtime() - ci.getTimestampMillis());
        } else {
            @SuppressWarnings("deprecation") long ts = ci.getTimeStamp();
            s.ageMs = Math.max(0, (SystemClock.elapsedRealtimeNanos() - ts) / 1_000_000);
        }
    }

    /** Per-SIM signal strength (Android 10+) is fresher than the cell list's copy. */
    private static void signal(TelephonyManager tm, Snapshot s) {
        if (Build.VERSION.SDK_INT < 29) return;
        SignalStrength all = tm.getSignalStrength();
        if (all == null) return;
        s.level = all.getLevel();
        for (CellSignalStrength x : all.getCellSignalStrengths()) {
            if (x instanceof CellSignalStrengthNr && (s.type.equals("NR") || s.rsrp == null)) {
                CellSignalStrengthNr nr = (CellSignalStrengthNr) x;
                if (v(nr.getSsRsrp()) != null) {
                    s.rsrp = v(nr.getSsRsrp());
                    s.rsrq = v(nr.getSsRsrq());
                    Integer snr = v(nr.getSsSinr());
                    if (snr != null) s.sinr = (double) snr;
                }
            } else if (x instanceof CellSignalStrengthLte && s.type.equals("LTE")) {
                CellSignalStrengthLte lte = (CellSignalStrengthLte) x;
                if (v(lte.getRsrp()) != null) {
                    s.rsrp = v(lte.getRsrp());
                    s.rsrq = v(lte.getRsrq());
                    s.sinr = lteSinrDb(lte.getRssnr(), Build.VERSION.SDK_INT);
                    s.rssi = v(lte.getRssi());
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private static void location(Context c, Snapshot s) {
        LocationManager l = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (l == null) return;
        Location best = null;
        for (String p : l.getProviders(true)) {
            Location x = l.getLastKnownLocation(p);
            if (x != null && (best == null || x.getTime() > best.getTime())) best = x;
        }
        if (best == null) return;
        s.lat = best.getLatitude();
        s.lon = best.getLongitude();
        s.locationAgeMs = Math.max(0, System.currentTimeMillis() - best.getTime());
    }

    /** Starts listening for the 5G (NSA) indicator of a slot; Android 12+ only. */
    @SuppressLint("MissingPermission")
    public static void watch(Context ctx, int slot) {
        if (Build.VERSION.SDK_INT < 31 || watchers[slot] != null || !permitted(ctx)) return;
        Context c = ctx.getApplicationContext();
        Snapshot tmp = new Snapshot();
        TelephonyManager tm;
        try {
            tm = forSlot(c, slot, tmp);
        } catch (SecurityException e) {
            return;
        }
        if (tm == null) return;
        Display d = new Display(slot);
        try {
            tm.registerTelephonyCallback(c.getMainExecutor(), d);
            watchers[slot] = new Object[]{tm, d};
        } catch (RuntimeException ignored) {
        }
    }

    public static void unwatch(int slot) {
        if (Build.VERSION.SDK_INT < 31 || watchers[slot] == null) return;
        Object[] w = (Object[]) watchers[slot];
        try {
            ((TelephonyManager) w[0]).unregisterTelephonyCallback((TelephonyCallback) w[1]);
        } catch (RuntimeException ignored) {
        }
        watchers[slot] = null;
    }

    @android.annotation.TargetApi(31)
    private static final class Display extends TelephonyCallback implements TelephonyCallback.DisplayInfoListener {
        private final int slot;

        Display(int slot) { this.slot = slot; }

        @Override public void onDisplayInfoChanged(TelephonyDisplayInfo info) { override[slot] = info.getOverrideNetworkType(); }
    }
}
