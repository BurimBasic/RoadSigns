package io.github.burimbasic.roadsigns;

public final class LiveBadgeTest {
    private static void expect(boolean good, String reason) {
        if (!good) throw new AssertionError(reason);
    }

    public static void main(String[] args) {
        expect(LiveBadge.validTraffic(0) && LiveBadge.validTraffic(10), "endpoints of scale");
        expect(!LiveBadge.validTraffic(-1) && !LiveBadge.validTraffic(11), "outside scale");
        expect(LiveBadge.connectionIcon(true, LiveBadge.NO_TRAFFIC) == LiveBadge.ConnectionIcon.WIFI,
                "Wi-Fi replaces missing traffic");
        expect(LiveBadge.connectionIcon(true, 0) == LiveBadge.ConnectionIcon.TRAFFIC
                && LiveBadge.connectionIcon(true, 10) == LiveBadge.ConnectionIcon.TRAFFIC,
                "Valid traffic, including zero, takes precedence");
        expect(LiveBadge.connectionIcon(false, 0) == LiveBadge.ConnectionIcon.HIDDEN
                && LiveBadge.connectionIcon(false, LiveBadge.NO_TRAFFIC) == LiveBadge.ConnectionIcon.HIDDEN,
                "Hide conditions with the current speed");
        expect(LiveBadge.wifiLevel(false, -45) == LiveBadge.WIFI_DISCONNECTED
                && LiveBadge.wifiLevel(true, -127) == LiveBadge.WIFI_DISCONNECTED
                && LiveBadge.wifiLevel(true, -90) == 1
                && LiveBadge.wifiLevel(true, -66) == 2
                && LiveBadge.wifiLevel(true, -50) == 3, "Disconnected, weak, fair, and strong Wi-Fi");
        expect(LiveBadge.congestionColor(2) == LiveBadge.GREEN
                && LiveBadge.congestionColor(6) == LiveBadge.YELLOW
                && LiveBadge.congestionColor(9) == LiveBadge.RED, "color progression");
        LiveBadge.Weather snow = new LiveBadge.Weather(-2.6, 73, true);
        expect(snow.icon == LiveBadge.Icon.SNOW && "−3°C".equals(snow.degrees), "snow and Celsius rounding");
        expect(new LiveBadge.Weather(4, 0, false).icon == LiveBadge.Icon.MOON, "clear overnight");
        expect(new LiveBadge.Weather(5.4, 81, true).icon == LiveBadge.Icon.RAIN, "rain showers");
        expect(new LiveBadge.Weather(17, 99, true).icon == LiveBadge.Icon.STORM, "storm");
        long now = 1798441800;
        expect(LiveBadge.fresh(now - 600, now, LiveBadge.TRAFFIC_MAX_AGE_SECONDS)
                && !LiveBadge.fresh(now - 601, now, LiveBadge.TRAFFIC_MAX_AGE_SECONDS), "stale traffic");
        expect(LiveBadge.fresh(now - 1800, now, LiveBadge.WEATHER_MAX_AGE_SECONDS)
                && !LiveBadge.fresh(now + 301, now, LiveBadge.WEATHER_MAX_AGE_SECONDS), "weather time bounds");
        for (int size : new int[]{36, 80, 200}) {
            for (float natural : new float[]{20, size, size * 2f, size * 4f}) {
                float scale = LiveBadge.fit(size, natural);
                expect(scale > 0 && scale <= 1 && scale * natural <= size - 2f + .001f,
                        "indicator clipped to actual circle width");
            }
        }
        System.out.println("Live indicator bounds, weather codes, traffic color and data expiry passed");
    }
}
