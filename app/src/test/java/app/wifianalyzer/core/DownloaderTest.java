package app.wifianalyzer.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.net.URL;
import java.nio.file.Files;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/** Runs the downloader against a local server with ranges, dropped connections, redirects and a changing file. */
public class DownloaderTest {
    static final byte[] DATA = new byte[20_000_000];
    static ServerSocket server;
    static String base;
    static volatile String etag = "\"v1\"";
    static final AtomicInteger flaky = new AtomicInteger();
    static final Downloader.Opener O = new Downloader.Opener() {
        @Override public HttpURLConnection open(URL u) throws IOException { return (HttpURLConnection) u.openConnection(); }
    };

    /** A minimal HTTP/1.1 server (the JDK one is not on the Android unit-test classpath). */
    @BeforeClass public static void start() throws IOException {
        new Random(1).nextBytes(DATA);
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        base = "http://127.0.0.1:" + server.getLocalPort();
        Thread accept = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    new Thread(() -> serve(s)).start();
                } catch (IOException e) {
                    return;
                }
            }
        });
        accept.setDaemon(true);
        accept.start();
    }

    @AfterClass public static void stop() throws IOException { server.close(); }

    static void serve(Socket s) {
        try (Socket sock = s) {
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.ISO_8859_1));
            String request = in.readLine();
            if (request == null) return;
            String path = request.split(" ")[1];
            Map<String, String> headers = new HashMap<>();
            for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) {
                int i = line.indexOf(':');
                if (i > 0) headers.put(line.substring(0, i).trim().toLowerCase(), line.substring(i + 1).trim());
            }
            OutputStream out = sock.getOutputStream();
            if (path.equals("/redirect")) { head(out, "302 Found", "Location: /file.bin\r\nContent-Length: 0\r\n"); return; }
            if (path.equals("/missing")) { head(out, "404 Not Found", "Content-Length: 0\r\n"); return; }
            if (path.equals("/page")) { head(out, "200 OK", "Content-Type: text/html\r\nContent-Length: 0\r\n"); return; }
            String range = headers.get("range"), ifRange = headers.get("if-range");
            Matcher m = Pattern.compile("bytes=(\\d+)-(\\d+)").matcher(range == null ? "" : range);
            boolean partial = m.find() && !path.equals("/norange.bin") && (ifRange == null || ifRange.equals(etag));
            int a = 0, b = DATA.length - 1;
            String common = "ETag: " + etag + "\r\nContent-Type: application/octet-stream\r\n";
            if (partial) {
                a = Integer.parseInt(m.group(1));
                b = Math.min(Integer.parseInt(m.group(2)), DATA.length - 1);
                head(out, "206 Partial Content", common + "Content-Range: bytes " + a + "-" + b + "/" + DATA.length
                        + "\r\nContent-Length: " + (b - a + 1) + "\r\n");
            } else {
                head(out, "200 OK", common + "Content-Length: " + DATA.length + "\r\n");
            }
            int len = b - a + 1;
            if (path.equals("/flaky.bin") && len > 1 && flaky.getAndIncrement() % 2 == 0) {
                out.write(DATA, a, len / 2);
                out.flush();
                return;
            }
            for (int k = 0; k < len; k += 65536) {
                out.write(DATA, a + k, Math.min(65536, len - k));
                if (path.equals("/slow.bin")) Thread.sleep(2);
            }
            out.flush();
        } catch (IOException | InterruptedException ignored) {
        }
    }

    static void head(OutputStream out, String status, String headers) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\n" + headers + "Connection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    static Downloader get(Downloader.Info i, File f, long[] p, long stopAt) throws Exception {
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
            Downloader d = new Downloader(O, i, r.getChannel(), p);
            if (stopAt > 0) new Thread(() -> {
                while (d.received.get() < stopAt) Thread.yield();
                d.stop();
            }).start();
            assertNull(d.run(6));
            return d;
        }
    }

    @Test public void downloadsAcrossRedirectsAndDrops() throws Exception {
        for (String path : new String[]{"/file.bin", "/flaky.bin", "/redirect"}) {
            File f = File.createTempFile("wifi-dl", null);
            Downloader.Info i = Downloader.probe(O, base + path);
            assertTrue(i.ranges);
            assertTrue(i.insecure);
            assertEquals(DATA.length, i.size);
            assertTrue(path, get(i, f, null, 0).complete());
            assertArrayEquals(path, DATA, Files.readAllBytes(f.toPath()));
            try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
                assertEquals(64, Downloader.sha256(r.getChannel(), DATA.length).length());
            }
        }
    }

    @Test public void resumesAfterStop() throws Exception {
        File f = File.createTempFile("wifi-dl", null);
        Downloader.Info i = Downloader.probe(O, base + "/slow.bin");
        Downloader first = get(i, f, null, DATA.length / 3);
        assertFalse(first.complete());
        long[] p = new long[first.done.length()];
        for (int k = 0; k < p.length; k++) p[k] = first.done.get(k);
        assertTrue(get(i, f, p, 0).complete());
        assertArrayEquals(DATA, Files.readAllBytes(f.toPath()));
    }

    @Test public void changedFileIsNotMixed() throws Exception {
        File f = File.createTempFile("wifi-dl", null);
        Downloader.Info i = Downloader.probe(O, base + "/slow.bin");
        Downloader first = get(i, f, null, DATA.length / 3);
        long[] p = new long[first.done.length()];
        for (int k = 0; k < p.length; k++) p[k] = first.done.get(k);
        etag = "\"v2\"";
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
            Downloader d = new Downloader(O, i, r.getChannel(), p);
            assertEquals(Downloader.CHANGED, d.run(4));
        } finally {
            etag = "\"v1\"";
        }
    }

    @Test public void serverWithoutRanges() throws Exception {
        File f = File.createTempFile("wifi-dl", null);
        Downloader.Info i = Downloader.probe(O, base + "/norange.bin");
        assertFalse(i.ranges);
        assertTrue(get(i, f, null, 0).complete());
        assertArrayEquals(DATA, Files.readAllBytes(f.toPath()));
    }

    @Test public void rejectsPagesAndErrors() throws Exception {
        for (String bad : new String[]{"/page", "/missing"})
            try {
                Downloader.probe(O, base + bad);
                fail(bad);
            } catch (Downloader.Fatal expected) {
            }
    }

    @Test public void names() {
        assertEquals("a_b.zip", Downloader.name("attachment; filename=\"a/b.zip\"", "/x"));
        assertEquals("文.iso", Downloader.name(null, "/d/%E6%96%87.iso"));
        assertTrue(Downloader.validator("\"abc\""));
        assertFalse(Downloader.validator("W/\"abc\""));
    }

    @Test public void resumeNeedsProofTheFileIsTheSame() {
        assertEquals(Downloader.Resume.RESUME, Downloader.resume(100, 100, "\"a\"", "\"a\"", false));
        assertEquals(Downloader.Resume.CHANGED, Downloader.resume(100, 100, "\"a\"", "\"b\"", false));
        assertEquals(Downloader.Resume.CHANGED, Downloader.resume(100, 101, "\"a\"", "\"a\"", true));
        // No validator on either side: only safe to continue when a SHA-256 will check the result.
        assertEquals(Downloader.Resume.RESTART, Downloader.resume(100, 100, "", "", false));
        assertEquals(Downloader.Resume.RESTART, Downloader.resume(100, 100, "\"a\"", "", false));
        assertEquals(Downloader.Resume.RESUME, Downloader.resume(100, 100, "", "", true));
    }
}
