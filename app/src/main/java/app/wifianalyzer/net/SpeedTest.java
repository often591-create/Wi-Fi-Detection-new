package app.wifianalyzer.net;

import android.net.Network;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Active throughput test against an HTTP speed server (Cloudflare's by default: GET /__down?bytes=N,
 * POST /__up). Uses several connections like browsers do, and measures latency while the line is busy.
 */
public final class SpeedTest {
    private SpeedTest() { }

    public static final int STREAMS = 4;
    public static final long DOWN_MS = 10_000, UP_MS = 8_000, WARMUP_MS = 1_500;

    public interface Listener { void progress(int phase, double mbps, double fraction); }

    public static final int PHASE_LATENCY = 0, PHASE_DOWN = 1, PHASE_UP = 2;

    public static final class Result {
        public double idleMs = -1, downMbps = -1, upMbps = -1, downLoadedMs = -1, upLoadedMs = -1;
        public long bytes;
        public String error;
    }

    /** One validated base URL for both HTTP traffic and TCP latency measurements. */
    static final class Endpoint {
        final URL base;
        final String host;
        final int port;

        Endpoint(String server) throws MalformedURLException {
            URL url = new URL(server);
            if (!("http".equalsIgnoreCase(url.getProtocol()) || "https".equalsIgnoreCase(url.getProtocol()))
                    || url.getHost().isEmpty())
                throw new MalformedURLException("Expected an HTTP(S) base URL");
            host = url.getHost();
            port = url.getPort() < 0 ? url.getDefaultPort() : url.getPort();
            if (port < 1 || port > 65535) throw new MalformedURLException("Invalid server port");
            base = url;
        }

        URL transfer(boolean upload) throws MalformedURLException {
            String path = base.getPath(), query = base.getQuery();
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            if (!upload) query = "bytes=50000000" + (query == null || query.isEmpty() ? "" : "&" + query);
            return new URL(base, path + (upload ? "/__up" : "/__down") + (query == null ? "" : "?" + query));
        }
    }

    public static Result run(String server, Network over, Listener l, AtomicBoolean cancel) {
        Result r = new Result();
        if (cancel.get()) return r;
        Endpoint endpoint;
        try {
            endpoint = new Endpoint(server);
        } catch (Exception e) {
            r.error = "bad_server";
            return r;
        }
        l.progress(PHASE_LATENCY, 0, 0);
        r.idleMs = latency(5, cancel, () -> NetTools.tcp(over, endpoint.host, endpoint.port, 3000, false));
        if (cancel.get()) return r;
        if (r.idleMs < 0) {
            r.error = "unreachable";
            return r;
        }
        if (cancel.get()) return r;
        double[] down = transfer(endpoint, over, false, l, cancel);
        r.downMbps = down[0];
        r.downLoadedMs = down[1];
        r.bytes += (long) down[2];
        if (cancel.get()) return r;
        double[] up = transfer(endpoint, over, true, l, cancel);
        r.upMbps = up[0];
        r.upLoadedMs = up[1];
        r.bytes += (long) up[2];
        return r;
    }

    /** Median TCP handshake time to the server, a close stand-in for round-trip time. */
    interface Handshake { long measure(); }

    static double latency(int count, AtomicBoolean cancel, Handshake handshake) {
        List<Long> t = new ArrayList<>();
        for (int i = 0; i < count && !cancel.get(); i++) {
            long ms = handshake.measure();
            if (ms >= 0) t.add(ms);
        }
        if (t.isEmpty()) return -1;
        Collections.sort(t);
        return t.get(t.size() / 2);
    }

    /** {Mbps, median loaded latency ms, bytes moved}. */
    private static double[] transfer(Endpoint endpoint, Network over, boolean upload, Listener l, AtomicBoolean cancel) {
        final AtomicLong bytes = new AtomicLong();
        final long duration = upload ? UP_MS : DOWN_MS;
        final long start = System.nanoTime();
        final AtomicBoolean done = new AtomicBoolean();
        // Connections in use right now, so cancelling or finishing cuts blocked reads and writes at once.
        final java.util.Set<HttpURLConnection> open = java.util.concurrent.ConcurrentHashMap.newKeySet();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < STREAMS; i++) {
            Thread t = new Thread(() -> {
                byte[] buf = new byte[1 << 16];
                while (!done.get() && !cancel.get()) {
                    HttpURLConnection c = null;
                    try {
                        URL u = endpoint.transfer(upload);
                        c = (HttpURLConnection) (over == null ? u.openConnection() : over.openConnection(u));
                        open.add(c);
                        if (done.get() || cancel.get()) break;
                        c.setConnectTimeout(5000);
                        c.setReadTimeout(8000);
                        if (upload) {
                            int size = 8 << 20;
                            c.setDoOutput(true);
                            c.setRequestMethod("POST");
                            c.setFixedLengthStreamingMode(size);
                            c.setRequestProperty("Content-Type", "application/octet-stream");
                            try (OutputStream out = c.getOutputStream()) {
                                for (int sent = 0; sent < size && !done.get() && !cancel.get(); sent += buf.length) {
                                    out.write(buf, 0, Math.min(buf.length, size - sent));
                                    bytes.addAndGet(Math.min(buf.length, size - sent));
                                }
                            }
                            if (!done.get()) c.getResponseCode();
                        } else {
                            try (InputStream in = c.getInputStream()) {
                                for (int n; !done.get() && !cancel.get() && (n = in.read(buf)) > 0; ) bytes.addAndGet(n);
                            }
                        }
                    } catch (Exception e) {
                        try { Thread.sleep(300); } catch (InterruptedException x) { return; }
                    } finally {
                        if (c != null) { open.remove(c); c.disconnect(); }
                    }
                }
            });
            threads.add(t);
            t.start();
        }
        List<Long> loaded = new ArrayList<>();
        long warmBytes = -1, warmTime = 0;
        while (!cancel.get()) {
            long elapsed = (System.nanoTime() - start) / 1_000_000;
            if (elapsed >= duration) break;
            if (warmBytes < 0 && elapsed >= WARMUP_MS) { warmBytes = bytes.get(); warmTime = System.nanoTime(); }
            if (elapsed >= WARMUP_MS) {
                long ms = NetTools.tcp(over, endpoint.host, endpoint.port, 2000, false);
                if (ms >= 0) loaded.add(ms);
            }
            double secs = (System.nanoTime() - start) / 1e9;
            l.progress(upload ? PHASE_UP : PHASE_DOWN, bytes.get() * 8 / secs / 1e6, elapsed / (double) duration);
            try { Thread.sleep(400); } catch (InterruptedException e) { break; }
        }
        done.set(true);
        for (HttpURLConnection x : open) x.disconnect();
        long total = bytes.get();
        double secs = warmBytes < 0 ? (System.nanoTime() - start) / 1e9 : (System.nanoTime() - warmTime) / 1e9;
        double mbps = (total - Math.max(0, warmBytes)) * 8 / Math.max(0.1, secs) / 1e6;
        for (Thread t : threads) t.interrupt();
        Collections.sort(loaded);
        double lat = loaded.isEmpty() ? -1 : loaded.get(loaded.size() / 2);
        return new double[]{total == 0 ? -1 : mbps, lat, total};
    }
}
