package app.wifianalyzer.ui;

import android.content.Context;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Analyzer;
import app.wifianalyzer.core.Downloader;
import app.wifianalyzer.core.Finding;
import app.wifianalyzer.core.Fmt;
import app.wifianalyzer.core.Security;
import app.wifianalyzer.data.Json;
import app.wifianalyzer.data.Store;
import java.util.List;
import org.json.JSONObject;

/** Turns language-free results (finding codes, error codes) into the phone's language. */
public final class Texts {
    private Texts() { }

    private static String ms(double v) { return Fmt.ms(v); }

    private static String pct(double v) { return Fmt.pct(v); }

    private static int n(double v) { return (int) Math.round(v); }

    public static String title(Context c, Finding f) {
        switch (f.code) {
            case NO_WIFI: return c.getString(R.string.f_no_wifi);
            case WEAK_SIGNAL: return c.getString(R.string.f_weak_signal);
            case ROUTER_UNSTABLE: return c.getString(R.string.f_router_unstable);
            case ROUTER_SLOW_PING: return c.getString(R.string.f_router_slow_ping);
            case NO_INTERNET_UNKNOWN: return c.getString(R.string.f_no_internet_unknown);
            case NO_INTERNET_ROUTER_BAD: return c.getString(R.string.f_no_internet);
            case NO_INTERNET_ISP: return c.getString(R.string.f_no_internet_isp);
            case EXT_SLOW: return c.getString(R.string.f_ext_slow);
            case BYPASSED: return c.getString(R.string.f_bypassed);
            case DNS_FAIL: return c.getString(R.string.f_dns_fail);
            case DNS_SLOW: return c.getString(R.string.f_dns_slow);
            case LINK_DROP: return c.getString(R.string.f_link_drop);
            case CROWDED: case CROWDED_TIME: return c.getString(R.string.f_crowded);
            case CAPTIVE: return c.getString(R.string.f_captive);
            case BAND_HINT: return c.getString(R.string.f_band_hint);
            case DOUBLE_NAT: return c.getString(R.string.f_double_nat);
            case NO_DATA: return c.getString(R.string.f_no_data);
            case EXT_PARTIAL: return c.getString(R.string.f_ext_partial);
            case HOT: case HOT_TIME: return c.getString(R.string.f_hot);
            case LOW_MEMORY: return c.getString(R.string.f_low_memory);
            case LOW_STORAGE: return c.getString(R.string.f_low_storage);
            case POWER_SAVE: case SAVING_TIME: return c.getString(R.string.f_power_save);
            case CPU_CAP: return c.getString(R.string.f_cpu_cap);
            case TOO_SHORT: return c.getString(R.string.f_too_short);
            case DROPPED: return c.getString(R.string.f_dropped);
            case WEAK_TIME: return c.getString(R.string.f_weak_time);
            case ROUTER_LEG: return c.getString(R.string.f_router_leg);
            case EXT_LOSS: return c.getString(R.string.f_ext_loss);
            case EXT_HIGH: return c.getString(R.string.f_ext_high);
            case BUFFERBLOAT: return c.getString(R.string.f_bufferbloat);
            case LOW_LINK: return c.getString(R.string.f_low_link);
            case SOURCE_LIMIT: return c.getString(R.string.f_source_limit);
            case NO_DOWNLOAD: return c.getString(R.string.f_no_download);
            case ROAMING_GAP: return c.getString(R.string.f_roaming_gap);
            default: return f.code.name();
        }
    }

    public static String detail(Context c, Finding f) {
        double a = f.arg(0), b = f.arg(1), d = f.arg(2);
        switch (f.code) {
            case NO_WIFI: return c.getString(R.string.d_no_wifi);
            case WEAK_SIGNAL: return c.getString(R.string.d_now_dbm, n(a));
            case ROUTER_UNSTABLE:
                if (f.arg(3) > 0) return c.getString(R.string.measure_tcp, ms(b), ms(d), pct(a));
                return b >= 0 ? c.getString(R.string.d_loss_latency_jitter, pct(a), ms(b), ms(d)) : c.getString(R.string.d_loss, pct(a));
            case ROUTER_SLOW_PING: return c.getString(R.string.d_router_slow_ping, pct(a), ms(b), ms(d));
            case NO_INTERNET_ISP: return c.getString(R.string.d_no_internet_isp);
            case NO_INTERNET_UNKNOWN: case NO_INTERNET_ROUTER_BAD: return c.getString(R.string.d_no_internet);
            case EXT_SLOW:
                if (f.arg(3) > 0) return c.getString(R.string.measure_tcp, ms(b), ms(d), pct(a));
                return (a >= 0 ? c.getString(R.string.d_loss, pct(a)) + c.getString(R.string.comma) : "")
                        + c.getString(R.string.d_latency, ms(b));
            case BYPASSED: return c.getString(R.string.d_bypassed);
            case DNS_FAIL: return c.getString(R.string.d_dns_fail);
            case DNS_SLOW: return c.getString(R.string.d_average, ms(a));
            case LINK_DROP: return c.getString(R.string.d_link_drop, n(a), n(b));
            case CROWDED: return c.getString(R.string.d_crowded, n(a));
            case CAPTIVE: return c.getString(R.string.d_captive);
            case BAND_HINT: return c.getString(R.string.d_band_hint, n(a));
            case DOUBLE_NAT: return c.getString(R.string.d_double_nat);
            case CROWDED_TIME: return c.getString(R.string.d_crowded_time, n(a));
            case HOT:
                return (a >= 0 ? c.getString(R.string.d_battery, Fmt.one(a)) : "")
                        + (b >= 2 ? (a >= 0 ? c.getString(R.string.comma) : "") + c.getString(R.string.d_thermal, n(b)) : "");
            case HOT_TIME: return c.getString(R.string.d_hot_time);
            case LOW_MEMORY: return c.getString(R.string.d_free, pct(a));
            case LOW_STORAGE: return c.getString(R.string.d_free_gb, Fmt.one(a));
            case POWER_SAVE: return c.getString(R.string.d_power_save);
            case SAVING_TIME: return c.getString(R.string.d_saving_time);
            case CPU_CAP: return c.getString(R.string.d_cpu_cap, pct(a));
            case TOO_SHORT: return c.getString(R.string.d_too_short, n(a));
            case DROPPED: return c.getString(R.string.d_dropped, n(a), n(b));
            case WEAK_TIME: return c.getString(R.string.d_weak_time, pct(a));
            case ROUTER_LEG: return c.getString(R.string.d_router_leg, pct(a), ms(b), ms(d));
            case EXT_LOSS: return c.getString(R.string.d_loss, pct(a));
            case EXT_HIGH: return c.getString(R.string.d_ext_high, ms(a));
            case BUFFERBLOAT: return c.getString(R.string.d_bufferbloat, ms(a), ms(b));
            case LOW_LINK: return c.getString(R.string.d_mbps, n(a));
            case SOURCE_LIMIT: return c.getString(R.string.d_source_limit, Fmt.rate(a));
            case NO_DOWNLOAD: return c.getString(R.string.d_no_download);
            case ROAMING_GAP: return c.getString(R.string.d_roaming_gap, n(a), Fmt.one(b));
            case NO_DATA:
                if (a == 3) return c.getString(R.string.observe_probe_coverage, n(b), n(d), n(f.arg(3)));
                return c.getString(a == 1 ? R.string.d_no_data_switch : a == 2 ? R.string.d_no_data_part : R.string.d_no_data,
                    n(b), n(d));
            case EXT_PARTIAL: return c.getString(R.string.d_ext_partial, n(a), n(b));
            default: return "";
        }
    }

    public static String advice(Context c, Finding f) {
        switch (f.code) {
            case NO_WIFI: return c.getString(R.string.a_no_wifi);
            case WEAK_SIGNAL: case WEAK_TIME: return c.getString(R.string.a_weak);
            case ROUTER_UNSTABLE: case ROUTER_LEG: return c.getString(R.string.a_router);
            case ROUTER_SLOW_PING: return c.getString(R.string.a_router_slow_ping);
            case NO_INTERNET_UNKNOWN: case NO_INTERNET_ROUTER_BAD: case NO_INTERNET_ISP: return c.getString(R.string.a_no_internet);
            case EXT_SLOW: return c.getString(R.string.a_ext_slow);
            case BYPASSED: return c.getString(R.string.a_bypassed);
            case DNS_FAIL: case DNS_SLOW: return c.getString(R.string.a_dns);
            case LINK_DROP: case LOW_LINK: return c.getString(R.string.a_link);
            case CROWDED: case CROWDED_TIME: return c.getString(R.string.a_crowded);
            case CAPTIVE: return c.getString(R.string.a_captive);
            case BAND_HINT: return c.getString(R.string.a_band_hint);
            case DOUBLE_NAT: return c.getString(R.string.a_double_nat);
            case HOT: case HOT_TIME: return c.getString(R.string.a_hot);
            case LOW_MEMORY: return c.getString(R.string.a_memory);
            case LOW_STORAGE: return c.getString(R.string.a_storage);
            case POWER_SAVE: case SAVING_TIME: return c.getString(R.string.a_power_save);
            case CPU_CAP: return c.getString(R.string.a_cpu);
            case TOO_SHORT: return c.getString(R.string.a_too_short);
            case DROPPED: return c.getString(R.string.a_dropped);
            case EXT_LOSS: return c.getString(R.string.a_ext_loss);
            case EXT_HIGH: return c.getString(R.string.a_ext_high);
            case BUFFERBLOAT: return c.getString(R.string.a_bufferbloat);
            case SOURCE_LIMIT: return c.getString(R.string.a_source_limit);
            case NO_DOWNLOAD: return c.getString(R.string.a_no_download);
            case ROAMING_GAP: return c.getString(R.string.a_roaming_gap);
            case NO_DATA: return c.getString(R.string.a_no_data);
            case EXT_PARTIAL: return c.getString(R.string.a_ext_partial);
            default: return "";
        }
    }

    /** Arguments as stored in the alert log. */
    public static String args(Finding f) {
        StringBuilder b = new StringBuilder();
        for (double d : f.args) b.append(b.length() == 0 ? "" : ",").append(d);
        return b.toString();
    }

    /** Text of a stored alert. */
    public static String alert(Context c, String code, String args, String legacyText) {
        if (legacyText != null && !legacyText.isEmpty()) return legacyText;
        try {
            String[] p = args == null || args.isEmpty() ? new String[0] : args.split(",");
            double[] v = new double[p.length];
            for (int i = 0; i < p.length; i++) v[i] = Double.parseDouble(p[i]);
            Finding f = new Finding(Finding.Code.valueOf(code), 0, true, v);
            return title(c, f) + app.wifianalyzer.data.Lang.fw(c, "（") + detail(c, f) + app.wifianalyzer.data.Lang.fw(c, "）");
        } catch (RuntimeException e) {
            return code;
        }
    }

    /** Full text block for a list of findings. */
    public static String findings(Context c, List<Finding> list) {
        StringBuilder b = new StringBuilder();
        for (Finding f : list)
            b.append("\n● ").append(title(c, f)).append('\n').append(detail(c, f)).append('\n')
                    .append(c.getString(R.string.advice_prefix)).append(advice(c, f)).append('\n');
        return b.toString();
    }

    /** Readable report for a stored in-use analysis. Old (2.x) reports were stored as text and are returned as is. */
    public static String observeReport(Context c, String summary) {
        JSONObject o = Json.parse(summary);
        if (o == null) return summary == null ? "" : summary;
        List<Finding> f = Json.findings(o.optJSONArray("findings"));
        boolean serious = !f.isEmpty() && f.get(0).serious();
        boolean incomplete = o.has("complete") && !o.optBoolean("complete");
        for (Finding x : f) if (x.code == Finding.Code.NO_DATA || x.code == Finding.Code.TOO_SHORT) incomplete = true;
        // Old summaries without coverage fields still cannot claim health when every probe is absent.
        if (!o.has("complete") && o.optDouble("gwIdle", -1) < 0 && o.optDouble("gwBusy", -1) < 0
                && o.optDouble("extIdle", -1) < 0 && o.optDouble("extBusy", -1) < 0 && !serious) incomplete = true;
        // Missing data prevents a clean bill of health, but must not hide an observed fault.
        StringBuilder b = new StringBuilder(serious ? c.getString(R.string.main_problem, title(c, f.get(0)))
                : incomplete ? c.getString(R.string.no_data_headline)
                : c.getString(R.string.no_problem));
        b.append('\n').append(findings(c, f));
        int samples = o.optInt("samples");
        b.append('\n').append(c.getString(R.string.observe_samples, o.optInt("seconds"), samples));
        if (samples < Analyzer.MIN_SAMPLES * 4) b.append(c.getString(R.string.low_confidence));
        double down = o.optDouble("downAvg", -1);
        b.append('\n').append(c.getString(R.string.observe_down, down < 0 ? c.getString(R.string.no_download_seen)
                : c.getString(R.string.avg_peak, Fmt.rate(down), Fmt.rate(o.optDouble("downPeak", 0)))));
        b.append('\n').append(c.getString(R.string.observe_router, o.optBoolean("routerAnswers")
                ? c.getString(R.string.idle_busy, ms(o.optDouble("gwIdle", -1)), ms(o.optDouble("gwBusy", -1)))
                : c.getString(R.string.router_silent)));
        b.append('\n').append(c.getString(R.string.observe_ext,
                c.getString(R.string.idle_busy, ms(o.optDouble("extIdle", -1)), ms(o.optDouble("extBusy", -1)))));
        if (o.optDouble("rssiMin", -127) > -127)
            b.append('\n').append(c.getString(R.string.observe_signal, n(o.optDouble("rssiMin")), n(o.optDouble("rssiMax"))));
        if (o.optInt("roams") > 0) b.append('\n').append(c.getString(R.string.observe_roams, o.optInt("roams")));
        return b.toString();
    }

    private static int validMarks(List<Store.WifiRow> rows) {
        int count = 0;
        for (Store.WifiRow row : rows) if (row.mark != null && row.rssi > -127) count++;
        return count;
    }

    /** Marks remain valid survey measurements when there are no valid continuous samples. */
    static String surveyNoSamples(Context c, List<Store.WifiRow> marks) {
        int count = validMarks(marks);
        return count > 0 ? c.getString(R.string.pdf_marks_only, count) : c.getString(R.string.pdf_no_samples);
    }

    /** Used only after checking the marks for weak signal; it makes no claim about unobserved time. */
    static String surveyAdviceNoSamples(Context c, List<Store.WifiRow> marks) {
        int count = validMarks(marks);
        return count > 0 ? c.getString(R.string.pdf_advice_marks_only, count) : c.getString(R.string.pdf_advice_no_data);
    }

    /** One line per router switch. A disconnected sample is shown as a minimum outage; otherwise only the sample spacing is known. */
    public static String roam(Context c, app.wifianalyzer.core.Roaming.Event e) {
        if (e.sawOffline && e.downMs == 0)
            return c.getString(R.string.roam_line_unknown, Fmt.time(e.time), e.from, e.to, e.rssiBefore, e.rssiAfter);
        return e.sawOffline
                ? c.getString(R.string.roam_line_down, Fmt.time(e.time), e.from, e.to, Fmt.one(e.downMs / 1000.0), e.rssiBefore, e.rssiAfter)
                : c.getString(R.string.roam_line_switch, Fmt.time(e.time), e.from, e.to, e.rssiBefore, e.rssiAfter);
    }

    public static String download(Context c, String code) {
        if (code == null) return "";
        if (code.startsWith(Downloader.STATUS)) return c.getString(R.string.dl_status, code.substring(Downloader.STATUS.length()));
        if (code.startsWith(Downloader.NETWORK)) return c.getString(R.string.dl_network, code.substring(Downloader.NETWORK.length()));
        if (code.startsWith(Downloader.INTERNAL)) return c.getString(R.string.dl_internal, code.substring(Downloader.INTERNAL.length()));
        switch (code) {
            case Downloader.CHANGED: return c.getString(R.string.dl_changed);
            case Downloader.BAD_REDIRECT: return c.getString(R.string.dl_bad_redirect);
            case Downloader.TOO_MANY_REDIRECTS: return c.getString(R.string.dl_redirects);
            case Downloader.WEB_PAGE: return c.getString(R.string.dl_web_page);
            case Downloader.NO_SPACE: return c.getString(R.string.dl_no_space);
            case Downloader.CANNOT_WRITE: return c.getString(R.string.dl_cannot_write);
            case Downloader.NO_RESUME: return c.getString(R.string.dl_no_resume);
            default: return code;
        }
    }

    public static String security(Context c, Security.Kind k) {
        switch (k) {
            case OPEN: return c.getString(R.string.sec_open);
            case OWE: return c.getString(R.string.sec_owe);
            case OWE_TRANSITION: return c.getString(R.string.sec_owe_transition);
            case WEP: return "WEP";
            case WPA: return "WPA";
            case WPA2: return "WPA2";
            case WPA2_WPA3: return "WPA2/WPA3";
            case WPA3: return "WPA3";
            case ENTERPRISE: return c.getString(R.string.sec_enterprise);
            default: return "?";
        }
    }

    public static String issue(Context c, Security.Issue i) {
        switch (i) {
            case OPEN: return c.getString(R.string.issue_open);
            case WEP: return c.getString(R.string.issue_wep);
            case LEGACY: return c.getString(R.string.issue_legacy);
            case WPS: return c.getString(R.string.issue_wps);
            case NO_WPA3: return c.getString(R.string.issue_no_wpa3);
            case OWE_TRANSITION: return c.getString(R.string.issue_owe_transition);
            default: return c.getString(R.string.issue_twin);
        }
    }

    public static String level(Context c, int level) {
        return c.getResources().getStringArray(R.array.levels)[Math.max(0, Math.min(4, level))];
    }

    /** Taiwan operator names when the SIM or network does not report one (codes after the 2023 mergers). */
    public static String operator(Context c, String name, String plmn) {
        if (name != null && !name.trim().isEmpty() && !name.matches("\\d+")) return name;
        if (plmn == null) return "-";
        switch (plmn) {
            case "46692": case "46611": return c.getString(R.string.op_cht);
            case "46697": return c.getString(R.string.op_twm);
            case "46689": return c.getString(R.string.op_twm_tstar);
            case "46601": return c.getString(R.string.op_fet);
            case "46605": return c.getString(R.string.op_fet_aptg);
            default: return plmn.isEmpty() ? "-" : plmn;
        }
    }

    public static String network(Context c, int type, Boolean nsa) {
        switch (type) {
            case 20: return c.getString(R.string.net_nr_sa);
            case 13: return Boolean.TRUE.equals(nsa) ? c.getString(R.string.net_nr_nsa) : "LTE";
            case 3: case 8: case 9: case 10: case 15: return "3G";
            case 1: case 2: case 16: return "2G";
            case 0: return c.getString(R.string.unknown);
            default: return "#" + type;
        }
    }

    /** Title and explanation of a wired / Wi-Fi comparison verdict. */
    public static String verdict(Context c, app.wifianalyzer.core.Compare.Verdict v) {
        switch (v) {
            case BOTH_DOWN: return c.getString(R.string.v_both_down);
            case WIRED_DOWN: return c.getString(R.string.v_wired_down);
            case WIFI_DOWN: return c.getString(R.string.v_wifi_down);
            case WIFI_SLOWER: return c.getString(R.string.v_wifi_slower);
            case WIFI_LAGGY: return c.getString(R.string.v_wifi_laggy);
            case WIRED_SLOWER: return c.getString(R.string.v_wired_slower);
            case WIRED_100M: return c.getString(R.string.v_wired_100m);
            case LINE_SLOW: return c.getString(R.string.v_line_slow);
            case LINE_LAGGY: return c.getString(R.string.v_line_laggy);
            case BLOAT: return c.getString(R.string.v_bloat);
            case INCOMPLETE: return c.getString(R.string.v_incomplete);
            default: return c.getString(R.string.v_both_good);
        }
    }
}
