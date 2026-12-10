package app.wifianalyzer.core;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Segmented, resumable HTTP download. No Android dependency. */
public final class Downloader {
    // Error codes; the app turns them into text. Codes ending in ':' are followed by a detail.
    public static final String CHANGED = "changed", BAD_REDIRECT = "bad_redirect", TOO_MANY_REDIRECTS = "redirects",
            WEB_PAGE = "web_page", NO_SPACE = "no_space", CANNOT_WRITE = "cannot_write", NO_RESUME = "no_resume",
            STATUS = "status:", NETWORK = "network:", INTERNAL = "internal:";

    public static final long BLOCK = 8L << 20;
    /** Sent as User-Agent; the app sets it to its own name and version. */
    public static volatile String agent = "WiFiAnalyzer";

    public interface Opener {
        HttpURLConnection open(URL url) throws IOException;
    }

    /** A failure that retrying cannot fix. */
    public static final class Fatal extends IOException {
        public Fatal(String m) { super(m); }
    }

    public static final class Info {
        public String url, name, tag = "";
        public long size = -1;
        public boolean ranges;
        /** The final address after redirects is plain http (an https link was downgraded, or was never secure). */
        public boolean insecure;
    }

    /** Connects, following redirects (including http/https changes). */
    private static HttpURLConnection connect(Opener o, String url, long from, long to) throws IOException {
        return connect(o, url, from, to, null);
    }

    /** @param ifRange validator sent with range requests so a changed file answers 200 instead of mixing versions. */
    private static HttpURLConnection connect(Opener o, String url, long from, long to, String ifRange) throws IOException {
        for (int i = 0; i < 8; i++) {
            HttpURLConnection c = o.open(new URL(url));
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("User-Agent", agent);
            if (from >= 0) c.setRequestProperty("Range", "bytes=" + from + "-" + to);
            if (from >= 0 && ifRange != null && validator(ifRange)) c.setRequestProperty("If-Range", ifRange);
            int code = c.getResponseCode();
            if (code != 301 && code != 302 && code != 303 && code != 307 && code != 308) return c;
            String next = c.getHeaderField("Location");
            c.disconnect();
            if (next == null) throw new Fatal(BAD_REDIRECT);
            url = new URL(new URL(url), next).toString();
        }
        throw new Fatal(TOO_MANY_REDIRECTS);
    }

    public static Info probe(Opener o, String url) throws IOException {
        HttpURLConnection c = connect(o, url, 0, 0);
        try {
            int code = c.getResponseCode();
            if (code != 200 && code != 206) throw new Fatal(STATUS + code);
            Info i = new Info();
            i.url = url;
            i.insecure = "http".equalsIgnoreCase(c.getURL().getProtocol());
            String type = String.valueOf(c.getContentType());
            if (type.startsWith("text/html")) throw new Fatal(WEB_PAGE);
            if (code == 206) {
                long[] r = range(c.getHeaderField("Content-Range"));
                if (r != null) { i.size = r[1]; i.ranges = true; }
            } else {
                i.size = length(c.getHeaderField("Content-Length"));
            }
            String tag = c.getHeaderField("ETag");
            if (tag == null) tag = c.getHeaderField("Last-Modified");
            if (tag != null) i.tag = tag;
            i.name = name(c.getHeaderField("Content-Disposition"), c.getURL().getPath());
            return i;
        } finally {
            c.disconnect();
        }
    }

    /** Only strong ETags and dates are valid If-Range validators (RFC 9110 13.1.5). */
    /** What to do with half a download when it is started again. */
    public enum Resume { RESUME, RESTART, CHANGED }

    /**
     * Decides whether saved progress may be continued. A different size or a different ETag / Last-Modified means the
     * file changed. With no validator on one side (or both), nothing proves the bytes already saved belong to the file
     * the server offers now, so unless the user gave a SHA-256 that will catch a mixed file at the end, start over.
     */
    public static Resume resume(long oldSize, long newSize, String oldTag, String newTag, boolean hasSha256) {
        if (oldSize != newSize) return Resume.CHANGED;
        boolean bothTagged = !oldTag.isEmpty() && !newTag.isEmpty();
        if (bothTagged) return oldTag.equals(newTag) ? Resume.RESUME : Resume.CHANGED;
        return hasSha256 ? Resume.RESUME : Resume.RESTART;
    }

    static boolean validator(String tag) {
        return tag.startsWith("\"") || tag.matches("(?i)^[a-z]{3}, .*GMT$");
    }

    /** SHA-256 of the first {@code size} bytes of a file, lowercase hex. */
    public static String sha256(FileChannel in, long size) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            ByteBuffer buf = ByteBuffer.allocate(1 << 17);
            for (long pos = 0; pos < size; ) {
                buf.clear();
                if (size - pos < buf.capacity()) buf.limit((int) (size - pos));
                int n = in.read(buf, pos);
                if (n < 0) break;
                pos += n;
                buf.flip();
                md.update(buf);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** {first byte, total size} from "bytes a-b/total", or null. */
    static long[] range(String h) {
        if (h == null) return null;
        Matcher m = Pattern.compile("bytes (\\d+)-\\d+/(\\d+)").matcher(h);
        return m.find() ? new long[]{Long.parseLong(m.group(1)), Long.parseLong(m.group(2))} : null;
    }

    private static long length(String h) {
        try {
            return h == null ? -1 : Long.parseLong(h.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static String name(String disposition, String path) {
        String n = null;
        if (disposition != null) {
            Matcher m = Pattern.compile("filename\\*?=(?:UTF-8'')?\"?([^\";]+)", Pattern.CASE_INSENSITIVE)
                    .matcher(disposition);
            if (m.find()) n = m.group(1);
        }
        if (n == null) n = path.substring(path.lastIndexOf('/') + 1);
        try {
            n = URLDecoder.decode(n.replace("+", "%2B"), "UTF-8");
        } catch (Exception ignored) { }
        n = n.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        return n.length() == 0 ? "download.bin" : n;
    }

    public static int blocks(Info i) {
        return i.ranges ? (int) ((i.size + BLOCK - 1) / BLOCK) : 1;
    }

    // ---- one run ----

    private final Opener opener;
    private final Info info;
    private final FileChannel out;
    /** Bytes already written in each block; persist this to resume. */
    public final AtomicLongArray done;
    public final AtomicLong received = new AtomicLong();
    private final AtomicInteger next = new AtomicInteger();
    private volatile boolean stop;
    private volatile String error;
    /** The run ended because the network kept failing, so waiting for it to return and resuming makes sense. */
    public volatile boolean networkLost;

    public Downloader(Opener opener, Info info, FileChannel out, long[] progress) {
        this.opener = opener;
        this.info = info;
        this.out = out;
        done = new AtomicLongArray(blocks(info));
        // Without range support a download can only restart from the beginning.
        if (info.ranges && progress != null && progress.length == done.length())
            for (int i = 0; i < progress.length; i++) {
                done.set(i, progress[i]);
                received.addAndGet(progress[i]);
            }
    }

    /** Connections being read right now, so a stop can cut them instead of waiting for the read timeout. */
    private final Set<HttpURLConnection> active = ConcurrentHashMap.newKeySet();

    /** Stops the download and closes open connections at once; blocked reads end with an IOException. */
    public void stop() {
        stop = true;
        for (HttpURLConnection c : active) c.disconnect();
    }

    private long blockSize(int b) { return Math.min(BLOCK, info.size - b * BLOCK); }

    /** Blocks until finished, stopped or failed. Returns null on success or stop, else the reason. */
    public String run(int threads) {
        List<Thread> list = new ArrayList<Thread>();
        for (int i = 0; i < (info.ranges ? threads : 1); i++) {
            Thread t = new Thread() {
                @Override public void run() { work(); }
            };
            list.add(t);
            t.start();
        }
        for (Thread t : list)
            try {
                t.join();
            } catch (InterruptedException e) {
                stop = true;
            }
        return error;
    }

    public boolean complete() {
        return !stop && error == null && (info.size < 0 || received.get() == info.size);
    }

    private void work() {
        for (int b; !stop && error == null && (b = next.getAndIncrement()) < done.length(); ) {
            int failures = 0;
            while (!stop && error == null && !(info.ranges && done.get(b) >= blockSize(b))) {
                long before = done.get(b);
                try {
                    fetch(b);
                    if (!info.ranges) break;
                } catch (Fatal e) {
                    error = e.getMessage();
                } catch (IOException e) {
                    if (stop) break;
                    if (done.get(b) > before && info.ranges) failures = 0;
                    if (String.valueOf(e.getMessage()).contains("ENOSPC")) error = NO_SPACE;
                    else if (!info.ranges) error = NO_RESUME;
                    else if (++failures >= 8) { networkLost = true; error = NETWORK + e.getClass().getSimpleName(); }
                    else pause(Math.min(failures * 1500, 8000));
                } catch (RuntimeException e) {
                    error = INTERNAL + e.getClass().getSimpleName();
                }
            }
        }
    }

    private void pause(long ms) {
        for (long t = 0; t < ms && !stop && error == null; t += 200)
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                stop = true;
            }
    }

    private void fetch(int b) throws IOException {
        long start = info.ranges ? b * BLOCK + done.get(b) : -1;
        long end = info.ranges ? b * BLOCK + blockSize(b) - 1 : -1;
        HttpURLConnection c = connect(opener, info.url, start, end, info.ranges ? info.tag : null);
        active.add(c);
        if (stop) c.disconnect();
        try {
            int code = c.getResponseCode();
            if (code >= 500 || code == 429) throw new IOException("server " + code);
            if (info.ranges && code == 200) throw new Fatal(CHANGED);
            if (code != (info.ranges ? 206 : 200)) throw new Fatal(STATUS + code);
            if (info.ranges) {
                long[] r = range(c.getHeaderField("Content-Range"));
                if (r == null || r[0] != start || r[1] != info.size) throw new Fatal(CHANGED);
            }
            InputStream in = c.getInputStream();
            byte[] buf = new byte[1 << 17];
            long position = info.ranges ? start : 0;
            long left = info.ranges ? end - start + 1 : Long.MAX_VALUE;
            for (int n; left > 0 && !stop && error == null
                    && (n = in.read(buf, 0, (int) Math.min(buf.length, left))) >= 0; ) {
                ByteBuffer data = ByteBuffer.wrap(buf, 0, n);
                try {
                    while (data.hasRemaining()) position += out.write(data, position);
                } catch (IOException e) {
                    throw new Fatal(String.valueOf(e.getMessage()).contains("ENOSPC") ? NO_SPACE : CANNOT_WRITE);
                }
                left -= n;
                done.addAndGet(b, n);
                received.addAndGet(n);
            }
            if (!stop && error == null && (info.ranges ? left > 0 : info.size >= 0 && received.get() < info.size))
                throw new IOException("connection closed early");
        } finally {
            active.remove(c);
            c.disconnect();
        }
    }
}
