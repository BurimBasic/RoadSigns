package io.github.burimbasic.roadsigns;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class RoadMatcher {
    static final double METERS_PER_DEGREE = 111195;
    private static final double MAX_OFFSET = 12;
    private static final double MAX_HEADING_ERROR = 30;
    static final int DEFAULT_ACCURACY_M = 10;

    public static final class Segment {
        final double latA, lonA, latB, lonB;
        // -1 means prohibited direction; 0 means no supported speed value.
        final RoadRules forward, backward;
        final List<String> forwardPoints, backwardPoints;

        public Segment(double latA, double lonA, double latB, double lonB, int forward, int backward) {
            this(latA, lonA, latB, lonB, new RoadRules(forward, false, 0), new RoadRules(backward, false, 0));
        }

        Segment(double latA, double lonA, double latB, double lonB, RoadRules forward, RoadRules backward) {
            this(latA, lonA, latB, lonB, forward, backward, Collections.emptyList(), Collections.emptyList());
        }

        Segment(double latA, double lonA, double latB, double lonB, RoadRules forward, RoadRules backward,
                List<String> forwardPoints, List<String> backwardPoints) {
            if (!(Math.abs(latA) <= 90 && Math.abs(latB) <= 90 &&
                    Math.abs(lonA) <= 180 && Math.abs(lonB) <= 180 &&
                    Math.abs(latA - latB) <= 0.01 && Math.abs(lonA - lonB) < 180 && (latA != latB || lonA != lonB) &&
                    validLimit(forward.speed) && validLimit(backward.speed) && (forward.speed >= 0 || backward.speed >= 0) && validExtra(forward) && validExtra(backward))) {
                throw new IllegalArgumentException("Invalid road segment");
            }
            this.latA = latA;
            this.lonA = lonA;
            this.latB = latB;
            this.lonB = lonB;
            this.forward = forward;
            this.backward = backward;
            this.forwardPoints = forwardPoints;
            this.backwardPoints = backwardPoints;
        }

        private static boolean validExtra(RoadRules rules) {
            return rules.weightTenths >= 0 && rules.weightTenths <= 999;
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
        final RoadRules rules;

        Match(RoadRules rules, String reason) {
            this.limit = rules.speed;
            this.rules = rules;
            this.reason = reason;
        }
    }

    static String fixProblem(SignMatcher.Fix fix, int maxAccuracy) {
        if (fix.ageMs < 0 || fix.ageMs > 3000) return "GPS position is stale";
        if (!(Math.abs(fix.lat) < 89.9 && Math.abs(fix.lon) <= 180)) return "GPS position outside map coverage";
        if (!(fix.speed * 3.6 >= DriveDisplay.START_KMH)) return "Waiting for movement (5 km/h minimum)";
        if (!(fix.heading >= 0 && fix.heading < 360)) return "GPS direction unavailable";
        if (!(fix.accuracy > 0) || Double.isInfinite(fix.accuracy)) return "GPS accuracy unavailable";
        if (fix.accuracy > maxAccuracy) return "GPS accuracy ±" + Math.round(fix.accuracy) + " m; limit " + maxAccuracy + " m";
        return null;
    }

    public static int limitAt(SignMatcher.Fix fix, List<Segment> segments) {
        return match(fix, segments).limit;
    }

    static Match match(SignMatcher.Fix fix, List<Segment> segments) {
        return match(fix, segments, DEFAULT_ACCURACY_M);
    }

    static Match match(SignMatcher.Fix fix, List<Segment> segments, int maxAccuracy) {
        String problem = fixProblem(fix, maxAccuracy);
        if (problem != null) return new Match(RoadRules.NONE, problem);
        if (segments.isEmpty()) return new Match(RoadRules.NONE, "No road segments nearby in the downloaded map");
        double longitudeScale = METERS_PER_DEGREE * Math.cos(Math.toRadians(fix.lat));
        double heading = Math.toRadians(fix.heading);
        double headingEast = Math.sin(heading);
        double headingNorth = Math.cos(heading);
        double headingThreshold = Math.cos(Math.toRadians(MAX_HEADING_ERROR));
        RoadRules common = null;
        boolean speedConflict = false;
        int firstSpeed = -1;
        boolean onSegment = false;
        List<List<String>> approaches = new ArrayList<>();
        List<Double> approachDistances = new ArrayList<>();
        double nearestApproach = Double.POSITIVE_INFINITY;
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
            RoadRules rules = alignment >= 0 ? segment.forward : segment.backward;
            if (rules.speed < 0) continue;
            boolean approach = projection >= 0 && projection <= 1
                    && (alignment >= 0 ? 1 - projection : projection) * Math.sqrt(lengthSquared) <= 90;
            boolean onCandidate = projection >= 0 && projection <= 1 && distance <= MAX_OFFSET;
            if (onCandidate) {
                List<String> signs = !approach ? Collections.emptyList()
                        : alignment >= 0 ? segment.forwardPoints : segment.backwardPoints;
                approaches.add(signs);
                approachDistances.add(distance);
                nearestApproach = Math.min(nearestApproach, distance);
            }
            if (firstSpeed < 0) firstSpeed = rules.speed;
            else if (rules.speed != firstSpeed) speedConflict = true;
            common = common == null ? rules : RoadRules.common(common, rules);
            onSegment |= onCandidate;
        }
        List<String> point = null;
        for (int i = 0; i < approaches.size(); i++) {
            if (approachDistances.get(i) > nearestApproach + 3) continue;
            if (point == null) point = new ArrayList<>(approaches.get(i));
            else point.retainAll(approaches.get(i));
        }
        if (common != null && point != null) common = common.withPoints(point);
        if (speedConflict && (common == null || !common.hasSigns())) {
            return new Match(RoadRules.NONE, "Nearby roads have different or unknown limits");
        }
        if (!onSegment || common == null) return new Match(RoadRules.NONE, "GPS position and direction did not match a road");
        if (!common.hasSigns()) return new Match(RoadRules.NONE, "Matched road has no supported signs in the map");
        return new Match(common, null);
    }
}
