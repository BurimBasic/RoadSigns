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

    static final class Match {
        final int limit;
        final String reason;

        Match(int limit, String reason) {
            this.limit = limit;
            this.reason = reason;
        }
    }

    static String fixProblem(SignMatcher.Fix fix) {
        if (fix.ageMs < 0 || fix.ageMs > 3000) return "GPS position is stale";
        if (!(Math.abs(fix.lat) < 89.9 && Math.abs(fix.lon) <= 180)) return "GPS position outside map coverage";
        if (!(fix.speed >= 2.5)) return "Waiting for movement (9 km/h minimum)";
        if (!(fix.heading >= 0 && fix.heading < 360)) return "GPS direction unavailable";
        if (!(fix.accuracy > 0) || Double.isInfinite(fix.accuracy)) return "GPS accuracy unavailable";
        if (fix.accuracy > 10) return "GPS accuracy over 10 m";
        return null;
    }

    public static int limitAt(SignMatcher.Fix fix, List<Segment> segments) {
        return match(fix, segments).limit;
    }

    static Match match(SignMatcher.Fix fix, List<Segment> segments) {
        String problem = fixProblem(fix);
        if (problem != null) return new Match(0, problem);
        if (segments.isEmpty()) return new Match(0, "No road segments nearby in the downloaded map");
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
            if (plausibleLimit >= 0 && plausibleLimit != limit) return new Match(0, "Nearby roads have different or unknown limits");
            plausibleLimit = limit;
            onSegment |= projection >= 0 && projection <= 1 && distance <= MAX_OFFSET;
        }
        if (!onSegment) return new Match(0, "GPS position and direction did not match a road");
        if (plausibleLimit == 0) return new Match(0, "Matched road has no mapped speed limit");
        return new Match(plausibleLimit, null);
    }
}
