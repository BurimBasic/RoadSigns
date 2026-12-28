package io.github.burimbasic.roadsigns;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/** Keeps only recent road hypotheses connected in the direction of travel. */
final class RoadTrace {
    private static final long MAX_GAP_MS = 3500;
    private static final int MIN_FIXES = 3;
    private static final double MIN_TRAVEL_METERS = 12;
    private List<RoadMatcher.Candidate> previous;
    private SignMatcher.Fix lastFix;
    private long lastTime;
    private int count;
    private double traveled;
    private RoadMatcher.Match result;

    void reset() {
        previous = null;
        lastFix = null;
        count = 0;
        traveled = 0;
        result = null;
    }

    RoadMatcher.Match update(SignMatcher.Fix fix, long time, List<RoadMatcher.Segment> segments, int maxAccuracy) {
        String problem = RoadMatcher.fixProblem(fix, maxAccuracy);
        if (problem != null || segments.isEmpty()) {
            reset();
            return RoadMatcher.match(fix, segments, maxAccuracy);
        }
        if (previous != null && time == lastTime) return result;
        List<RoadMatcher.Candidate> candidates = RoadMatcher.candidates(fix, segments);
        RoadMatcher.Match immediate = RoadMatcher.matchCandidates(candidates, fix.accuracy);
        if (candidates.isEmpty()) {
            reset();
            return immediate;
        }
        List<RoadMatcher.Candidate> reachable = candidates;
        long elapsed = time - lastTime;
        double moved = previous == null ? 0 : RoadMatcher.distance(lastFix.lat, lastFix.lon, fix.lat, fix.lon);
        double courseChange = previous == null ? 0 : Math.abs((fix.heading - lastFix.heading + 540) % 360 - 180);
        if (previous != null && elapsed > 0 && elapsed <= MAX_GAP_MS && courseChange <= 75) {
            double speedBudget = Math.max(lastFix.speed, fix.speed) * elapsed / 1000.0;
            double uncertainty = Math.min(24, lastFix.accuracy + fix.accuracy) + 4;
            if (moved <= Math.max(12, speedBudget * 1.8) + uncertainty) {
                double budget = Math.min(120, Math.max(moved, speedBudget * 1.6) + uncertainty);
                List<RoadMatcher.Candidate> connected = connected(segments, candidates, budget, fix.accuracy);
                if (credible(connected, candidates, fix.accuracy)) reachable = connected;
                else count = 0;
            } else count = 0;
        } else count = 0;
        traveled = count == 0 ? 0 : Math.min(MIN_TRAVEL_METERS, traveled + moved);
        count = Math.min(MIN_FIXES, count + 1);
        previous = reachable;
        lastFix = fix;
        lastTime = time;
        result = count == MIN_FIXES && traveled >= MIN_TRAVEL_METERS && reachable.size() < candidates.size()
                ? RoadMatcher.matchCandidates(reachable, fix.accuracy) : immediate;
        return result;
    }

    private static boolean credible(List<RoadMatcher.Candidate> connected, List<RoadMatcher.Candidate> all, double accuracy) {
        double onPath = Double.POSITIVE_INFINITY;
        double nearest = Double.POSITIVE_INFINITY;
        for (RoadMatcher.Candidate candidate : all) if (candidate.onRoad()) nearest = Math.min(nearest, candidate.offset);
        for (RoadMatcher.Candidate candidate : connected) if (candidate.onRoad()) onPath = Math.min(onPath, candidate.offset);
        // Abandon old hypotheses when fresh fixes now favor a disconnected lane or road.
        return onPath <= Math.min(8, accuracy) && onPath <= nearest + Math.min(4, accuracy / 2);
    }

    private List<RoadMatcher.Candidate> connected(List<RoadMatcher.Segment> segments,
            List<RoadMatcher.Candidate> current, double budget, double accuracy) {
        Map<String, List<Edge>> edges = new HashMap<>();
        for (RoadMatcher.Segment segment : segments) {
            double length = RoadMatcher.distance(segment.latA, segment.lonA, segment.latB, segment.lonB);
            String a = node(segment, true), b = node(segment, false);
            if (segment.forward.speed >= 0) add(edges, a, new Edge(b, length));
            if (segment.backward.speed >= 0) add(edges, b, new Edge(a, length));
        }
        Map<String, Double> distances = new HashMap<>();
        PriorityQueue<Edge> queue = new PriorityQueue<>(11, (a, b) -> Double.compare(a.meters, b.meters));
        for (RoadMatcher.Candidate last : previous) {
            if (last.projected && last.remaining() <= budget) {
                visit(queue, distances, node(last.segment, !last.forward), last.remaining());
            }
        }
        while (!queue.isEmpty()) {
            Edge next = queue.remove();
            if (next.meters != distances.get(next.node)) continue;
            List<Edge> outgoing = edges.get(next.node);
            if (outgoing == null) continue;
            for (Edge edge : outgoing) {
                double cost = next.meters + edge.meters;
                if (cost <= budget) visit(queue, distances, edge.node, cost);
            }
        }
        List<RoadMatcher.Candidate> continuous = new ArrayList<>();
        for (RoadMatcher.Candidate next : current) {
            Double arrival = distances.get(node(next.segment, next.forward));
            if (arrival != null && arrival + next.progress <= budget || onSameSegment(next, budget, accuracy)) {
                continuous.add(next);
            }
        }
        return continuous;
    }

    private boolean onSameSegment(RoadMatcher.Candidate next, double budget, double accuracy) {
        String start = node(next.segment, next.forward), end = node(next.segment, !next.forward);
        for (RoadMatcher.Candidate last : previous) {
            if (!last.projected || !start.equals(node(last.segment, last.forward))
                    || !end.equals(node(last.segment, !last.forward))) continue;
            double advance = next.progress - last.progress;
            if (advance >= -Math.min(5, accuracy) && advance <= budget) return true;
        }
        return false;
    }

    private static String node(RoadMatcher.Segment segment, boolean start) {
        return start ? segment.latA + "," + segment.lonA : segment.latB + "," + segment.lonB;
    }

    private static void add(Map<String, List<Edge>> edges, String source, Edge edge) {
        List<Edge> outgoing = edges.get(source);
        if (outgoing == null) {
            outgoing = new ArrayList<>();
            edges.put(source, outgoing);
        }
        outgoing.add(edge);
    }

    private static void visit(PriorityQueue<Edge> queue, Map<String, Double> distances, String node, double cost) {
        Double old = distances.get(node);
        if (old == null || cost < old) {
            distances.put(node, cost);
            queue.add(new Edge(node, cost));
        }
    }

    private static final class Edge {
        final String node;
        final double meters;

        Edge(String node, double meters) {
            this.node = node;
            this.meters = meters;
        }
    }
}
