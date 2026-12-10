package app.wifianalyzer.core;

/**
 * One diagnosis result. Text is resolved by the UI from {@link #code} and {@link #args},
 * so the logic stays free of Android and of any language.
 */
public final class Finding implements Comparable<Finding> {
    public enum Code {
        // live diagnosis: network
        NO_WIFI, WEAK_SIGNAL, ROUTER_UNSTABLE, ROUTER_SLOW_PING, NO_INTERNET_UNKNOWN, NO_INTERNET_ROUTER_BAD,
        NO_INTERNET_ISP, EXT_SLOW, BYPASSED, DNS_FAIL, DNS_SLOW, LINK_DROP, CROWDED, CAPTIVE, BAND_HINT, DOUBLE_NAT,
        /** Nothing could be measured, or the network changed during the test: no verdict is given. */
        NO_DATA,
        /** Some test targets answered and some did not. */
        EXT_PARTIAL,
        // live diagnosis: phone
        HOT, LOW_MEMORY, LOW_STORAGE, POWER_SAVE, CPU_CAP,
        // analysis of samples taken during normal use
        TOO_SHORT, DROPPED, WEAK_TIME, ROUTER_LEG, EXT_LOSS, EXT_HIGH, BUFFERBLOAT, LOW_LINK, SOURCE_LIMIT,
        CROWDED_TIME, HOT_TIME, SAVING_TIME, NO_DOWNLOAD, ROAMING_GAP
    }

    /** 60 and above is a real cause of lag; lower is only a hint. */
    public static final int SERIOUS = 60;

    public final Code code;
    public final int score;
    public final boolean network;
    /** Numbers for the text; negative means "not measured". */
    public final double[] args;

    public Finding(Code code, int score, boolean network, double... args) {
        this.code = code;
        this.score = score;
        this.network = network;
        this.args = args == null ? new double[0] : args;
    }

    public boolean serious() { return score >= SERIOUS; }

    public double arg(int i) { return i < args.length ? args[i] : -1; }

    @Override public int compareTo(Finding o) { return o.score - score; }

    @Override public String toString() { return code + "(" + score + ")"; }
}
