package app.wifianalyzer.core;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

/** Regression cases for saved bytes and cancellation before an HTTP response arrives. */
public class DownloaderReliabilityTest {
    private static final byte[] CONTENT = "{\"b\":2,\"a\":1}".getBytes(StandardCharsets.UTF_8);
    private static final Downloader.Opener HTTP = u -> (HttpURLConnection) u.openConnection();

    private static Downloader.Info info() {
        Downloader.Info i = new Downloader.Info();
        i.url = "http://controlled.test/file";
        i.size = CONTENT.length;
        i.ranges = true;
        i.tag = "\"unchanged\"";
        return i;
    }

    private static class BytesConnection extends HttpURLConnection {
        BytesConnection(URL u) { super(u); }
        @Override public void connect() { }
        @Override public void disconnect() { }
        @Override public boolean usingProxy() { return false; }
        @Override public int getResponseCode() { return getRequestProperty("Range") == null ? HTTP_OK : HTTP_PARTIAL; }
        int first() {
            String r = getRequestProperty("Range");
            if (r == null) return 0;
            return Integer.parseInt(r.substring(6, r.indexOf('-')));
        }
        @Override public String getHeaderField(String name) {
            if ("Content-Range".equalsIgnoreCase(name))
                return "bytes " + first() + "-" + (CONTENT.length - 1) + "/" + CONTENT.length;
            return null;
        }
        @Override public InputStream getInputStream() {
            return new ByteArrayInputStream(CONTENT, first(), CONTENT.length - first());
        }
    }

    @Test public void equalWeakTagsRestartWithoutAnExpectedHash() throws Exception {
        String weak = "W/\"same-json\"";
        assertEquals(Downloader.Resume.RESTART, Downloader.resume(13, 13, weak, weak, false));
        assertEquals(Downloader.Resume.RESUME, Downloader.resume(13, 13, weak, weak, true));
        assertEquals(Downloader.Resume.CHANGED, Downloader.resume(13, 13, "\"a\"", "\"b\"", true));
        assertFalse(Downloader.validator(weak));
        assertFalse(Downloader.validator("\"unterminated"));
        assertFalse(Downloader.validator("Wed, 10 Dec 2025 00:00:00 GMT"));
        assertTrue(Downloader.validator("\"strong\""));

        File file = File.createTempFile("wifi-weak", ".bin");
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            out.write("{\"a\":1,".getBytes(StandardCharsets.UTF_8));
            long[] saved = {7};
            if (Downloader.resume(13, 13, weak, weak, false) == Downloader.Resume.RESTART) saved = null;
            Downloader d = new Downloader(BytesConnection::new, info(), out.getChannel(), saved);
            if (d.received.get() == 0) out.setLength(0); // DownloadService's restart path.
            assertNull(d.run(1));
            assertTrue(d.complete());
            assertArrayEquals(CONTENT, Files.readAllBytes(file.toPath()));
        } finally {
            assertTrue(file.delete());
        }
    }

    @Test public void aTruncatedDocumentCannotKeepItsRecordedProgress() throws Exception {
        for (long saved : new long[]{7, CONTENT.length}) {
            File file = File.createTempFile("wifi-truncated", ".bin");
            try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
                Downloader d = new Downloader(BytesConnection::new, info(), out.getChannel(), new long[]{saved});
                assertEquals(0, d.received.get());
                assertFalse(d.complete());
                assertNull(d.run(1));
                assertTrue(d.complete());
                assertArrayEquals(CONTENT, Files.readAllBytes(file.toPath()));
            } finally {
                assertTrue(file.delete());
            }
        }
    }

    @Test public void weakTagsWithoutAHashUseAWholeResponseAndNeverRetryItsSuffix() throws Exception {
        File file = File.createTempFile("wifi-weak-whole", ".bin");
        AtomicInteger opened = new AtomicInteger();
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            Downloader.Info i = info();
            i.tag = "W/\"weak\"";
            Downloader d = new Downloader(u -> {
                opened.incrementAndGet();
                return new BytesConnection(u) {
                    @Override public InputStream getInputStream() {
                        assertNull("Weak validators cannot protect ranges", getRequestProperty("Range"));
                        return new ByteArrayInputStream(new byte[]{1, 2, 3});
                    }
                };
            }, i, out.getChannel(), null);
            assertEquals(Downloader.NO_RESUME, d.run(4));
            assertEquals(1, opened.get());
            assertFalse(d.complete());
        } finally {
            assertTrue(file.delete());
        }
    }

    @Test public void anExpectedHashStillAllowsUnvalidatedRanges() throws Exception {
        File file = File.createTempFile("wifi-hashed-range", ".bin");
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            out.write(CONTENT, 0, 7);
            Downloader.Info i = info();
            i.tag = "W/\"weak\"";
            Downloader d = new Downloader(BytesConnection::new, i, out.getChannel(), new long[]{7},
                    new Downloader.Cancellation(), true);
            assertEquals(7, d.received.get());
            assertNull(d.run(1));
            assertTrue(d.complete());
            assertArrayEquals(CONTENT, Files.readAllBytes(file.toPath()));
            assertEquals(64, Downloader.sha256(out.getChannel(), CONTENT.length).length());
        } finally {
            assertTrue(file.delete());
        }
    }

    @Test public void aWholeResponseCannotOutgrowTheProbedFile() throws Exception {
        File file = File.createTempFile("wifi-response-grew", ".bin");
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            Downloader.Info i = info();
            i.tag = "W/\"weak\"";
            i.size = CONTENT.length - 1;
            Downloader d = new Downloader(BytesConnection::new, i, out.getChannel(), null);
            assertEquals(Downloader.CHANGED, d.run(1));
            assertFalse(d.complete());
            assertEquals(0, out.length());
        } finally { assertTrue(file.delete()); }
    }

    @Test public void everySavedBlockMustFitItsOwnBoundsAndTheDocument() {
        Downloader.Info i = info();
        i.size = Downloader.BLOCK + 10;
        // A total-count-versus-length check would wrongly accept the second case.
        assertTrue(Downloader.validProgress(i, new long[]{0, 5}, Downloader.BLOCK + 5));
        assertFalse(Downloader.validProgress(i, new long[]{0, 5}, 5));
        assertFalse(Downloader.validProgress(i, new long[]{-1, 0}, i.size));
        assertFalse(Downloader.validProgress(i, new long[]{Downloader.BLOCK + 1, 0}, i.size));
        assertFalse(Downloader.validProgress(i, new long[]{0, 11}, i.size));
        assertFalse(Downloader.validProgress(i, new long[]{0}, i.size));
        assertFalse(Downloader.validProgress(i, new long[]{0, 0}, i.size + 1));
    }

    @Test public void validPartialBytesAreStillResumed() throws Exception {
        File file = File.createTempFile("wifi-valid-resume", ".bin");
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            out.write(CONTENT, 0, 7);
            Downloader d = new Downloader(BytesConnection::new, info(), out.getChannel(), new long[]{7});
            assertEquals(7, d.received.get());
            assertNull(d.run(1));
            assertTrue(d.complete());
            assertArrayEquals(CONTENT, Files.readAllBytes(file.toPath()));
        } finally {
            assertTrue(file.delete());
        }
    }

    @Test public void aHashCannotSilentlyIgnoreMissingBytes() throws Exception {
        File file = File.createTempFile("wifi-short-hash", ".bin");
        try (RandomAccessFile in = new RandomAccessFile(file, "rw")) {
            in.write(1);
            try {
                Downloader.sha256(in.getChannel(), 2);
                fail("A hash of a shorter prefix is not verification of the recorded file");
            } catch (IOException expected) { }
        } finally {
            assertTrue(file.delete());
        }
    }

    @Test public void malformedContentRangesAreRejected() {
        assertArrayEquals(new long[]{5, 13, 12}, Downloader.range("bytes 5-12/13"));
        assertNull(Downloader.range("bytes 7-6/13"));
        assertNull(Downloader.range("bytes 0-13/13"));
        assertNull(Downloader.range("bytes 0-999999999999999999999/13"));
    }

    @Test public void aSmallerValidResponseRangeCanContinueWithoutMixingOffsets() throws Exception {
        File file = File.createTempFile("wifi-short-range", ".bin");
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            Downloader d = new Downloader(u -> new BytesConnection(u) {
                private int last() { return Math.min(CONTENT.length - 1, first() + 2); }
                @Override public String getHeaderField(String name) {
                    return "Content-Range".equalsIgnoreCase(name)
                            ? "bytes " + first() + "-" + last() + "/" + CONTENT.length : null;
                }
                @Override public InputStream getInputStream() {
                    return new ByteArrayInputStream(CONTENT, first(), last() - first() + 1);
                }
            }, info(), out.getChannel(), null);
            assertNull(d.run(1));
            assertTrue(d.complete());
            assertArrayEquals(CONTENT, Files.readAllBytes(file.toPath()));
        } finally { assertTrue(file.delete()); }
    }

    @Test public void aCancelledProbeDoesNotOpenAnotherConnection() throws Exception {
        Downloader.Cancellation cancel = new Downloader.Cancellation();
        cancel.stop();
        AtomicInteger opened = new AtomicInteger();
        try {
            Downloader.probe(u -> { opened.incrementAndGet(); return new BytesConnection(u); },
                    "http://controlled.test/file", cancel);
            fail("Expected cancellation");
        } catch (InterruptedIOException expected) { }
        assertEquals(0, opened.get());
    }

    @Test(timeout = 10000) public void initialProbeCanStopBeforeResponseHeaders() throws Exception {
        probeCancellation(false);
    }

    @Test(timeout = 10000) public void redirectedProbeCanStopBeforeResponseHeaders() throws Exception {
        probeCancellation(true);
    }

    private static void probeCancellation(boolean redirect) throws Exception {
        try (HeaderServer server = new HeaderServer()) {
            Downloader.Cancellation cancel = new Downloader.Cancellation();
            AtomicReference<Throwable> error = new AtomicReference<>();
            CountDownLatch finished = new CountDownLatch(1);
            Thread worker = new Thread(() -> {
                try { Downloader.probe(HTTP, server.url(redirect ? "/redirect" : "/hold"), cancel); }
                catch (Throwable e) { error.set(e); }
                finally { finished.countDown(); }
            });
            worker.start();
            assertTrue("Request did not reach server", server.waiting.await(3, TimeUnit.SECONDS));
            long start = System.nanoTime();
            cancel.stop();
            assertTrue("Cancelling blocked the caller", System.nanoTime() - start < TimeUnit.SECONDS.toNanos(2));
            assertTrue("Probe waited for the read timeout", finished.await(2, TimeUnit.SECONDS));
            assertTrue(error.get() instanceof IOException);
            assertEquals(redirect ? 2 : 1, server.requests.get());
            worker.join(1000);
        }
    }

    @Test(timeout = 10000) public void transferCanStopBeforeResponseHeaders() throws Exception {
        File file = File.createTempFile("wifi-stop-headers", ".bin");
        try (HeaderServer server = new HeaderServer(); RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            Downloader.Info i = info();
            i.url = server.url("/hold");
            Downloader d = new Downloader(HTTP, i, out.getChannel(), null);
            AtomicReference<String> error = new AtomicReference<>();
            CountDownLatch finished = new CountDownLatch(1);
            Thread worker = new Thread(() -> {
                try { error.set(d.run(1)); }
                finally { finished.countDown(); }
            });
            worker.start();
            assertTrue(server.waiting.await(3, TimeUnit.SECONDS));
            long start = System.nanoTime();
            d.stop();
            assertTrue("Cancelling blocked the caller", System.nanoTime() - start < TimeUnit.SECONDS.toNanos(2));
            assertTrue("Transfer waited for the read timeout", finished.await(2, TimeUnit.SECONDS));
            assertNull(error.get());
            assertFalse(d.complete());
            assertEquals(0, d.received.get());
            worker.join(1000);
        } finally {
            assertTrue(file.delete());
        }
    }

    /** Real loopback HTTP server: deliberately withholds headers until close(), not a mocked connection. */
    private static final class HeaderServer implements AutoCloseable {
        final ServerSocket listener = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        final List<Socket> sockets = new CopyOnWriteArrayList<>();
        final CountDownLatch waiting = new CountDownLatch(1), release = new CountDownLatch(1);
        final AtomicInteger requests = new AtomicInteger();
        final Thread accept;

        HeaderServer() throws IOException {
            accept = new Thread(() -> {
                while (!listener.isClosed()) {
                    try {
                        Socket socket = listener.accept();
                        sockets.add(socket);
                        Thread response = new Thread(() -> serve(socket));
                        response.setDaemon(true);
                        response.start();
                    } catch (IOException e) { return; }
                }
            });
            accept.setDaemon(true);
            accept.start();
        }

        String url(String path) { return "http://127.0.0.1:" + listener.getLocalPort() + path; }

        private void serve(Socket socket) {
            try (Socket client = socket) {
                BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
                String request = in.readLine();
                if (request == null) return;
                for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) { }
                requests.incrementAndGet();
                if (request.contains(" /redirect ")) {
                    OutputStream out = client.getOutputStream();
                    out.write(("HTTP/1.1 302 Found\r\nLocation: /hold\r\nContent-Length: 0\r\n"
                            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    return;
                }
                waiting.countDown();
                release.await(8, TimeUnit.SECONDS);
            } catch (IOException | InterruptedException ignored) { }
        }

        @Override public void close() throws IOException {
            release.countDown();
            listener.close();
            for (Socket socket : sockets) socket.close();
        }
    }
}
