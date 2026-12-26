package io.github.burimbasic.roadsigns;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.util.Xml;
import android.util.Log;
import org.xmlpull.v1.XmlPullParser;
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
    private static final int MAX_XML = 12 * 1024 * 1024;
    private static final int MAX_ROWS = 40000;
    private static final int CACHE_TILES = 6;
    private static final long RETRY_MS = 120000;
    private static final String[] ENDPOINTS = {
            "https://overpass-api.de/api/interpreter",
            "https://overpass.private.coffee/api/interpreter"
    };
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Set<String> ACTIVE = new HashSet<>();
    private static final Map<String, Long> RETRY = new LinkedHashMap<>();
    private static long lastStart = -30000;
    private final Context app;
    private RoadStore current;
    private String currentName;

    OnlineRoads(Context context) {
        app = context.getApplicationContext();
    }

    void request(double lat, double lon) {
        MapTile tile = MapTile.at(lat, lon);
        if (tile != null) request(tile);
    }

    boolean contains(String name) {
        return app.getDatabasePath(name).isFile();
    }

    boolean retryDue(String name) {
        synchronized (ACTIVE) {
            Long retry = RETRY.get(name);
            return retry == null || android.os.SystemClock.elapsedRealtime() >= retry;
        }
    }

    boolean canPrefetch() {
        android.os.StatFs disk = new android.os.StatFs(app.getFilesDir().getAbsolutePath());
        return disk.getAvailableBytes() >= 128L * 1024 * 1024;
    }

    void request(MapTile tile) {
        if (contains(tile.name)) return;
        ConnectivityManager manager = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo network = manager == null ? null : manager.getActiveNetworkInfo();
        if (network == null || !network.isConnected()) return;
        long now = android.os.SystemClock.elapsedRealtime();
        synchronized (ACTIVE) {
            Long retry = RETRY.get(tile.name);
            if (!ACTIVE.isEmpty() || now - lastStart < 30000 || (retry != null && now < retry)) return;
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
        MapTile tile = MapTile.at(lat, lon);
        if (tile == null || !app.getDatabasePath(tile.name).isFile()) return Collections.emptyList();
        if (!tile.name.equals(currentName)) {
            close();
            current = new RoadStore(app, tile.name);
            currentName = tile.name;
            app.getDatabasePath(tile.name).setLastModified(System.currentTimeMillis());
        }
        return current.nearby(lat, lon);
    }

    void close() {
        if (current != null) current.close();
        current = null;
        currentName = null;
    }

    private void state(String value) {
        app.getSharedPreferences(OverlayService.PREFS, 0).edit().putString("auto_status", value).apply();
    }

    private static void finish(MapTile tile, long retryMs) {
        synchronized (ACTIVE) {
            ACTIVE.remove(tile.name);
            if (retryMs == 0) RETRY.remove(tile.name);
            else RETRY.put(tile.name, android.os.SystemClock.elapsedRealtime() + retryMs);
            if (RETRY.size() > 32) RETRY.remove(RETRY.keySet().iterator().next());
        }
    }

    private void fetch(MapTile tile) {
        long retry = RETRY_MS;
        String staging = tile.name + ".pending";
        File csv = null;
        try {
            state("Downloading road area…");
            csv = File.createTempFile("roadsigns-area-", ".csv", app.getCacheDir());
            download(tile, csv);
            try {
                app.deleteDatabase(staging);
                try (RoadStore store = new RoadStore(app, staging)) {
                    store.replace(new FileInputStream(csv), true);
                }
                File target = app.getDatabasePath(tile.name);
                if (!app.getDatabasePath(staging).renameTo(target)) throw new IOException("Cache publish failed");
                trim(target);
            } catch (IOException | RuntimeException e) {
                throw new MapFailure("Could not save offline map", e);
            }
            state("Area saved for offline use");
            retry = 0;
        } catch (HttpRetryException e) {
            retry = 600000;
            state("Map server busy; will retry");
        } catch (MapFailure e) {
            state(e.getMessage() + "; will retry");
        } catch (Exception e) {
            Log.w("RoadSigns", "Offline map failure: " + e.getClass().getSimpleName());
            state("Map preparation failed (" + e.getClass().getSimpleName() + "); will retry");
        } finally {
            if (csv != null) csv.delete();
            app.deleteDatabase(staging);
            finish(tile, retry);
        }
    }

    private void trim(File latest) {
        File[] files = latest.getParentFile().listFiles((dir, name) ->
                name.startsWith("auto-road-v1-") && name.endsWith(".db"));
        if (files == null || files.length <= CACHE_TILES) return;
        android.content.SharedPreferences prefs = app.getSharedPreferences(OverlayService.PREFS, 0);
        Set<String> keep = new HashSet<>(prefs.getStringSet("cover_active", Collections.emptySet()));
        keep.addAll(prefs.getStringSet("cover_ready", Collections.emptySet()));
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        int surplus = 0;
        for (File file : files) if (!keep.contains(file.getName())) surplus++;
        surplus -= CACHE_TILES;
        for (File file : files) {
            if (surplus <= 0) break;
            if (!file.equals(latest) && !keep.contains(file.getName()) && app.deleteDatabase(file.getName())) surplus--;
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

    private void download(MapTile tile, File csv) throws Exception {
        byte[] body = ("data=" + URLEncoder.encode(tile.query(), "UTF-8")).getBytes("UTF-8");
        String[] failures = new String[ENDPOINTS.length];
        int busy = 0;
        for (int i = 0; i < ENDPOINTS.length; i++) {
            try {
                downloadFrom(ENDPOINTS[i], body, csv);
                return;
            } catch (HttpRetryException e) {
                busy++;
                failures[i] = "HTTP " + e.responseCode();
            } catch (javax.net.ssl.SSLException e) {
                failures[i] = describeTlsFailure(e);
            } catch (SocketTimeoutException e) {
                failures[i] = "timeout";
            } catch (UnknownHostException e) {
                failures[i] = "DNS lookup failed";
            } catch (MapFailure e) {
                failures[i] = e.getMessage();
            } catch (IOException e) {
                failures[i] = "network error (" + e.getClass().getSimpleName() + ")";
            }
            Log.w("RoadSigns", "Map source " + (i + 1) + ": " + failures[i]);
        }
        if (busy == ENDPOINTS.length) throw new HttpRetryException("Map servers busy", 503);
        throw new MapFailure("Maps: " + failures[0] + " / " + failures[1], null);
    }

    private void downloadFrom(String endpoint, byte[] body, File csv) throws Exception {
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
            connection.setRequestProperty("User-Agent", "RoadSigns/0.1.7 (+https://github.com/BurimBasic/RoadSigns)");
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int code = connection.getResponseCode();
            if (code == 429 || code == 504 || code == 503) throw new HttpRetryException("Map server busy", code);
            if (code != 200) throw new MapFailure("HTTP " + code, null);
            if (connection.getContentLength() > MAX_DOWNLOAD) throw new MapFailure("map response too large", null);
            try (InputStream wire = new BoundedInput(connection.getInputStream(), MAX_DOWNLOAD);
                 InputStream xml = new BoundedInput("gzip".equalsIgnoreCase(connection.getContentEncoding())
                         ? new GZIPInputStream(wire) : wire, MAX_XML);
                 BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(csv), "UTF-8"))) {
                try {
                    parse(xml, writer);
                } catch (IOException | org.xmlpull.v1.XmlPullParserException | IllegalArgumentException e) {
                    if (e instanceof SocketTimeoutException) throw (SocketTimeoutException) e;
                    if (e instanceof javax.net.ssl.SSLException) throw (javax.net.ssl.SSLException) e;
                    Log.w("RoadSigns", "Map data failure: " + e.getClass().getSimpleName());
                    throw new MapFailure("map response incomplete or invalid", e);
                }
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void parse(InputStream input, BufferedWriter writer) throws Exception {
        XmlPullParser xml = Xml.newPullParser();
        xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        xml.setInput(input, null);
        writer.write("lat_a,lon_a,lat_b,lon_b,forward_kmh,backward_kmh\n");
        List<double[]> points = new ArrayList<>();
        Map<String, String> tags = new HashMap<>();
        boolean root = false;
        int count = 0;
        for (int type = xml.nextToken(); type != XmlPullParser.END_DOCUMENT; type = xml.nextToken()) {
            if (type == XmlPullParser.DOCDECL) throw new IOException("Unexpected XML doctype");
            String name = xml.getName();
            if (type == XmlPullParser.START_TAG) {
                if (xml.getDepth() == 1) {
                    if (!"osm".equals(name)) throw new IOException("Unexpected map response");
                    root = true;
                } else if ("remark".equals(name) && xml.getDepth() == 2) {
                    throw new IOException("Incomplete map response");
                } else if ("way".equals(name) && xml.getDepth() == 2) {
                    points.clear();
                    tags.clear();
                } else if (xml.getDepth() == 3 && "nd".equals(name)) {
                    String lat = xml.getAttributeValue(null, "lat");
                    String lon = xml.getAttributeValue(null, "lon");
                    if (points.size() >= 10000) throw new IOException("Way geometry too large");
                    points.add(lat == null || lon == null ? null :
                            new double[]{Double.parseDouble(lat), Double.parseDouble(lon)});
                } else if (xml.getDepth() == 3 && "tag".equals(name)) {
                    tags.put(xml.getAttributeValue(null, "k"), xml.getAttributeValue(null, "v"));
                }
            } else if (type == XmlPullParser.END_TAG && xml.getDepth() == 2 && "way".equals(name)) {
                if ("yes".equals(tags.get("area"))) continue;
                int[] limits = OsmLimits.forWay(tags);
                for (int i = 1; i < points.size(); i++) {
                    double[] a = points.get(i - 1);
                    double[] b = points.get(i);
                    if (a == null || b == null) continue;
                    double dy = b[0] - a[0], dx = b[1] - a[1];
                    if ((dx == 0 && dy == 0) || Math.abs(dx) >= 180) continue;
                    int parts = (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dy)) / 0.008);
                    double y = a[0], x = a[1];
                    for (int j = 1; j <= parts; j++) {
                        if (++count > MAX_ROWS) throw new IOException("Map area too large");
                        double nextY = j == parts ? b[0] : a[0] + dy * j / parts;
                        double nextX = j == parts ? b[1] : a[1] + dx * j / parts;
                        writer.write(y + "," + x + "," + nextY + "," + nextX + ","
                                + limits[0] + "," + limits[1] + "\n");
                        y = nextY;
                        x = nextX;
                    }
                }
            }
        }
        if (!root) throw new IOException("Missing map response");
    }

    private static final class MapFailure extends IOException {
        MapFailure(String message, Throwable cause) { super(message, cause); }
    }

    private static final class BoundedInput extends FilterInputStream {
        private int left;
        BoundedInput(InputStream stream, int limit) { super(stream); left = limit; }
        @Override public int read() throws IOException {
            int value = super.read();
            if (value >= 0 && --left < 0) throw new IOException("Map response too large");
            return value;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, Math.min(len, left + 1));
            if (n > 0 && (left -= n) < 0) throw new IOException("Map response too large");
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
