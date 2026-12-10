package app.wifianalyzer.net;

import android.net.Network;
import app.wifianalyzer.core.Dns;
import app.wifianalyzer.core.Mtu;
import app.wifianalyzer.core.Ping;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Blocking network checks; call from background threads. */
public final class NetTools {
    private NetTools() { }

    /** Runs a command and returns its combined output, or null if it cannot run. */
    static String run(String... cmd) {
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            StringBuilder b = new StringBuilder();
            byte[] buf = new byte[2048];
            InputStream in = p.getInputStream();
            for (int n; (n = in.read(buf)) > 0; ) b.append(new String(buf, 0, n, StandardCharsets.UTF_8));
            p.waitFor();
            return b.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (p != null) p.destroy();
        }
    }

    /** {loss %, average ms, jitter ms}; average and jitter are -1 when nothing replied. Null if ping cannot run. */
    public static double[] probe(String host, int count) {
        return Ping.summary(run("/system/bin/ping", "-c", String.valueOf(count), "-i", "0.2", "-W", "2",
                "-w", String.valueOf(count / 4 + 4), host));
    }

    /** TCP connect time in ms, -1 on failure; refused connections count as answered when refusedOk. */
    public static long tcp(Network over, String host, int port, int timeoutMs, boolean refusedOk) {
        Socket s = new Socket();
        long t = System.nanoTime();
        try {
            if (over != null) over.bindSocket(s);
            s.connect(new InetSocketAddress(address(over, host), port), timeoutMs);
            return (System.nanoTime() - t) / 1_000_000;
        } catch (ConnectException e) {
            return refusedOk && String.valueOf(e.getMessage()).contains("ECONNREFUSED") ? (System.nanoTime() - t) / 1_000_000 : -1;
        } catch (Exception e) {
            return -1;
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    /** Socket binding does not bind hostname resolution: use the same network for both. */
    private static InetAddress address(Network over, String host) throws UnknownHostException {
        return over == null ? InetAddress.getByName(host) : over.getByName(host);
    }

    public static final class TcpResult {
        public final double[] values;
        public final int attempted;

        TcpResult(double[] values, int attempted) {
            this.values = values;
            this.attempted = attempted;
        }
    }

    interface TcpAttempt { long run(); }

    /** {loss %, average ms, jitter ms} from several TCP connections, or {100, -1, -1}. */
    public static double[] tcpSeries(Network over, String host, int port, int count) {
        return tcpMeasurements(over, host, port, count).values;
    }

    /** Includes the actual attempt count, which may be shorter when the host never replies. */
    public static TcpResult tcpMeasurements(Network over, String host, int port, int count) {
        return tcpMeasurements(count, () -> tcp(over, host, port, 2000, true));
    }

    static TcpResult tcpMeasurements(int count, TcpAttempt attempt) {
        List<Long> times = new ArrayList<>();
        int tried = 0;
        while (!Thread.currentThread().isInterrupted() && tried < count && !(tried >= 3 && times.isEmpty())) {
            tried++;
            long ms = attempt.run();
            if (ms >= 0) times.add(ms);
        }
        double loss = tried == 0 ? 100 : (tried - times.size()) * 100.0 / tried;
        if (times.isEmpty()) return new TcpResult(new double[]{loss, -1, -1}, tried);
        double sum = 0, dev = 0;
        for (long t : times) sum += t;
        double avg = sum / times.size();
        for (long t : times) dev += Math.abs(t - avg);
        return new TcpResult(new double[]{loss, avg, dev / times.size()}, tried);
    }

    /** True if the host answers ICMP, or accepts/refuses a common TCP port. */
    public static boolean alive(String ip) {
        String out = run("/system/bin/ping", "-c", "1", "-W", "1", ip);
        double[] s = Ping.summary(out);
        if (s != null && s[0] < 100) return true;
        for (int port : new int[]{80, 443, 445, 62078, 7000, 8008, 554}) if (tcp(null, ip, port, 250, true) >= 0) return true;
        return false;
    }

    public static String name(String ip) {
        try {
            String n = InetAddress.getByName(ip).getCanonicalHostName();
            return n.equals(ip) ? "" : n;
        } catch (Exception e) {
            return "";
        }
    }

    public interface Hop { void hop(int ttl, String address, String ms); }

    /** Traceroute with TTL-limited pings. Stops at the destination, after 30 hops or when cancelled. */
    public static boolean traceroute(String host, Hop out, java.util.concurrent.atomic.AtomicBoolean cancel) {
        String target;
        try {
            target = InetAddress.getByName(host).getHostAddress();
        } catch (Exception e) {
            return false;
        }
        for (int ttl = 1; ttl <= 30 && !cancel.get(); ttl++) {
            String raw = run("/system/bin/ping", "-c", "1", "-W", "1", "-t", String.valueOf(ttl), target);
            if (raw == null) return false;
            String[] h = Ping.hop(raw);
            out.hop(ttl, h[0], h[1]);
            if (h[0].equals(target)) return true;
        }
        return true;
    }

    /** Largest IPv4 packet that passes without fragmentation (payload + 28), or -1 if ping cannot test it. */
    public static int mtu(String host) {
        String probe = run("/system/bin/ping", "-c", "1", "-W", "2", "-M", "do", "-s", String.valueOf(Mtu.LOW), host);
        if (probe != null && (probe.contains("invalid") || probe.contains("usage"))) return -1;
        return Mtu.search(size -> Mtu.classify(run("/system/bin/ping", "-c", "1", "-W", "2", "-M", "do", "-s",
                String.valueOf(size), host)));
    }

    /** {ms, response code, answers} for an A query to a DNS server; ms is -1 on timeout. */
    public static long[] dns(Network over, String server, String host) {
        int id = new Random().nextInt(65536);
        byte[] q = Dns.query(id, host);
        try (DatagramSocket s = new DatagramSocket()) {
            if (over != null) over.bindSocket(s);
            s.setSoTimeout(3000);
            long t = System.nanoTime();
            s.send(new DatagramPacket(q, q.length, address(over, server), 53));
            byte[] buf = new byte[1500];
            while (true) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                s.receive(p);
                int[] r = Dns.reply(buf, p.getLength(), id);
                if (r != null) return new long[]{(System.nanoTime() - t) / 1_000_000, r[0], r[1]};
            }
        } catch (Exception e) {
            return new long[]{-1, -1, 0};
        }
    }
}
