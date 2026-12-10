package app.wifianalyzer.net;

import static org.junit.Assert.*;

import java.net.MalformedURLException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class SpeedEndpointTest {
    @Test(timeout = 10000) public void aReachableCustomPortPassesIdleLatencyInsteadOfProbing443() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {
            Thread accept = new Thread(() -> {
                while (!server.isClosed()) try (Socket ignored = server.accept()) { }
                catch (IOException e) { return; }
            });
            accept.setDaemon(true);
            accept.start();
            AtomicBoolean cancelled = new AtomicBoolean();
            SpeedTest.Result result = SpeedTest.run("http://127.0.0.1:" + server.getLocalPort(), null,
                    (phase, rate, fraction) -> { if (phase == SpeedTest.PHASE_DOWN) cancelled.set(true); }, cancelled);
            assertNull(result.error);
            assertTrue(result.idleMs >= 0);
            assertTrue("The configured port must allow the transfer phase to start", cancelled.get());
        }
    }

    @Test public void tcpAndHttpUseTheConfiguredSchemeAndPort() throws Exception {
        for (String[] test : new String[][]{
                {"http://example.test", "80"}, {"https://example.test", "443"},
                {"https://example.test:8443", "8443"}, {"http://example.test:8080/base/", "8080"},
                {"http://[::1]:8081", "8081"}}) {
            SpeedTest.Endpoint endpoint = new SpeedTest.Endpoint(test[0]);
            assertEquals(Integer.parseInt(test[1]), endpoint.port);
            for (boolean upload : new boolean[]{false, true}) {
                java.net.URL transfer = endpoint.transfer(upload);
                assertEquals(transfer.getHost(), endpoint.host);
                assertEquals(transfer.getPort() < 0 ? transfer.getDefaultPort() : transfer.getPort(), endpoint.port);
            }
        }
        assertEquals("/base/__up", new SpeedTest.Endpoint("https://example.test:8443/base/").transfer(true).getPath());
        SpeedTest.Endpoint query = new SpeedTest.Endpoint("https://example.test:8443/base/?token=x#section");
        assertEquals("bytes=50000000&token=x", query.transfer(false).getQuery());
        assertEquals("token=x", query.transfer(true).getQuery());
        assertNull(query.transfer(false).getRef());
    }

    @Test public void malformedBaseUrlsFailBeforeAnyNetworkProbe() {
        for (String invalid : new String[]{"file:///tmp/file", "ftp://example.test", "https:///", "http://host:0",
                "https://host:65536"})
            try {
                new SpeedTest.Endpoint(invalid);
                fail(invalid);
            } catch (MalformedURLException expected) { }
    }
}
