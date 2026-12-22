package com.manyeeter.weatherapp;

import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

/** Shared background I/O pool, HTTP transport, and provider-cooldown router. */
public final class AppCore {

    public static final String USER_AGENT =
            "WeatherApp/1.0 (https://github.com/manyeeter/weatherapp)";
    public static final long RATE_LIMIT_COOLDOWN_MS = 30 * 60_000L;
    public static final long TRANSIENT_COOLDOWN_MS = 60_000L;

    public static final ExecutorService IO = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "weather-io");
        t.setDaemon(true);
        return t;
    });
    public static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final ThreadLocal<byte[]> BUF =
            ThreadLocal.withInitial(() -> new byte[8192]);

    private AppCore() {}

    public static final class RateLimitException extends IOException {
        public RateLimitException(String msg) { super(msg); }
    }

    public interface ProviderOp<T> {
        T run(int providerIndex) throws Exception;
    }

    /**
     * Runs a multi-provider operation with 2-pass cooldown routing:
     * Pass 1 skips cooled providers and updates activeProviderRef[0];
     * Pass 2 retries all providers as last resort and resets cooldown on success.
     */
    public static <T> T runWithCooldowns(
            int count,
            int[] activeRef,
            long[] cooldownUntil,
            ProviderOp<T> op) throws Exception {
        int start = ((activeRef[0] % count) + count) % count;
        long now = System.currentTimeMillis();
        Exception lastErr = null;

        for (int i = 0; i < count; i++) {
            int p = (start + i) % count;
            if (now < cooldownUntil[p]) continue;
            try {
                T res = op.run(p);
                activeRef[0] = p;
                return res;
            } catch (RateLimitException e) {
                cooldownUntil[p] = System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS;
                advanceFrom(p, count, activeRef, cooldownUntil);
                lastErr = e;
            } catch (Exception e) {
                cooldownUntil[p] = System.currentTimeMillis() + TRANSIENT_COOLDOWN_MS;
                advanceFrom(p, count, activeRef, cooldownUntil);
                lastErr = e;
            }
        }

        for (int i = 0; i < count; i++) {
            int p = (start + i) % count;
            try {
                T res = op.run(p);
                cooldownUntil[p] = 0L;
                activeRef[0] = p;
                return res;
            } catch (Exception e) {
                lastErr = e;
            }
        }
        throw lastErr != null ? lastErr : new IOException("All providers unavailable");
    }

    private static void advanceFrom(int failed, int count, int[] activeRef, long[] cooldownUntil) {
        long now = System.currentTimeMillis();
        for (int i = 1; i < count; i++) {
            int next = (failed + i) % count;
            if (now >= cooldownUntil[next]) {
                activeRef[0] = next;
                return;
            }
        }
        activeRef[0] = (failed + 1) % count;
    }

    public static String httpGet(String urlStr, String userAgent) throws IOException {
        HttpURLConnection conn = openConn(urlStr, userAgent, true);
        try {
            int code = conn.getResponseCode();
            if (code == 429 || code == 402 || code == 509) {
                throw new RateLimitException("Rate limit HTTP " + code);
            }
            if (code < 200 || code >= 300) {
                String err = readStreamUtf8(conn.getErrorStream(), false);
                String low = err.toLowerCase(java.util.Locale.ROOT);
                if ((code == 403 || code == 503) && (low.contains("limit")
                        || low.contains("quota") || low.contains("exceeded")
                        || low.contains("too many"))) {
                    throw new RateLimitException("Rate limit HTTP " + code);
                }
                throw new IOException("HTTP " + code);
            }
            boolean gz = "gzip".equalsIgnoreCase(conn.getContentEncoding());
            String body = readStreamUtf8(conn.getInputStream(), gz);
            if (body.contains("\"error\":true")) {
                String low = body.toLowerCase(java.util.Locale.ROOT);
                if (low.contains("limit") || low.contains("exceeded")
                        || low.contains("too many")) {
                    throw new RateLimitException("API limit reached");
                }
            }
            return body;
        } finally {
            conn.disconnect();
        }
    }

    public static byte[] httpGetBytes(String urlStr, String userAgent) throws IOException {
        HttpURLConnection conn = openConn(urlStr, userAgent, false);
        try {
            int code = conn.getResponseCode();
            if (code == 429 || code == 402 || code == 509) {
                throw new RateLimitException("Rate limit HTTP " + code);
            }
            if (code < 200 || code >= 300) throw new IOException("HTTP " + code);
            return readStreamBytes(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openConn(String urlStr, String ua, boolean gzip)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        conn.setRequestMethod("GET");
        if (ua != null) conn.setRequestProperty("User-Agent", ua);
        if (gzip) conn.setRequestProperty("Accept-Encoding", "gzip");
        return conn;
    }

    private static byte[] readStreamBytes(InputStream raw) throws IOException {
        if (raw == null) return new byte[0];
        try (InputStream in = raw) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
            byte[] buf = BUF.get();
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static String readStreamUtf8(InputStream raw, boolean gzip) throws IOException {
        if (raw == null) return "";
        try (InputStream in = gzip ? new GZIPInputStream(raw) : raw) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
            byte[] buf = BUF.get();
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
}
