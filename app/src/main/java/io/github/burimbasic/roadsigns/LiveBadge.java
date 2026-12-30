package io.github.burimbasic.roadsigns;

final class LiveBadge {
    static final int NO_TRAFFIC = -1;
    static final int WIFI_DISCONNECTED = 0;
    static final long WEATHER_MAX_AGE_SECONDS = 30 * 60;
    static final long TRAFFIC_MAX_AGE_SECONDS = 10 * 60;
    static final int GREEN = 0xff63cf79, YELLOW = 0xffffce59, RED = 0xffec5459;

    enum ConnectionIcon { HIDDEN, TRAFFIC, WIFI }
    enum LimitIcon { NONE, CAMERA, TOLL }

    static LimitIcon limitIcon(boolean camera, boolean toll, boolean hasSpeedLimit) {
        if (camera) return LimitIcon.CAMERA;
        return toll && hasSpeedLimit ? LimitIcon.TOLL : LimitIcon.NONE;
    }

    enum Icon { SUN, MOON, CLOUD, FOG, RAIN, SNOW, STORM }

    static final class Weather {
        final Icon icon;
        final String degrees;

        Weather(double temperature, int code, boolean day) {
            if (!(temperature >= -100 && temperature <= 75)) throw new IllegalArgumentException("Invalid Celsius temperature");
            icon = weatherIcon(code, day);
            degrees = Integer.toString((int) Math.round(temperature)).replace('-', '−') + "°C";
        }
    }

    static Icon weatherIcon(int code, boolean day) {
        if (code == 0) return day ? Icon.SUN : Icon.MOON;
        if (code >= 1 && code <= 3) return Icon.CLOUD;
        if (code == 45 || code == 48) return Icon.FOG;
        if (code == 71 || code == 73 || code == 75 || code == 77 || code == 85 || code == 86) return Icon.SNOW;
        if (code == 95 || code == 96 || code == 99) return Icon.STORM;
        if (code == 51 || code == 53 || code == 55 || code == 56 || code == 57 || code == 61
                || code == 63 || code == 65 || code == 66 || code == 67 || code == 80 || code == 81 || code == 82) return Icon.RAIN;
        throw new IllegalArgumentException("Unknown weather code");
    }

    static boolean validTraffic(int level) { return level >= 0 && level <= 10; }

    static ConnectionIcon connectionIcon(boolean speedVisible, int traffic) {
        if (!speedVisible) return ConnectionIcon.HIDDEN;
        return validTraffic(traffic) ? ConnectionIcon.TRAFFIC : ConnectionIcon.WIFI;
    }

    static int wifiLevel(boolean connected, int rssi) {
        if (!connected || rssi <= -127 || rssi >= 0) return WIFI_DISCONNECTED;
        if (rssi >= -60) return 3;
        return rssi >= -72 ? 2 : 1;
    }

    static int congestionColor(int level) {
        return level <= 3 ? GREEN : level <= 6 ? YELLOW : RED;
    }

    static boolean fresh(long observedSeconds, long nowSeconds, long maxAge) {
        return observedSeconds > 0 && observedSeconds <= nowSeconds + 300 && observedSeconds >= nowSeconds - maxAge;
    }

    static float fit(int signSize, float naturalWidth) {
        return Math.max(0, Math.min(1f, (signSize - 2f) / naturalWidth));
    }

    private LiveBadge() {}
}
