package io.github.burimbasic.roadsigns;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Xml;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;

/** Nonblocking weather and city traffic feeds. State is owned by the service's main thread. */
final class LiveConditions {
    static final String SHOW_WEATHER = "live_weather";
    static final String SHOW_TRAFFIC = "live_traffic";
    static final String TRAFFIC_URL = "live_traffic_url";

    private static final String WEATHER_URL = "https://api.open-meteo.com/v1/forecast";
    private static final String CITY_FEED = "https://" + RoadHttps.YANDEX_TRAFFIC_HOST + "/bar/reginfo.xml?region=";
    private static final int MAX_BYTES = 8192;
    private static final long RETRY_MS = 60_000;
    private static final long POLL_MS = 300_000;
    private static final ExecutorService NETWORK = Executors.newFixedThreadPool(2);

    private final Context app;
    private final SharedPreferences prefs;
    private final Handler handler;
    private final Source<LiveBadge.Weather> weather = new Source<>(5_000, LiveBadge.WEATHER_MAX_AGE_SECONDS);
    private final Source<Integer> traffic = new Source<>(2_000, LiveBadge.TRAFFIC_MAX_AGE_SECONDS);
    private boolean closed;
    private double lat = Double.NaN, lon = Double.NaN;
    private long positionAt;
    private boolean connected;
    private TrafficCities cities;
    private boolean citiesLoaded;
    private int city;

    LiveConditions(Context app, SharedPreferences prefs, Handler handler) {
        this.app = app.getApplicationContext();
        this.prefs = prefs;
        this.handler = handler;
    }

    void update(double latitude, double longitude) {
        if (!(Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180)) return;
        lat = latitude;
        lon = longitude;
        positionAt = SystemClock.elapsedRealtime();
        ConnectivityManager manager = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo network = manager == null ? null : manager.getActiveNetworkInfo();
        connected = network != null && network.isConnected();
        if (!connected) return;
        if (prefs.getBoolean(SHOW_WEATHER, true)) {
            schedule(weather, WEATHER_URL, null,
                    "&current=temperature_2m,weather_code,is_day&temperature_unit=celsius&timeformat=unixtime&forecast_days=1",
                    LiveConditions::parseWeather);
        }
        String endpoint = prefs.getString(TRAFFIC_URL, "");
        if (!prefs.getBoolean(SHOW_TRAFFIC, true)) return;
        if (!endpoint.isEmpty() && validTrafficUrl(endpoint)) {
            city = 0;
            schedule(traffic, endpoint, null, "", LiveConditions::parseTraffic);
        } else if (endpoint.isEmpty()) {
            city = regionAt(lat, lon);
            if (city != 0) {
                int region = city;
                String cityUrl = CITY_FEED + region;
                schedule(traffic, cityUrl, cityUrl, "",
                        (content, url, latitudeAtRequest, longitudeAtRequest) ->
                                parseCity(content, url, latitudeAtRequest, longitudeAtRequest, region));
            }
        }
    }

    private int regionAt(double latitude, double longitude) {
        if (!citiesLoaded) {
            citiesLoaded = true;
            try {
                cities = TrafficCities.read(app.getResources().openRawResource(R.raw.traffic_cities));
            } catch (IOException | RuntimeException ignored) {
                // A missing boundary file cannot make a different city authoritative.
            }
        }
        return cities == null ? 0 : cities.regionAt(latitude, longitude);
    }

    LiveBadge.Weather weather() {
        return prefs.getBoolean(SHOW_WEATHER, true) ? current(weather, WEATHER_URL, false) : null;
    }

    int level() {
        if (!prefs.getBoolean(SHOW_TRAFFIC, true)) return LiveBadge.NO_TRAFFIC;
        String endpoint = prefs.getString(TRAFFIC_URL, "");
        boolean cityWide = endpoint.isEmpty();
        if (cityWide && city == 0) return LiveBadge.NO_TRAFFIC;
        Integer value = current(traffic, cityWide ? CITY_FEED + city : endpoint, cityWide);
        return value == null ? LiveBadge.NO_TRAFFIC : value;
    }

    void close() { closed = true; }

    private <T> T current(Source<T> source, String endpoint, boolean cityWide) {
        Record<T> saved = source.cached;
        if (!connected || SystemClock.elapsedRealtime() - positionAt > 10_000 || saved == null
                || !endpoint.equals(saved.endpoint) || !LiveBadge.fresh(saved.observed, nowSeconds(), source.maxAge)
                || (!cityWide && RoadMatcher.distance(lat, lon, saved.lat, saved.lon) > source.rangeMeters)) return null;
        return saved.value;
    }

    private <T> void schedule(Source<T> source, String endpoint, String fixedUrl,
            String extraQuery, Parser<T> parser) {
        long now = SystemClock.elapsedRealtime();
        if (source.busy || (endpoint.equals(source.requested) && now < source.nextAt)) return;
        source.busy = true;
        source.requested = endpoint;
        double queryLat = Math.round(lat * 100) / 100.0;
        double queryLon = Math.round(lon * 100) / 100.0;
        String params = String.format(Locale.ROOT, "latitude=%.2f&longitude=%.2f", queryLat, queryLon);
        String url = fixedUrl == null ? endpoint + (endpoint.contains("?") ? "&" : "?") + params + extraQuery : fixedUrl;
        NETWORK.execute(() -> {
            Record<T> fresh = null;
            boolean responseRead = false;
            try {
                Record<T> parsed = parser.parse(readBody(url), endpoint, queryLat, queryLon);
                responseRead = true;
                if (parsed != null && LiveBadge.fresh(parsed.observed, nowSeconds(), source.maxAge)) fresh = parsed;
            } catch (Exception ignored) {
                // Leave previous data available only while it is still fresh and local.
            }
            Record<T> received = fresh;
            boolean successful = responseRead;
            handler.post(() -> {
                if (closed) return;
                source.busy = false;
                source.nextAt = SystemClock.elapsedRealtime() + (successful ? POLL_MS : RETRY_MS);
                if (successful) source.cached = received;
            });
        });
    }

    static boolean validTrafficUrl(String value) {
        if (value.isEmpty()) return true;
        try {
            URI uri = new URI(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getUserInfo() == null && uri.getFragment() == null;
        } catch (Exception e) {
            return false;
        }
    }

    private String readBody(String address) throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(address).openConnection();
        try {
            RoadHttps.configure(app, connection);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(7000);
            connection.setRequestProperty("Accept", "application/json, application/xml, text/xml");
            connection.setRequestProperty("User-Agent", "RoadSigns/0.6.4 (+https://github.com/BurimBasic/RoadSigns)");
            if (connection.getResponseCode() != 200) throw new IOException("Feed unavailable");
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] block = new byte[1024];
                int read;
                while ((read = input.read(block)) != -1) {
                    if (output.size() + read > MAX_BYTES) throw new IOException("Feed response too large");
                    output.write(block, 0, read);
                }
                return output.toString("UTF-8");
            }
        } finally {
            connection.disconnect();
        }
    }

    private static Record<LiveBadge.Weather> parseWeather(String data, String endpoint, double lat, double lon) throws Exception {
        JSONObject current = new JSONObject(data).getJSONObject("current");
        int code = integer(current, "weather_code"), day = integer(current, "is_day");
        if (day != 0 && day != 1) throw new IOException("Invalid daylight state");
        Object temperature = current.get("temperature_2m");
        if (!(temperature instanceof Number)) throw new IOException("Invalid temperature");
        LiveBadge.Weather value = new LiveBadge.Weather(((Number) temperature).doubleValue(), code, day == 1);
        return new Record<>(value, endpoint, lat, lon, epoch(current, "time"));
    }

    private static Record<Integer> parseTraffic(String content, String endpoint, double lat, double lon) throws Exception {
        JSONObject data = new JSONObject(content);
        int value = integer(data, "level");
        if (!LiveBadge.validTraffic(value)) throw new IOException("Invalid congestion level");
        return new Record<>(value, endpoint, lat, lon, epoch(data, "observed_at"));
    }

    private static Record<Integer> parseCity(String content, String endpoint, double lat, double lon, int region) throws Exception {
        TrafficXml.Report report = TrafficXml.read(Xml.newPullParser(), content, region);
        return report == null ? null : new Record<>(report.level, endpoint, lat, lon, report.observed);
    }

    private static long nowSeconds() { return System.currentTimeMillis() / 1000; }

    private static int integer(JSONObject data, String field) throws Exception {
        Object raw = data.get(field);
        if (!(raw instanceof Number)) throw new IOException("Expected an integer");
        double value = ((Number) raw).doubleValue();
        int integer = ((Number) raw).intValue();
        if (value != integer) throw new IOException("Expected an integer");
        return integer;
    }

    private static long epoch(JSONObject data, String field) throws Exception {
        Object raw = data.get(field);
        if (!(raw instanceof Number)) throw new IOException("Expected a Unix timestamp");
        long seconds = ((Number) raw).longValue();
        if (seconds != ((Number) raw).doubleValue()) throw new IOException("Expected whole seconds");
        return seconds;
    }

    private interface Parser<T> {
        Record<T> parse(String data, String endpoint, double lat, double lon) throws Exception;
    }

    private static final class Record<T> {
        final T value;
        final String endpoint;
        final double lat, lon;
        final long observed;
        Record(T value, String endpoint, double lat, double lon, long observed) {
            this.value = value;
            this.endpoint = endpoint;
            this.lat = lat;
            this.lon = lon;
            this.observed = observed;
        }
    }

    private static final class Source<T> {
        final double rangeMeters;
        final long maxAge;
        long nextAt;
        boolean busy;
        String requested = "";
        Record<T> cached;
        Source(double rangeMeters, long maxAge) {
            this.rangeMeters = rangeMeters;
            this.maxAge = maxAge;
        }
    }
}
