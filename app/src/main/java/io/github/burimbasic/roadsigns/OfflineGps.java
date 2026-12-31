package io.github.burimbasic.roadsigns;

/** Only for selecting a download area. Displayed speed limits use RoadMatcher. */
final class OfflineGps {
    private static final long MAX_AGE_MS = 20000;
    private static final float MAX_ACCURACY_M = 100;

    static String waitingReason(boolean hasFix, long ageMs, boolean hasAccuracy, float accuracy) {
        if (!hasFix) return "Offline area: no GPS position received";
        if (ageMs < 0 || ageMs > MAX_AGE_MS) return "Offline area: waiting for a fresh GPS position";
        if (!hasAccuracy || !(accuracy > 0) || Float.isInfinite(accuracy)) {
            return "Offline area: GPS accuracy unavailable";
        }
        if (accuracy > MAX_ACCURACY_M) {
            return "Offline area: GPS accuracy ±" + Math.round(accuracy) + " m; need 100 m or better";
        }
        return null;
    }

    private OfflineGps() {}
}
