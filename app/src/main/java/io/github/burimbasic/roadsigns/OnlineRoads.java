package io.github.burimbasic.roadsigns;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.util.Xml;
import android.util.Log;
import org.xmlpull.v1.XmlPullParserException;
import org.conscrypt.Conscrypt;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import java.security.cert.CertificateException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

final class OnlineRoads {
    private static final int MAX_DOWNLOAD = 4 * 1024 * 1024;
    private static final int MAX_XML = 32 * 1024 * 1024;
    static final String DOWNLOAD_PROGRESS = "road_download_progress";
    static final String LAST_DOWNLOAD = "road_last_download_bytes";
    private static final long RETRY_MS = 120000;
    private static final long TIMEOUT_RETRY_MS = 30000;
    private static final long RATE_LIMIT_MS = 600000;
    private static final String[] ENDPOINTS = {
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
            "https://overpass.private.coffee/api/interpreter"
    };
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Set<String> ACTIVE = new HashSet<>();
    private static final Map<String, Retry> RETRY = new LinkedHashMap<>();
    // Only the single download worker reads and writes per-source cooldowns.
    private static final long[] SOURCE_READY_AT = new long[ENDPOINTS.length];
    private static long lastStart = -30000;
    private final Context app;
    private final RoadCache cache;
    private long nextProgress;
    private RoadStore current;
    private String currentName;

    OnlineRoads(Context context) {
        app = context.getApplicationContext();
        cache = new RoadCache(app);
    }

    boolean contains(String name) {
        return app.getDatabasePath(cache.bestName(name)).isFile();
    }

    boolean containsCurrentData(String name) {
        return app.getDatabasePath(RoadCache.currentName(name)).isFile();
    }

    long storedBytes(String name) {
        return app.getDatabasePath(RoadCache.currentName(name)).length();
    }

    boolean retryDue(String name) {
        synchronized (ACTIVE) {
            Retry retry = RETRY.get(name);
            return retry == null || android.os.SystemClock.elapsedRealtime() >= retry.at;
        }
    }

    void maintainCache() {
        WORKER.execute(() -> {
            synchronized (RoadCache.LOCK) {
                cache.cleanStaging();
                cache.makeRoom(0, 0, null);
            }
        });
    }

    void request(MapTile tile) {
        if (containsCurrentData(tile.name)) return;
        ConnectivityManager manager = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo network = manager == null ? null : manager.getActiveNetworkInfo();
        if (network == null || !network.isConnected()) return;
        long now = android.os.SystemClock.elapsedRealtime();
        synchronized (ACTIVE) {
            Retry retry = RETRY.get(tile.name);
            if (!ACTIVE.isEmpty() || now - lastStart < 30000 || (retry != null && now < retry.at)) return;
            ACTIVE.add(tile.name);
            lastStart = now;
        }
        try {
            WORKER.execute(() -> fetch(tile));
        } catch (RuntimeException e) {
            finish(tile, RETRY_MS);
        }
    }

    List<RoadMatcher.Segment> nearby(double lat, double lon) {
        synchronized (RoadCache.LOCK) {
            MapTile tile = MapTile.at(lat, lon);
            if (tile == null || !contains(tile.name)) {
                close();
                return Collections.emptyList();
            }
            String name = cache.bestName(tile.name);
            if (!name.equals(currentName)) {
                close();
                current = new RoadStore(app, name);
                currentName = name;
                RoadCache.OPEN.add(name);
                app.getDatabasePath(name).setLastModified(System.currentTimeMillis());
            }
            return current.nearby(lat, lon);
        }
    }

    void close() {
        synchronized (RoadCache.LOCK) {
            if (current != null) {
                current.close();
                RoadCache.OPEN.remove(currentName);
                current = null;
                currentName = null;
            }
        }
    }

    private void state(String value) {
        app.getSharedPreferences(OverlayService.PREFS, 0).edit().putString("auto_status", value).apply();
    }

    private static void finish(MapTile tile, long retryMs) {
        synchronized (ACTIVE) {
            ACTIVE.remove(tile.name);
            Retry previous = RETRY.remove(tile.name);
            if (retryMs != 0) {
                int step = retryMs == TIMEOUT_RETRY_MS && previous != null
                        ? Math.min(2, previous.timeoutStep + 1) : 0;
                if (retryMs == TIMEOUT_RETRY_MS) retryMs <<= step;
                else step = -1;
                RETRY.put(tile.name, new Retry(android.os.SystemClock.elapsedRealtime() + retryMs, step));
            }
            if (RETRY.size() > 128) RETRY.remove(RETRY.keySet().iterator().next());
        }
    }

    private void fetch(MapTile tile) {
        long retry = RETRY_MS;
        String targetName = RoadCache.currentName(tile.name);
        String staging = targetName + ".pending";
        File csv = null;
        try {
            synchronized (RoadCache.LOCK) {
                String blocked = cache.makeRoom(0, RoadCache.STAGING_SPACE, cache.bestName(tile.name));
                if (blocked != null) {
                    state(blocked);
                    return;
                }
            }
            state("Downloading road area…");
            csv = File.createTempFile("roadsigns-area-", ".csv", app.getCacheDir());
            long downloaded = download(tile, csv);
            state("Saving road area…");
            try {
                app.deleteDatabase(staging);
                try (RoadStore store = new RoadStore(app, staging)) {
                    store.getWritableDatabase().setMaximumSize(RoadCache.MAX_TILE_BYTES);
                    store.replace(new FileInputStream(csv), true);
                }
                synchronized (RoadCache.LOCK) {
                    File pending = app.getDatabasePath(staging);
                    String previous = cache.bestName(tile.name);
                    String blocked = cache.makeRoom(pending.length(), 0, previous);
                    if (blocked != null) {
                        state(blocked);
                        return;
                    }
                    File target = app.getDatabasePath(targetName);
                    if (!pending.renameTo(target)) throw new IOException("Cache publish failed");
                    // The newly published cell supersedes the older copy even
                    // when the offline square pins this location.
                    if (previous.equals(currentName)) close();
                    cache.makeRoom(0, 0, null);
                }
            } catch (IOException | RuntimeException e) {
                throw new MapFailure("Could not save offline map", e);
            }
            app.getSharedPreferences(OverlayService.PREFS, 0).edit().putLong(LAST_DOWNLOAD, downloaded).apply();
            state("Area saved for offline use");
            retry = 0;
        } catch (MapFailure e) {
            retry = e.retryMs;
            state(e.getMessage() + "; will retry");
        } catch (Exception e) {
            Log.w("RoadSigns", "Offline map failure: " + e.getClass().getSimpleName());
            state("Map preparation failed (" + e.getClass().getSimpleName() + "); will retry");
        } finally {
            if (csv != null) csv.delete();
            app.deleteDatabase(staging);
            app.getSharedPreferences(OverlayService.PREFS, 0).edit().remove(DOWNLOAD_PROGRESS).apply();
            finish(tile, retry);
        }
    }

    private static String describeTlsFailure(javax.net.ssl.SSLException error) {
        StringBuilder types = new StringBuilder();
        boolean certificate = false;
        boolean validity = false;
        for (Throwable cause = error; cause != null && types.length() < 180; cause = cause.getCause()) {
            if (types.length() > 0) types.append(" > ");
            types.append(cause.getClass().getSimpleName());
            certificate |= cause instanceof CertificateException || cause instanceof java.security.cert.CertPathValidatorException;
            validity |= cause instanceof CertificateExpiredException || cause instanceof CertificateNotYetValidException;
        }
        Log.w("RoadSigns", "Map TLS failure: " + types);
        if (validity) return "Map certificate date invalid; check device clock";
        if (certificate) return "Map certificate could not be verified";
        return "Secure map connection failed (TLS)";
    }

    private long download(MapTile tile, File csv) throws Exception {
        byte[] body = ("data=" + URLEncoder.encode(tile.query(), "UTF-8")).getBytes("UTF-8");
        String[] failures = new String[ENDPOINTS.length];
        boolean timedOut = false;
        long earliestSource = Long.MAX_VALUE;
        for (int i = 0; i < ENDPOINTS.length; i++) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now < SOURCE_READY_AT[i]) {
                failures[i] = "server cooldown";
                earliestSource = Math.min(earliestSource, SOURCE_READY_AT[i]);
                continue;
            }
            try {
                nextProgress = 0;
                return downloadFrom(ENDPOINTS[i], body, csv);
            } catch (SourceBusy e) {
                failures[i] = "HTTP " + e.code;
                timedOut |= e.code == 504 && e.retryAfter == 0;
                if (e.retryAfter > 0) {
                    SOURCE_READY_AT[i] = android.os.SystemClock.elapsedRealtime() + e.retryAfter;
                    earliestSource = Math.min(earliestSource, SOURCE_READY_AT[i]);
                }
            } catch (javax.net.ssl.SSLException e) {
                failures[i] = describeTlsFailure(e);
            } catch (SocketTimeoutException e) {
                failures[i] = "timeout";
                timedOut = true;
            } catch (UnknownHostException e) {
                failures[i] = "DNS lookup failed";
            } catch (MapFailure e) {
                failures[i] = e.getMessage();
            } catch (IOException e) {
                failures[i] = "network error (" + e.getClass().getSimpleName() + ")";
            }
            Log.w("RoadSigns", "Map source " + (i + 1) + ": " + failures[i]);
        }
        boolean allCooling = true;
        long now = android.os.SystemClock.elapsedRealtime();
        for (long ready : SOURCE_READY_AT) allCooling &= ready > now;
        long delay = allCooling ? Math.max(TIMEOUT_RETRY_MS + 1, earliestSource - now)
                : timedOut ? TIMEOUT_RETRY_MS : RETRY_MS;
        throw new MapFailure("Maps: " + failures[0] + " / " + failures[1], null, delay);
    }

    private long downloadFrom(String endpoint, byte[] body, File csv) throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(endpoint).openConnection();
        try {
            if (android.os.Build.VERSION.SDK_INT < 21) {
                SSLContext tls;
                boolean bundled = Conscrypt.isAvailable();
                if (bundled) {
                    tls = SSLContext.getInstance("TLS", Conscrypt.newProvider());
                } else {
                    tls = SSLContext.getInstance("TLSv1.2");
                    Log.w("RoadSigns", "Bundled map TLS provider unavailable; using platform TLS");
                }
                try (InputStream x1 = app.getResources().openRawResource(R.raw.isrg_root_x1);
                     InputStream x2 = app.getResources().openRawResource(R.raw.isrg_root_x2)) {
                    tls.init(null, new TrustManager[]{MapTrust.create(x1, x2)}, null);
                }
                connection.setSSLSocketFactory(bundled ? tls.getSocketFactory() : new KitKatTls(tls.getSocketFactory()));
            }
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(35000);
            connection.setRequestProperty("Accept-Encoding", "gzip");
            connection.setRequestProperty("User-Agent", "RoadSigns/0.6.1 (+https://github.com/BurimBasic/RoadSigns)");
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int code = connection.getResponseCode();
            if (code == 429 || code == 504 || code == 503) {
                throw new SourceBusy(code, retryAfter(connection, code));
            }
            if (code != 200) throw new MapFailure("HTTP " + code, null);
            int total = connection.getContentLength();
            if (total > MAX_DOWNLOAD) throw new MapFailure("map response too large", null);
            progress(0, total);
            try (BoundedInput wire = new BoundedInput(connection.getInputStream(), MAX_DOWNLOAD, read -> progress(read, total));
                 InputStream xml = new BoundedInput("gzip".equalsIgnoreCase(connection.getContentEncoding())
                         ? new GZIPInputStream(wire) : wire, MAX_XML);
                 BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(new BoundedCsv(new FileOutputStream(csv)), "UTF-8"))) {
                try {
                    OverpassRoadParser.parse(Xml.newPullParser(), xml, writer);
                } catch (OverpassRoadParser.AreaLimitException e) {
                    throw new MapFailure(e.getMessage(), e);
                } catch (IOException | XmlPullParserException | IllegalArgumentException e) {
                    if (e instanceof SocketTimeoutException) throw (SocketTimeoutException) e;
                    if (e instanceof javax.net.ssl.SSLException) throw (javax.net.ssl.SSLException) e;
                    Log.w("RoadSigns", "Map data failure: " + e.getClass().getSimpleName());
                    throw new MapFailure("map response incomplete or invalid", e);
                }
                return wire.readBytes();
            }
        } finally {
            connection.disconnect();
        }
    }

    private static final class BoundedCsv extends FilterOutputStream {
        private int remaining = 16 * 1024 * 1024;

        BoundedCsv(OutputStream out) { super(out); }

        @Override public void write(byte[] buffer, int offset, int count) throws IOException {
            if (count > remaining) throw new OverpassRoadParser.AreaLimitException("offline cell too large");
            out.write(buffer, offset, count);
            remaining -= count;
        }

        @Override public void write(int value) throws IOException {
            if (remaining == 0) throw new OverpassRoadParser.AreaLimitException("offline cell too large");
            out.write(value);
            remaining--;
        }
    }

    private static long retryAfter(HttpsURLConnection connection, int code) {
        String header = connection.getHeaderField("Retry-After");
        if (header != null) {
            try {
                long seconds = Long.parseLong(header);
                if (seconds > 0 && seconds <= Long.MAX_VALUE / 2000) return seconds * 1000;
            } catch (NumberFormatException ignored) {
                long until = connection.getHeaderFieldDate("Retry-After", -1);
                if (until > System.currentTimeMillis()) return until - System.currentTimeMillis();
            }
        }
        return code == 429 ? RATE_LIMIT_MS : code == 503 ? RETRY_MS : 0;
    }

    private static final class SourceBusy extends IOException {
        final int code;
        final long retryAfter;
        SourceBusy(int code, long retryAfter) {
            this.code = code;
            this.retryAfter = retryAfter;
        }
    }

    private static final class Retry {
        final long at;
        final int timeoutStep;
        Retry(long at, int timeoutStep) {
            this.at = at;
            this.timeoutStep = timeoutStep;
        }
    }

    private static final class MapFailure extends IOException {
        final long retryMs;
        MapFailure(String message, Throwable cause) { this(message, cause, RETRY_MS); }
        MapFailure(String message, Throwable cause, long retryMs) {
            super(message, cause);
            this.retryMs = retryMs;
        }
    }

    private void progress(int read, int total) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now < nextProgress && read != total) return;
        nextProgress = now + 500;
        String display = "Downloaded · " + RoadCache.formatBytes(read)
                + (total > 0 ? " / " + RoadCache.formatBytes(total) : "");
        app.getSharedPreferences(OverlayService.PREFS, 0).edit().putString(DOWNLOAD_PROGRESS, display).apply();
    }

    private interface Progress {
        void received(int bytes);
    }

    private static final class BoundedInput extends FilterInputStream {
        private final int limit;
        private final Progress progress;
        private int left;

        BoundedInput(InputStream stream, int limit) {
            this(stream, limit, null);
        }

        BoundedInput(InputStream stream, int limit, Progress progress) {
            super(stream);
            this.limit = limit;
            this.left = limit;
            this.progress = progress;
        }

        int readBytes() { return limit - left; }

        private void received(int bytes) throws IOException {
            left -= bytes;
            if (left < 0) throw new IOException("Map response too large");
            if (progress != null) progress.received(readBytes());
        }

        @Override public int read() throws IOException {
            int value = super.read();
            if (value >= 0) received(1);
            return value;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, Math.min(len, left + 1));
            if (n > 0) received(n);
            return n;
        }
    }

    private static final class KitKatTls extends SSLSocketFactory {
        private final SSLSocketFactory delegate;
        KitKatTls(SSLSocketFactory delegate) { this.delegate = delegate; }
        private Socket tls(Socket socket) {
            ((SSLSocket) socket).setEnabledProtocols(new String[]{"TLSv1.2"});
            return socket;
        }
        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
        @Override public Socket createSocket() throws IOException { return tls(delegate.createSocket()); }
        @Override public Socket createSocket(Socket s, String h, int p, boolean close) throws IOException { return tls(delegate.createSocket(s, h, p, close)); }
        @Override public Socket createSocket(String h, int p) throws IOException { return tls(delegate.createSocket(h, p)); }
        @Override public Socket createSocket(String h, int p, InetAddress a, int q) throws IOException { return tls(delegate.createSocket(h, p, a, q)); }
        @Override public Socket createSocket(InetAddress h, int p) throws IOException { return tls(delegate.createSocket(h, p)); }
        @Override public Socket createSocket(InetAddress h, int p, InetAddress a, int q) throws IOException { return tls(delegate.createSocket(h, p, a, q)); }
    }
}
