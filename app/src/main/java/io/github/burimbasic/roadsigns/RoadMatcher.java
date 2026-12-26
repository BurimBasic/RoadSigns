package io.github.burimbasic.roadsigns;

import java.util.List;

public final class RoadMatcher {
    static final double METERS_PER_DEGREE = 111195;
    private static final double MAX_OFFSET = 12;
    private static final double MAX_HEADING_ERROR = 30;

    public static final class Segment {
        final double latA, lonA, latB, lonB;
        // -1 means prohibited direction; 0 means no supported speed value.
        final int forward, backward;

        public Segment(double latA, double lonA, double latB, double lonB, int forward, int backward) {
            if (!(Math.abs(latA) <= 90 && Math.abs(latB) <= 90 &&
                    Math.abs(lonA) <= 180 && Math.abs(lonB) <= 180 &&
                    Math.abs(latA - latB) <= 0.01 && Math.abs(lonA - lonB) < 180 && (latA != latB || lonA != lonB) &&
                    validLimit(forward) && validLimit(backward) && (forward >= 0 || backward >= 0))) {
                throw new IllegalArgumentException("Invalid road segment");
            }
            this.latA = latA;
            this.lonA = lonA;
            this.latB = latB;
            this.lonB = lonB;
            this.forward = forward;
            this.backward = backward;
        }

        private static boolean validLimit(int limit) {
            return limit == -1 || limit == 0 || (limit >= 5 && limit <= 130 && limit % 5 == 0);
        }
    }

    private static double longitudeDelta(double lon, double reference) {
        return (lon - reference + 540) % 360 - 180;
    }

    public static int limitAt(SignMatcher.Fix fix, List<Segment> segments) {
        if (!(Math.abs(fix.lat) < 89.9 && Math.abs(fix.lon) <= 180 &&
                fix.heading >= 0 && fix.heading < 360 && fix.speed >= 2.5 &&
                fix.accuracy > 0 && fix.accuracy <= 10 && fix.ageMs >= 0 && fix.ageMs <= 3000)) {
            return 0;
        }
        double longitudeScale = METERS_PER_DEGREE * Math.cos(Math.toRadians(fix.lat));
        double heading = Math.toRadians(fix.heading);
        double headingEast = Math.sin(heading);
        double headingNorth = Math.cos(heading);
        double headingThreshold = Math.cos(Math.toRadians(MAX_HEADING_ERROR));
        int plausibleLimit = -1;
        boolean onSegment = false;
        for (Segment segment : segments) {
            double ax = longitudeDelta(segment.lonA, fix.lon) * longitudeScale;
            double ay = (segment.latA - fix.lat) * METERS_PER_DEGREE;
            double dx = (segment.lonB - segment.lonA) * longitudeScale;
            double dy = (segment.latB - segment.latA) * METERS_PER_DEGREE;
            double lengthSquared = dx * dx + dy * dy;
            double projection = -(ax * dx + ay * dy) / lengthSquared;
            double clamped = Math.max(0, Math.min(1, projection));
            double distance = Math.hypot(ax + clamped * dx, ay + clamped * dy);
            if (distance > MAX_OFFSET + fix.accuracy) continue;

            double alignment = (dx * headingEast + dy * headingNorth) / Math.sqrt(lengthSquared);
            if (Math.abs(alignment) < headingThreshold) continue;
            int limit = alignment >= 0 ? segment.forward : segment.backward;
            if (limit < 0) continue;
            if (plausibleLimit >= 0 && plausibleLimit != limit) return 0;
            plausibleLimit = limit;
            onSegment |= projection >= 0 && projection <= 1 && distance <= MAX_OFFSET;
        }
        return onSegment ? Math.max(0, plausibleLimit) : 0;
    }
}
