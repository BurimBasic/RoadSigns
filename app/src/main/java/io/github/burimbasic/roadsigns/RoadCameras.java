package io.github.burimbasic.roadsigns;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Distances are computed during import, following only a unique continuation of a road. */
final class RoadCameras {
    private static final double METERS = RoadMatcher.METERS_PER_DEGREE;
    private static final double TURN_COS = Math.cos(Math.toRadians(55));
    private final Map<String, List<Edge>> incoming = new HashMap<>();
    private final Map<String, List<Edge>> outgoing = new HashMap<>();

    static final class Leg {
        final String way, corridor, a, b;
        final double latA, lonA, latB, lonB;
        final boolean forward, backward;
        CameraApproach forwardCamera, backwardCamera;

        Leg(String way, String corridor, String a, String b, double latA, double lonA,
                double latB, double lonB, boolean forward, boolean backward) {
            this.way = way;
            this.corridor = corridor;
            this.a = vertex(way, a, latA, lonA);
            this.b = vertex(way, b, latB, lonB);
            this.latA = latA; this.lonA = lonA; this.latB = latB; this.lonB = lonB;
            this.forward = forward; this.backward = backward;
        }

        private static String vertex(String way, String ref, double lat, double lon) {
            return ref == null ? way + ":" + lat + ":" + lon : ref;
        }
    }

    private static final class Edge {
        final Leg leg;
        final boolean forward;
        final String start, end;
        final double x, y, length;

        Edge(Leg leg, boolean forward) {
            this.leg = leg;
            this.forward = forward;
            start = forward ? leg.a : leg.b;
            end = forward ? leg.b : leg.a;
            int sign = forward ? 1 : -1;
            x = sign * (leg.lonB - leg.lonA) * METERS * Math.cos(Math.toRadians((leg.latA + leg.latB) / 2));
            y = sign * (leg.latB - leg.latA) * METERS;
            length = Math.hypot(x, y);
        }

        CameraApproach camera() { return forward ? leg.forwardCamera : leg.backwardCamera; }

        boolean setCamera(long id, double meters) {
            CameraApproach previous = camera();
            if (previous != null && previous.distance <= meters) return false;
            CameraApproach next = new CameraApproach(id, meters);
            if (forward) leg.forwardCamera = next;
            else leg.backwardCamera = next;
            return true;
        }
    }

    static final class Marker {
        final long id;
        final String at, from, direction;

        Marker(long id, String at, String from, String direction) {
            this.id = id;
            this.at = at;
            this.from = from;
            this.direction = direction;
        }
    }

    void add(Leg leg) {
        if (leg.forward) add(new Edge(leg, true));
        if (leg.backward) add(new Edge(leg, false));
    }

    private void add(Edge edge) {
        if (edge.length <= 0 || Double.isInfinite(edge.length) || Double.isNaN(edge.length)) return;
        edges(incoming, edge.end).add(edge);
        edges(outgoing, edge.start).add(edge);
    }

    private static List<Edge> edges(Map<String, List<Edge>> index, String vertex) {
        List<Edge> result = index.get(vertex);
        if (result == null) {
            result = new ArrayList<>();
            index.put(vertex, result);
        }
        return result;
    }

    void resolve(List<Marker> markers) {
        ArrayDeque<Edge> work = new ArrayDeque<>();
        for (Marker marker : markers) {
            List<Edge> arrivals = incoming.get(marker.at);
            if (arrivals == null) continue;
            List<Edge> matches = new ArrayList<>();
            for (Edge edge : arrivals) {
                if (marker.from != null ? followsFrom(edge, marker.from) : directionMatches(edge, marker.direction)) {
                    matches.add(edge);
                }
            }
            if (matches.size() != 1 && !("both".equals(marker.direction) && sameWay(matches))) continue;
            for (Edge edge : matches) if (edge.setCamera(marker.id, 0)) work.add(edge);
        }
        while (!work.isEmpty()) {
            Edge edge = work.removeFirst();
            CameraApproach camera = edge.camera();
            double upstream = camera.distance + edge.length;
            if (upstream > CameraApproach.MAX_METERS) continue;
            List<Edge> previous = incoming.get(edge.start);
            if (previous == null) continue;
            for (Edge approach : previous) {
                if (continuation(approach) == edge && approach.setCamera(camera.id, upstream)) work.add(approach);
            }
        }
    }

    private boolean followsFrom(Edge edge, String from) {
        Edge hop = edge;
        double meters = 0;
        while (meters <= CameraApproach.MAX_METERS) {
            if (from.equals(hop.start)) return true;
            meters += hop.length;
            Edge before = null;
            List<Edge> previous = incoming.get(hop.start);
            if (previous == null) return false;
            for (Edge candidate : previous) {
                if (continuation(candidate) != hop) continue;
                if (before != null) return false;
                before = candidate;
            }
            if (before == null) return false;
            hop = before;
        }
        return false;
    }

    private static boolean sameWay(List<Edge> matches) {
        return matches.size() == 2 && matches.get(0).leg.way.equals(matches.get(1).leg.way)
                && matches.get(0).forward != matches.get(1).forward;
    }

    private static boolean directionMatches(Edge edge, String direction) {
        if ("both".equals(direction)) return true;
        if ("forward".equals(direction)) return edge.forward;
        if ("backward".equals(direction)) return !edge.forward;
        return direction == null && edge.leg.forward != edge.leg.backward;
    }

    private Edge continuation(Edge edge) {
        List<Edge> next = outgoing.get(edge.end);
        if (next == null) return null;
        Edge result = null;
        for (Edge candidate : next) {
            if (candidate.leg == edge.leg || !related(edge.leg, candidate.leg)) continue;
            if (!edge.leg.way.equals(candidate.leg.way)
                    && (edge.x * candidate.x + edge.y * candidate.y) < TURN_COS * edge.length * candidate.length) continue;
            if (result != null) return null;
            result = candidate;
        }
        return result;
    }

    private static boolean related(Leg a, Leg b) {
        return a.way.equals(b.way) || (!a.corridor.isEmpty() && a.corridor.equals(b.corridor));
    }
}
