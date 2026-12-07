package app.wifianalyzer.net;

import app.wifianalyzer.core.Update;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** One HTTPS request to GitHub for the newest release. Only runs when the user taps "Check for updates". */
public final class UpdateCheck {
    private UpdateCheck() { }

    /** Blocking; call off the main thread. Returns the release JSON. */
    public static String latest(String agent) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(Update.API).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("User-Agent", agent);
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < 300_000) out.write(buf, 0, n);
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            c.disconnect();
        }
    }
}
