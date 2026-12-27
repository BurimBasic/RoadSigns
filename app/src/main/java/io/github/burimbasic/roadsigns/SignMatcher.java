package io.github.burimbasic.roadsigns;

import java.util.List;

/** Conservative point-sign association; never infers a continuing speed limit. */
public final class SignMatcher {
    public static final double MAX_RANGE = 90, MAX_LATERAL = 12, MAX_ACCURACY = 15;
    private static final double METERS = 111195.0;
    public static final class Sign {
        public final double lat, lon, approach;
        public final int limit;
        public Sign(double lat, double lon, double approach, int limit) {
            if (!(lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180
                    && approach >= 0 && approach < 360 && limit >= 5 && limit <= 130 && limit % 5 == 0))
                throw new IllegalArgumentException("Invalid road sign");
            this.lat = lat; this.lon = lon; this.approach = approach; this.limit = limit;
        }
    }
    public static final class Fix {
        public final double lat, lon, heading, speed, accuracy;
        public final long ageMs;
        public Fix(double lat, double lon, double heading, double speed, double accuracy, long ageMs) {
            this.lat = lat; this.lon = lon; this.heading = heading; this.speed = speed;
            this.accuracy = accuracy; this.ageMs = ageMs;
        }
    }
    private static double angle(double a, double b) {
        return Math.abs(((a - b + 540) % 360) - 180);
    }
    public static Sign match(Fix fix, List<Sign> signs) {
        return match(fix, signs, MAX_ACCURACY);
    }

    static Sign match(Fix fix, List<Sign> signs, double maxAccuracy) {
        if (!(fix.lat >= -90 && fix.lat <= 90 && fix.lon >= -180 && fix.lon <= 180 &&
              fix.heading >= 0 && fix.heading < 360 && fix.speed * 3.6 >= DriveDisplay.START_KMH &&
              fix.accuracy > 0 && fix.accuracy <= maxAccuracy && fix.ageMs >= 0 && fix.ageMs <= 3000)) return null;
        Sign best = null;
        double nearest = MAX_RANGE;
        for (Sign sign : signs) {
            double forward = distance(fix,sign);
            if (forward < nearest) { best = sign; nearest = forward; }
        }
        if (best == null) return null;
        for (Sign sign : signs) {
            if (sign.limit != best.limit && distance(fix,sign) - nearest < 20) return null;
        }
        return best;
    }
    private static double distance(Fix fix, Sign sign) {
        if (angle(sign.approach, fix.heading) > 25) return Double.POSITIVE_INFINITY;
        double h = Math.toRadians(fix.heading);
        double n = (sign.lat - fix.lat) * METERS;
        double deltaLon = (sign.lon - fix.lon + 540) % 360 - 180;
        double e = deltaLon * METERS * Math.cos(Math.toRadians(fix.lat));
        double forward = n * Math.cos(h) + e * Math.sin(h);
        double lateral = Math.abs(e * Math.cos(h) - n * Math.sin(h));
        if (forward < 0 || lateral + fix.accuracy > MAX_LATERAL || forward >= MAX_RANGE)
            return Double.POSITIVE_INFINITY;
        return forward;
    }
}
