package app.wifianalyzer.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Minimal DNS over UDP (RFC 1035): builds an A query and reads the reply header,
 * so resolvers can be compared directly instead of through the system cache.
 */
public final class Dns {
    private Dns() { }

    public static byte[] query(int id, String host) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(id >> 8); b.write(id);
        b.write(0x01); b.write(0x00);          // recursion desired
        b.write(0); b.write(1);                // one question
        for (int i = 0; i < 6; i++) b.write(0);
        for (String label : host.split("\\.")) {
            byte[] l = label.getBytes(StandardCharsets.US_ASCII);
            b.write(l.length);
            b.write(l, 0, l.length);
        }
        b.write(0);
        b.write(0); b.write(1);                // type A
        b.write(0); b.write(1);                // class IN
        return b.toByteArray();
    }

    /** {response code, answer count} if this is the reply to id, else null. */
    public static int[] reply(byte[] p, int length, int id) {
        if (length < 12) return null;
        int rid = ((p[0] & 0xff) << 8) | (p[1] & 0xff);
        boolean response = (p[2] & 0x80) != 0;
        if (rid != id || !response) return null;
        int rcode = p[3] & 0x0f;
        int answers = ((p[6] & 0xff) << 8) | (p[7] & 0xff);
        return new int[]{rcode, answers};
    }
}
