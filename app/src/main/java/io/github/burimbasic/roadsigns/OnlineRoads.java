package io.github.burimbasic.roadsigns;

import android.content.Context;
import android.util.Xml;
import android.util.Log;
import org.xmlpull.v1.XmlPullParserException;

import javax.net.ssl.HttpsURLConnection;
import java.security.cert.CertificateException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

final class OnlineRoads {
    private static final int MAX_GZIP_DOWNLOAD = 8 * 1024 * 1024;
    private static final int MAX_XML = 32 * 1024 * 1024;
    static final String DOWNLOAD_PROGRESS = "road_download_progress";
    static final String LAST_DOWNLOAD = "road_last_download_bytes";
    private static final long RETRY_MS = 5000;
    private static final long SAVE_RETRY_MS = 30000;
    private static final long RATE_LIMIT_MS = 600000;
    private static final String[] HOSTS = {"Dresel", "VK Maps", "Private.coffee"};
    private static final String[] ENDPOINTS = {
            "https://ovp.dresel.systems/api/interpreter",
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
            "https://overpass.private.coffee/api/interpreter"
    };
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final ExecutorService DISCONNECT = Executors.newSingleThreadExecutor();
    private static final ExecutorService MIRRORS = Executors.newFixedThreadPool(2);
    private static final Set<String> ACTIVE = new HashSet<>();
    private static final Map<String, Long> RETRY = new LinkedHashMap<>();
    // Mirror coordination runs on the single map worker.
    private static final long[] SOURCE_READY_AT = new long[ENDPOINTS.length];
    private static int preferredSource;
    private static long lastStart = -RETRY_MS;
    private final Context app;
    private static volatile boolean backgroundSpace = true;
    private final RoadCache cache;
    private RoadStore current;
    private String currentName;

    OnlineRoads(Context context) {
        app = context.getApplicationContext();
        cache = new RoadCache(app);
    }

    private boolean contains(String name) {
        return app.getDatabasePath(cache.bestName(name)).isFile();
    }

    boolean containsCurrentData(String name) {
        return app.getDatabasePath(RoadCache.currentName(name)).isFile();
    }

    long storedBytes(String name) {
        return app.getDatabasePath(RoadCache.currentName(name)).length();
    }

    boolean hasBackgroundSpace() {
        return backgroundSpace;
    }

    boolean retryDue(String name) {
        synchronized (ACTIVE) {
            Long retry = RETRY.get(name);
            return retry == null || android.os.SystemClock.elapsedRealtime() >= retry;
        }
    }

    void maintainCache() {
        WORKER.execute(() -> {
            synchronized (RoadCache.LOCK) {
                cache.cleanStaging();
                cache.makeRoom(0, 0, null);
                backgroundSpace = cache.hasPrefetchSpace();
            }
        });
    }

    // Called after the asynchronous connectivity snapshot confirms a connection.
    void request(MapTile tile) {
        if (containsCurrentData(tile.name)) return;
        long now = android.os.SystemClock.elapsedRealtime();
        synchronized (ACTIVE) {
            Long retry = RETRY.get(tile.name);
            if (!ACTIVE.isEmpty() || now - lastStart < RETRY_MS || (retry != null && now < retry)) return;
            ACTIVE.add(tile.name);
            lastStart = now;
        }
        try {
            WORKER.execute(() -> fetch(tile));
        } catch (RuntimeException e) {
            finish(tile, RETRY_MS);
        }
    }

    /** Null means the cache has no cell covering this position. */
    List<RoadMatcher.Segment> cachedNearby(double lat, double lon) {
        synchronized (RoadCache.LOCK) {
            MapTile tile = MapTile.cachedAt(lat, lon, this::contains);
            if (tile == null) {
                close();
                return null;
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

    List<RoadLabels.Address> cachedAddresses(double lat, double lon, String street) {
        synchronized (RoadCache.LOCK) {
            return current == null ? java.util.Collections.emptyList() : current.nearbyAddresses(lat, lon, street);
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
            RETRY.remove(tile.name);
            if (retryMs != 0) RETRY.put(tile.name, android.os.SystemClock.elapsedRealtime() + retryMs);
            if (RETRY.size() > 128) RETRY.remove(RETRY.keySet().iterator().next());
        }
    }

    private void fetch(MapTile tile) {
        long retry = SAVE_RETRY_MS;
        File csv = null;
        try {
            synchronized (RoadCache.LOCK) {
                String blocked = cache.makeRoom(0, RoadCache.STAGING_SPACE, cache.bestName(tile.name));
                if (blocked != null) {
                    state(blocked);
                    return;
                }
            }
            csv = File.createTempFile("roadsigns-area-", ".csv", app.getCacheDir());
            long downloaded = download(tile, csv);
            transferFinished("Saving road area…");
            String blocked;
            try (InputStream input = new FileInputStream(csv)) {
                blocked = saveCell(tile.name, input);
            }
            if (blocked != null) {
                state(blocked);
                return;
            }
            app.getSharedPreferences(OverlayService.PREFS, 0).edit().putLong(LAST_DOWNLOAD, downloaded).apply();
            state("Area saved for offline use · " + HOSTS[preferredSource]);
            retry = 0;
        } catch (MapFailure e) {
            retry = e.retryMs;
            transferFinished(e.getMessage() + "; will retry");
        } catch (Exception e) {
            Log.w("RoadSigns", "Offline map failure: " + e.getClass().getSimpleName());
            transferFinished("Map preparation failed (" + e.getClass().getSimpleName() + "); will retry");
        } finally {
            if (csv != null) csv.delete();
            app.getSharedPreferences(OverlayService.PREFS, 0).edit().remove(DOWNLOAD_PROGRESS).apply();
            finish(tile, retry);
        }
    }

    private void transferFinished(String status) {
        app.getSharedPreferences(OverlayService.PREFS, 0).edit()
                .putString("auto_status", status).remove(DOWNLOAD_PROGRESS).apply();
    }

    private String saveCell(String name, InputStream input) throws IOException {
        String targetName = RoadCache.currentName(name);
        String staging = targetName + ".pending";
        try {
            app.deleteDatabase(staging);
            try (RoadStore store = new RoadStore(app, staging)) {
                store.getWritableDatabase().setMaximumSize(RoadCache.MAX_TILE_BYTES);
                store.replace(input, true);
            }
            synchronized (RoadCache.LOCK) {
                File pending = app.getDatabasePath(staging);
                String previous = cache.bestName(name);
                String blocked = cache.makeRoom(pending.length(), 0, previous);
                if (blocked != null) return blocked;
                if (!pending.renameTo(app.getDatabasePath(targetName))) throw new IOException("Cache publish failed");
                if (previous.equals(currentName)) close();
                cache.makeRoom(0, 0, null);
                backgroundSpace = cache.hasPrefetchSpace();
                return null;
            }
        } catch (IOException | RuntimeException e) {
            throw new MapFailure("Could not save offline map", e, SAVE_RETRY_MS);
        } finally {
            app.deleteDatabase(staging);
        }
    }

    void installBundledCells() {
        WORKER.execute(() -> {
            try {
                // AAPT expands assets ending in .gz while packaging them.
                String suffix = ".csv.gz.asset";
                for (String file : app.getAssets().list("offline")) {
                    if (!file.endsWith(suffix)) continue;
                    String name = file.substring(0, file.length() - suffix.length());
                    if (!name.matches("auto-road-v1-[0-9]+-[0-9]+[.]db")) continue;
                    if (containsCurrentData(name)) continue;
                    synchronized (RoadCache.LOCK) {
                        String blocked = cache.makeRoom(0, RoadCache.STAGING_SPACE, cache.bestName(name));
                        if (blocked != null) {
                            state(blocked);
                            return;
                        }
                    }
                    try (InputStream data = new BoundedInput(new GZIPInputStream(
                            app.getAssets().open("offline/" + file)), 16 * 1024 * 1024)) {
                        String blocked = saveCell(name, data);
                        if (blocked != null) {
                            state(blocked);
                            return;
                        }
                    }
                    state("Bundled offline maps installed");
                }
            } catch (IOException | RuntimeException e) {
                Log.w("RoadSigns", "Bundled map import failed", e);
                state("Could not install bundled offline maps");
            }
        });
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
        CompletionService<Attempt> completion = new ExecutorCompletionService<>(MIRRORS);
        List<Attempt> attempts = new ArrayList<>();
        Queue<Integer> remaining = new ArrayDeque<>();
        List<String> failures = new ArrayList<>();
        long earliestSource = Long.MAX_VALUE;
        long now = android.os.SystemClock.elapsedRealtime();
        for (int step = 0; step < ENDPOINTS.length; step++) {
            int source = (preferredSource + step) % ENDPOINTS.length;
            if (now >= SOURCE_READY_AT[source]) remaining.add(source);
            else earliestSource = Math.min(earliestSource, SOURCE_READY_AT[source]);
        }
        try {
            if (!remaining.isEmpty()) {
                startMirror(remaining.remove(), body, attempts, completion);
                long hedgeAt = now + RETRY_MS;
                int pending = 1;
                while (pending != 0) {
                    Future<Attempt> done;
                    if (attempts.size() == 1 && !remaining.isEmpty()) {
                        long pause = Math.max(0, hedgeAt - android.os.SystemClock.elapsedRealtime());
                        done = completion.poll(pause, TimeUnit.MILLISECONDS);
                        if (done == null) {
                            startMirror(remaining.remove(), body, attempts, completion);
                            pending++;
                            continue;
                        }
                    } else {
                        done = completion.take();
                    }
                    pending--;
                    Attempt result = done.get();
                    if (result.failure == null) {
                        if (!result.file.renameTo(csv)) throw new IOException("Mirror result could not be staged");
                        preferredSource = result.source;
                        return result.bytes;
                    }
                    failures.add(HOSTS[result.source] + " " + result.failure);
                    SOURCE_READY_AT[result.source] = android.os.SystemClock.elapsedRealtime() + result.cooldown;
                    Log.w("RoadSigns", failures.get(failures.size() - 1));
                    if (!remaining.isEmpty()) {
                        if (attempts.size() == 1) {
                            long pause = hedgeAt - android.os.SystemClock.elapsedRealtime();
                            if (pause > 0) Thread.sleep(pause);
                        }
                        startMirror(remaining.remove(), body, attempts, completion);
                        pending++;
                    }
                }
            }
            long wait = failures.isEmpty() && earliestSource != Long.MAX_VALUE
                    ? Math.max(RETRY_MS, earliestSource - now) : RETRY_MS;
            throw new MapFailure(failures.isEmpty() ? "Maps: waiting for a source"
                    : "Maps: " + android.text.TextUtils.join(" / ", failures), null, wait);
        } finally {
            for (Attempt attempt : attempts) attempt.cancel();
        }
    }

    private void startMirror(int source, byte[] body, List<Attempt> attempts,
            CompletionService<Attempt> completion) throws IOException {
        Attempt attempt = new Attempt(source, File.createTempFile("roadsigns-mirror-", ".csv", app.getCacheDir()));
        attempts.add(attempt);
        attempt.future = completion.submit(() -> {
            try {
                attempt.bytes = downloadFrom(attempt, body);
            } catch (SourceBusy e) {
                attempt.failure = "HTTP " + e.code;
                attempt.cooldown = Math.max(RETRY_MS, e.retryAfter);
            } catch (javax.net.ssl.SSLException e) {
                attempt.failure = describeTlsFailure(e);
                attempt.cooldown = SAVE_RETRY_MS;
            } catch (SocketTimeoutException e) {
                attempt.failure = "timeout";
            } catch (UnknownHostException e) {
                attempt.failure = "DNS lookup failed";
            } catch (MapFailure e) {
                attempt.failure = e.getMessage();
                attempt.cooldown = e.retryMs;
            } catch (IOException e) {
                attempt.failure = "network error (" + e.getClass().getSimpleName() + ")";
            } catch (Exception e) {
                attempt.failure = "map connection failed (" + e.getClass().getSimpleName() + ")";
                attempt.cooldown = SAVE_RETRY_MS;
            } finally {
                if (attempt.cancelled) attempt.file.delete();
            }
            return attempt;
        });
    }

    private final class Attempt {
        final int source;
        final File file;
        Future<Attempt> future;
        volatile HttpsURLConnection connection;
        volatile boolean cancelled;
        volatile long nextProgress;
        long bytes, cooldown = RETRY_MS;
        String failure;

        Attempt(int source, File file) {
            this.source = source;
            this.file = file;
        }

        synchronized void cancel() {
            cancelled = true;
            if (future != null) future.cancel(true);
            HttpsURLConnection socket = connection;
            if (socket != null && (future == null || future.isCancelled())) {
                // disconnect() can block with older TLS providers.
                DISCONNECT.execute(socket::disconnect);
            }
            file.delete();
        }

        synchronized void progress(int read, int total) throws InterruptedIOException {
            if (cancelled) throw new InterruptedIOException("Other source completed");
            long now = android.os.SystemClock.elapsedRealtime();
            if (now < nextProgress && read != total) return;
            nextProgress = now + 500;
            String display = HOSTS[source] + " · receiving " + RoadCache.formatBytes(read)
                    + (total > 0 ? " / " + RoadCache.formatBytes(total) : "");
            app.getSharedPreferences(OverlayService.PREFS, 0).edit().putString(DOWNLOAD_PROGRESS, display).apply();
        }
    }

    private long downloadFrom(Attempt attempt, byte[] body) throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(ENDPOINTS[attempt.source]).openConnection();
        attempt.connection = connection;
        try {
            if (attempt.cancelled) throw new InterruptedIOException("Other source completed");
            RoadHttps.configure(app, connection);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(38000);
            connection.setRequestProperty("Accept-Encoding", "gzip");
            connection.setRequestProperty("User-Agent", "RoadSigns/0.7.0 (+https://github.com/BurimBasic/RoadSigns)");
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
            String encoding = connection.getContentEncoding();
            boolean gzip = "gzip".equalsIgnoreCase(encoding);
            if (!gzip && encoding != null && !encoding.isEmpty() && !"identity".equalsIgnoreCase(encoding)) {
                throw new MapFailure("unsupported map compression", null);
            }
            // Some mirrors ignore Accept-Encoding. Uncompressed XML already has its own cap.
            int wireLimit = gzip ? MAX_GZIP_DOWNLOAD : MAX_XML;
            String wireError = gzip ? "compressed map exceeds 8 MiB" : "map XML exceeds 32 MiB";
            int total = connection.getContentLength();
            if (total > wireLimit) throw new MapFailure(wireError, null);
            attempt.progress(0, total);
            try (BoundedInput wire = new BoundedInput(connection.getInputStream(), wireLimit, wireError,
                         read -> attempt.progress(read, total));
                 InputStream expanded = gzip ? new BoundedInput(new GZIPInputStream(wire), MAX_XML,
                         "expanded map XML exceeds 32 MiB", null) : null;
                 BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(new BoundedCsv(new FileOutputStream(attempt.file)), "UTF-8"))) {
                try {
                    OverpassRoadParser.parse(Xml.newPullParser(), expanded == null ? wire : expanded, writer, true);
                } catch (OverpassRoadParser.AreaLimitException e) {
                    throw new MapFailure(e.getMessage(), e);
                } catch (OverpassRoadParser.ResponseException e) {
                    throw new MapFailure(e.getMessage(), e);
                } catch (XmlPullParserException | IllegalArgumentException e) {
                    throw new MapFailure("invalid map XML", e);
                } catch (EOFException e) {
                    throw new MapFailure("truncated map response", e);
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
        return code == 429 ? RATE_LIMIT_MS : 0;
    }

    private static final class SourceBusy extends IOException {
        final int code;
        final long retryAfter;
        SourceBusy(int code, long retryAfter) {
            this.code = code;
            this.retryAfter = retryAfter;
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

    private interface Progress {
        void received(int bytes) throws IOException;
    }

    private static final class BoundedInput extends FilterInputStream {
        private final int limit;
        private final Progress progress;
        private final String limitError;
        private int left;

        BoundedInput(InputStream stream, int limit) {
            this(stream, limit, "offline map exceeds import limit", null);
        }

        BoundedInput(InputStream stream, int limit, String limitError, Progress progress) {
            super(stream);
            this.limit = limit;
            this.left = limit;
            this.limitError = limitError;
            this.progress = progress;
        }

        int readBytes() { return limit - left; }

        private void received(int bytes) throws IOException {
            left -= bytes;
            if (left < 0) throw new MapFailure(limitError, null);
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

}
