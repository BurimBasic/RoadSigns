package io.github.burimbasic.roadsigns;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

public final class RoadMatcher {
    static final double METERS_PER_DEGREE = 111195;
    private static final double STRAIGHT_COS = Math.cos(Math.toRadians(45));
    private static final double MAX_HEADING_ERROR = 30;
    static final int DEFAULT_ACCURACY_M = 10;

    public static final class Segment {
        final double latA, lonA, latB, lonB;
        // -1 means prohibited direction; 0 means no supported speed value.
        final RoadRules forward, backward;
        final List<String> forwardPoints, backwardPoints;
        final CameraApproach forwardCamera, backwardCamera;
        final RoadLabels.Road road;

        public Segment(double latA, double lonA, double latB, double lonB, int forward, int backward) {
            this(latA, lonA, latB, lonB, new RoadRules(forward, false, 0), new RoadRules(backward, false, 0));
        }

        Segment(double latA, double lonA, double latB, double lonB, RoadRules forward, RoadRules backward) {
            this(latA, lonA, latB, lonB, forward, backward, Collections.emptyList(), Collections.emptyList());
        }

        Segment(double latA, double lonA, double latB, double lonB, RoadRules forward, RoadRules backward,
                List<String> forwardPoints, List<String> backwardPoints) {
            this(latA, lonA, latB, lonB, forward, backward, forwardPoints, backwardPoints, null, null);
        }

        Segment(double latA, double lonA, double latB, double lonB, RoadRules forward, RoadRules backward,
                List<String> forwardPoints, List<String> backwardPoints,
                CameraApproach forwardCamera, CameraApproach backwardCamera) {
            this(latA, lonA, latB, lonB, forward, backward, forwardPoints, backwardPoints,
                    forwardCamera, backwardCamera, RoadLabels.Road.EMPTY);
        }

        Segment(double latA, double lonA, double latB, double lonB, RoadRules forward, RoadRules backward,
                List<String> forwardPoints, List<String> backwardPoints,
                CameraApproach forwardCamera, CameraApproach backwardCamera, RoadLabels.Road road) {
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
            this.road = road;
            this.forwardCamera = forwardCamera;
            this.backwardCamera = backwardCamera;
        }

        private static boolean validExtra(RoadRules rules) {
            return rules.weightTenths >= 0 && rules.weightTenths <= 999;
        }

        private static boolean validLimit(int limit) {
            return limit == -1 || limit == 0 || (limit >= 5 && limit <= 130 && limit % 5 == 0);
        }
    }

    static double longitudeDelta(double lon, double reference) {
        return (lon - reference + 540) % 360 - 180;
    }

    static final class Match {
        final int limit;
        final String reason;
        final RoadRules rules;
        final RoadRules baseRules;
        final List<PointSignDisplay.Point> points;
        final CameraApproach camera;
        final boolean nearRightCurb;
        final Candidate carriageway;

        Match(RoadRules rules, String reason) { this(rules, reason, null); }

        Match(RoadRules rules, String reason, CameraApproach camera) {
            this(rules, reason, camera, false);
        }

        Match(RoadRules rules, String reason, CameraApproach camera, boolean nearRightCurb) {
            this(rules, reason, camera, nearRightCurb, Collections.emptyList());
        }

        Match(RoadRules rules, String reason, CameraApproach camera, boolean nearRightCurb,
                List<PointSignDisplay.Point> points) {
            this(rules, reason, camera, nearRightCurb, points, null);
        }

        Match(RoadRules rules, String reason, CameraApproach camera, boolean nearRightCurb,
                List<PointSignDisplay.Point> points, Candidate carriageway) {
            this.carriageway = carriageway;
            this.points = points;
            this.baseRules = rules;
            List<String> codes = new ArrayList<>();
            for (PointSignDisplay.Point point : points) codes.add(point.code);
            this.nearRightCurb = nearRightCurb;
            this.camera = camera;
            this.limit = rules.speed;
            this.rules = rules.withPoints(codes);
            this.reason = reason;
        }
    }

    static String fixProblem(SignMatcher.Fix fix, int maxAccuracy) {
        return fixProblem(fix, maxAccuracy, true);
    }

    private static String fixProblem(SignMatcher.Fix fix, int maxAccuracy, boolean requireMoving) {
        if (fix.ageMs < 0 || fix.ageMs > 3000) return "GPS position is stale";
        if (!(Math.abs(fix.lat) < 89.9 && Math.abs(fix.lon) <= 180)) return "GPS position outside map coverage";
        if (!DriveDisplay.validSpeed(fix.speed * 3.6)) return "GPS speed invalid";
        if (requireMoving && fix.speed * 3.6 < DriveDisplay.START_KMH) return "Waiting for movement (5 km/h minimum)";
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
        return matchCandidates(candidates(fix, segments), fix, segments);
    }

    static Match atCurb(SignMatcher.Fix fix, List<Segment> segments, int maxAccuracy) {
        if (fixProblem(fix, maxAccuracy, false) != null) return new Match(RoadRules.NONE, null);
        return matchCandidates(candidates(fix, segments), fix, segments);
    }

    static Match matchCandidates(List<Candidate> candidates, SignMatcher.Fix fix, List<Segment> segments) {
        double accuracy = fix.accuracy;
        double lead = PointSignDisplay.leadMeters(fix.speed);
        PointApproaches points = new PointApproaches(segments);
        RoadRules common = null;
        boolean speedConflict = false;
        int firstSpeed = -1;
        boolean onSegment = false;
        List<List<PointSignDisplay.Point>> approaches = new ArrayList<>();
        List<Double> approachDistances = new ArrayList<>();
        double nearestApproach = Double.POSITIVE_INFINITY;
        List<CameraApproach> cameras = new ArrayList<>();
        List<Double> cameraOffsets = new ArrayList<>();
        for (Candidate candidate : candidates) {
            Segment segment = candidate.segment;
            RoadRules rules = candidate.forward ? segment.forward : segment.backward;
            boolean onCandidate = candidate.onRoad();
            if (candidate.projected) {
                CameraApproach path = candidate.forward ? segment.forwardCamera : segment.backwardCamera;
                double meters = path == null ? 0 : path.distance + candidate.remaining();
                cameras.add(meters > 0 && meters <= CameraApproach.MAX_METERS ? new CameraApproach(path.id, meters) : null);
                cameraOffsets.add(candidate.offset);
            }
            if (onCandidate) {
                List<PointSignDisplay.Point> signs = points.ahead(segment, candidate.forward, candidate.remaining(), lead);
                approaches.add(signs);
                approachDistances.add(candidate.offset);
                nearestApproach = Math.min(nearestApproach, candidate.offset);
            }
            if (firstSpeed < 0) firstSpeed = rules.speed;
            else if (rules.speed != firstSpeed) speedConflict = true;
            common = common == null ? rules : RoadRules.common(common, rules);
            onSegment |= onCandidate;
        }
        List<PointSignDisplay.Point> agreed = null;
        for (int i = 0; i < approaches.size(); i++) {
            if (approachDistances.get(i) > nearestApproach + 3) continue;
            List<PointSignDisplay.Point> next = approaches.get(i);
            if (agreed == null) agreed = new ArrayList<>(next);
            else for (int j = agreed.size() - 1; j >= 0; j--) {
                boolean same = false;
                for (PointSignDisplay.Point candidate : next) {
                    if (agreed.get(j).same(candidate)) { same = true; break; }
                }
                if (!same) agreed.remove(j);
            }
        }
        if (agreed == null) agreed = Collections.emptyList();
        if (!onSegment || common == null) return new Match(RoadRules.NONE, "GPS position and direction did not match a road");
        CameraApproach camera = agreedCamera(cameras, cameraOffsets, nearestApproach + Math.max(5, accuracy));
        String reason = common.hasSigns() || !agreed.isEmpty() ? null : speedConflict
                ? "Nearby roads have different or unknown limits" : "Matched road has no supported signs in the map";
        Candidate carriageway = null;
        RoadLabels.Road road = null;
        boolean ambiguousRoad = false;
        boolean curb = accuracy <= 4;
        for (Candidate candidate : candidates) {
            if (candidate.onRoad() && candidate.offset <= nearestApproach + 3) {
                RoadLabels.Road current = candidate.segment.road;
                if (road == null) road = current;
                else if (!road.same(current)) ambiguousRoad = true;
                if (carriageway == null || candidate.offset < carriageway.offset) carriageway = candidate;
                double lateral = candidate.right;
                if (lateral < Math.max(2.5, accuracy) || lateral > 9) curb = false;
            }
        }
        return new Match(common, reason, camera, curb, agreed,
                ambiguousRoad || road == null || road.label().isEmpty() ? null : carriageway);
    }

    static final class Candidate {
        final Segment segment;
        final boolean forward, projected;
        final double offset, progress, length, right;

        Candidate(Segment segment, boolean forward, double projection, double clamped, double offset, double length, double right) {
            this.segment = segment;
            this.forward = forward;
            this.projected = projection >= 0 && projection <= 1;
            this.offset = offset;
            this.right = right;
            this.length = length;
            this.progress = (forward ? clamped : 1 - clamped) * length;
        }

        boolean onRoad() {
            return projected && offset <= (forward ? segment.forward : segment.backward).carriagewayRadius();
        }
        double remaining() { return length - progress; }
    }

    static List<Candidate> candidates(SignMatcher.Fix fix, List<Segment> segments) {
        double scale = METERS_PER_DEGREE * Math.cos(Math.toRadians(fix.lat));
        double heading = Math.toRadians(fix.heading);
        double east = Math.sin(heading), north = Math.cos(heading);
        double threshold = Math.cos(Math.toRadians(MAX_HEADING_ERROR));
        List<Candidate> found = new ArrayList<>();
        for (Segment segment : segments) {
            double ax = longitudeDelta(segment.lonA, fix.lon) * scale;
            double ay = (segment.latA - fix.lat) * METERS_PER_DEGREE;
            double dx = (segment.lonB - segment.lonA) * scale;
            double dy = (segment.latB - segment.latA) * METERS_PER_DEGREE;
            double lengthSquared = dx * dx + dy * dy;
            double length = Math.sqrt(lengthSquared);
            double projection = -(ax * dx + ay * dy) / lengthSquared;
            double clamped = Math.max(0, Math.min(1, projection));
            double distance = Math.hypot(ax + clamped * dx, ay + clamped * dy);
            if (Math.abs(projection - clamped) * length > fix.accuracy) continue;
            double alignment = (dx * east + dy * north) / length;
            if (Math.abs(alignment) < threshold) continue;
            boolean forward = alignment >= 0;
            RoadRules rule = forward ? segment.forward : segment.backward;
            if (rule.speed >= 0 && distance <= rule.carriagewayRadius() + fix.accuracy) {
                double right = (dx * ay - dy * ax) / length * (forward ? 1 : -1);
                found.add(new Candidate(segment, forward, projection, clamped, distance, length, right));
            }
        }
        return found;
    }

    private static final class PointApproaches {
        private final List<Segment> segments;
        private Map<String, List<Segment>> exits;

        PointApproaches(List<Segment> segments) { this.segments = segments; }

        List<PointSignDisplay.Point> ahead(Segment current, boolean forward, double distance, double limit) {
            for (int step = 0; step < 40 && distance <= limit; step++) {
                List<String> signs = forward ? current.forwardPoints : current.backwardPoints;
                if (!signs.isEmpty()) {
                    double y = forward ? current.latB : current.latA;
                    double x = forward ? current.lonB : current.lonA;
                    double east = longitudeDelta(x, forward ? current.lonA : current.lonB) * Math.cos(Math.toRadians(y));
                    double north = y - (forward ? current.latA : current.latB);
                    double norm = Math.hypot(east, north);
                    List<PointSignDisplay.Point> target = new ArrayList<>(signs.size());
                    for (String code : signs) target.add(new PointSignDisplay.Point(code, y, x, east / norm, north / norm));
                    return target;
                }
                if (exits == null) {
                    exits = new HashMap<>();
                    for (Segment s : segments) {
                        if (s.forward.speed >= 0) index(s.latA, s.lonA, s);
                        if (s.backward.speed >= 0) index(s.latB, s.lonB, s);
                    }
                }
                double lat = forward ? current.latB : current.latA;
                double lon = forward ? current.lonB : current.lonA;
                List<Segment> adjacent = exits.get(key(lat, lon));
                if (adjacent == null) break;
                Segment next = null;
                boolean nextForward = false;
                for (Segment s : adjacent) {
                    if (s == current) continue;
                    boolean start = s.latA == lat && s.lonA == lon;
                    if (!straight(current, forward, s, start)) continue;
                    if (next != null) return Collections.emptyList();
                    next = s;
                    nextForward = start;
                }
                if (next == null) break;
                distance += distance(next.latA, next.lonA, next.latB, next.lonB);
                current = next;
                forward = nextForward;
            }
            return Collections.emptyList();
        }

        private void index(double lat, double lon, Segment segment) {
            String id = key(lat, lon);
            List<Segment> edges = exits.get(id);
            if (edges == null) {
                edges = new ArrayList<>();
                exits.put(id, edges);
            }
            edges.add(segment);
        }

        private static String key(double lat, double lon) { return lat + "," + lon; }

        private static boolean straight(Segment a, boolean f, Segment b, boolean g) {
            double scale = Math.cos(Math.toRadians((a.latA + a.latB) / 2));
            double x = longitudeDelta(a.lonB, a.lonA) * scale, y = a.latB - a.latA;
            double u = longitudeDelta(b.lonB, b.lonA) * scale, v = b.latB - b.latA;
            return (f == g ? 1 : -1) * (x * u + y * v) >= STRAIGHT_COS * Math.hypot(x, y) * Math.hypot(u, v);
        }
    }

    static double distance(double latA, double lonA, double latB, double lonB) {
        return METERS_PER_DEGREE * Math.hypot(latB - latA,
                longitudeDelta(lonB, lonA) * Math.cos(Math.toRadians((latA + latB) / 2)));
    }

    private static CameraApproach agreedCamera(List<CameraApproach> candidates, List<Double> offsets,
            double acceptableOffset) {
        CameraApproach result = null;
        for (int i = 0; i < candidates.size(); i++) {
            if (offsets.get(i) > acceptableOffset) continue;
            CameraApproach candidate = candidates.get(i);
            if (candidate == null || (result != null && result.id != candidate.id)) return null;
            if (result == null || candidate.distance < result.distance) result = candidate;
        }
        return result;
    }
}
