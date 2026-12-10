package app.wifianalyzer.core;

import static org.junit.Assert.*;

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
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

/** Resource identity is independent of ETag equality: two different URLs may legally share a tag. */
public class DownloadIdentityTest {
    private static final Downloader.Opener HTTP = u -> (HttpURLConnection) u.openConnection();

    @Test public void changingRedirectTargetsCannotProduceAMixedSuccessfulFile() throws Exception {
        try (Resources server = new Resources()) {
            Downloader.Info info = Downloader.probe(HTTP, server.url("/switch"));
            assertEquals(server.url("/a"), info.resource);
            assertEquals(server.url("/switch"), info.url);
            File file = File.createTempFile("download-identity", ".bin");
            try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
                Downloader d = new Downloader(HTTP, info, out.getChannel(), null);
                assertEquals(Downloader.CHANGED, d.run(4));
                assertFalse(d.complete());
            } finally { assertTrue(file.delete()); }
        }
    }

    @Test public void aPreviouslyResolvedUrlMayItselfStartRedirecting() throws Exception {
        try (Resources server = new Resources()) {
            Downloader.Info info = Downloader.probe(HTTP, server.url("/a"));
            server.redirectA = true;
            File file = File.createTempFile("download-second-redirect", ".bin");
            try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
                Downloader d = new Downloader(HTTP, info, out.getChannel(), null);
                assertEquals(Downloader.CHANGED, d.run(4));
                assertFalse(d.complete());
                assertEquals(0, d.received.get());
            } finally { assertTrue(file.delete()); }
        }
    }

    @Test public void stableRedirectsStillDownloadTheWholeResource() throws Exception {
        try (Resources server = new Resources()) {
            Downloader.Info info = Downloader.probe(HTTP, server.url("/stable"));
            File file = File.createTempFile("download-stable-resource", ".bin");
            try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
                Downloader d = new Downloader(HTTP, info, out.getChannel(), null);
                assertNull(d.run(4));
                assertTrue(d.complete());
                assertArrayEquals(server.a, Files.readAllBytes(file.toPath()));
            } finally { assertTrue(file.delete()); }
        }
    }

    @Test public void checkpointIdentityIsRequiredEvenWhenStrongTagsMatch() {
        String tag = "\"v1\"", a = "https://host/a", b = "https://host/b";
        assertEquals(Downloader.Resume.RESUME, Downloader.resume(10, 10, tag, tag, a, a, false));
        assertEquals(Downloader.Resume.CHANGED, Downloader.resume(10, 10, tag, tag, a, b, false));
        // 4.2.5 checkpoints did not save the resolved resource URI.
        assertEquals(Downloader.Resume.RESTART, Downloader.resume(10, 10, tag, tag, "", a, false));
        assertEquals(Downloader.Resume.RESUME, Downloader.resume(10, 10, tag, tag, "", a, true));
        assertEquals(Downloader.Resume.RESUME, Downloader.resume(10, 10, tag, tag, a, b, true));
    }

    @Test public void aUsableNetworkDoesNotResetTheNoProgressRecoveryBudget() {
        Downloader.Recovery recovery = new Downloader.Recovery(1000);
        assertEquals(1100, recovery.afterFailure(100, 20));
        assertEquals(1100, recovery.afterFailure(900, 20));
        assertEquals(1100, recovery.afterFailure(1200, 20)); // Expired, despite more attempts.
        assertEquals(2400, recovery.afterFailure(1400, 21)); // Genuine new bytes permit a later outage.
        assertEquals(2400, recovery.afterFailure(1500, 0)); // A restart is not forward progress.
    }

    private static final class Resources implements AutoCloseable {
        final byte[] a = new byte[(int) Downloader.BLOCK + 16], b = new byte[a.length];
        final ServerSocket listener = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        final AtomicInteger redirected = new AtomicInteger();
        volatile boolean redirectA;

        Resources() throws IOException {
            Arrays.fill(a, (byte) 'A');
            Arrays.fill(b, (byte) 'B');
            Thread accept = new Thread(() -> {
                while (!listener.isClosed()) try {
                    Socket socket = listener.accept();
                    Thread worker = new Thread(() -> serve(socket));
                    worker.setDaemon(true);
                    worker.start();
                } catch (IOException e) { return; }
            });
            accept.setDaemon(true);
            accept.start();
        }

        String url(String path) { return "http://127.0.0.1:" + listener.getLocalPort() + path; }

        private void serve(Socket socket) {
            try (Socket client = socket) {
                client.setSoTimeout(5000);
                BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
                String request = in.readLine();
                if (request == null) return;
                String path = request.split(" ")[1], range = null;
                for (String line; (line = in.readLine()) != null && !line.isEmpty(); )
                    if (line.regionMatches(true, 0, "Range:", 0, 6)) range = line.substring(6).trim();
                OutputStream out = client.getOutputStream();
                String destination = path.equals("/stable") ? "/a"
                        : path.equals("/switch") ? redirected.incrementAndGet() <= 2 ? "/a" : "/b"
                        : path.equals("/a") && redirectA ? "/b" : null;
                if (destination != null) {
                    head(out, "302 Found", "Location: " + destination + "\r\nContent-Length: 0\r\n");
                    return;
                }
                byte[] body = path.equals("/b") ? b : a;
                int from = 0, to = body.length - 1;
                if (range != null) {
                    String[] ends = range.substring(6).split("-");
                    from = Integer.parseInt(ends[0]);
                    to = Math.min(to, Integer.parseInt(ends[1]));
                }
                head(out, range == null ? "200 OK" : "206 Partial Content", "ETag: \"v1\"\r\n"
                        + "Content-Type: application/octet-stream\r\nContent-Length: " + (to - from + 1) + "\r\n"
                        + (range == null ? "" : "Content-Range: bytes " + from + "-" + to + "/" + body.length + "\r\n"));
                out.write(body, from, to - from + 1);
            } catch (IOException ignored) { }
        }

        private static void head(OutputStream out, String status, String headers) throws IOException {
            out.write(("HTTP/1.1 " + status + "\r\n" + headers + "Connection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        @Override public void close() throws IOException { listener.close(); }
    }
}
