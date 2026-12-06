package app.wifianalyzer.core;

/** IPv4 address classes used to spot a second router or carrier-grade NAT on the way out. */
public final class Addr {
    private Addr() { }

    public static final int PUBLIC = 0, PRIVATE = 1, CGNAT = 2, OTHER = 3;

    public static int kind(String ip) {
        if (ip == null) return OTHER;
        String[] p = ip.trim().split("\\.");
        if (p.length != 4) return OTHER;
        int a, b;
        try {
            a = Integer.parseInt(p[0]);
            b = Integer.parseInt(p[1]);
        } catch (NumberFormatException e) {
            return OTHER;
        }
        if (a == 10 || a == 192 && b == 168 || a == 172 && b >= 16 && b <= 31) return PRIVATE;
        if (a == 100 && b >= 64 && b <= 127) return CGNAT;
        if (a == 127 || a == 0 || a >= 224 || a == 169 && b == 254) return OTHER;
        return PUBLIC;
    }
}
