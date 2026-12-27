package io.github.burimbasic.roadsigns;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/** Extends a mapped traffic regime a short distance along the same connected road. */
final class RoadZones {
    private static final double MAX_METERS = 1000;

    static final class Edge {
        final String road, start, end;
        final double meters;
        final int zone;

        Edge(String road, String start, String end, double meters, int zone) {
            this.road = road;
            this.start = start;
            this.end = end;
            this.meters = meters;
            this.zone = zone;
        }
    }

    private static final class Path {
        final int edge;
        final double distance;

        Path(int edge, double distance) {
            this.edge = edge;
            this.distance = distance;
        }
    }

    static int[] resolve(List<Edge> edges) {
        int[] zones = new int[edges.size()];
        boolean hasSource = false;
        for (Edge edge : edges) hasSource |= edge.zone > 0;
        if (!hasSource) return zones;
        Map<String, List<Integer>> at = new HashMap<>();
        for (int i = 0; i < edges.size(); i++) {
            Edge edge = edges.get(i);
            index(at, edge.road, edge.start, i);
            index(at, edge.road, edge.end, i);
        }
        double[] urban = distance(edges, at, OsmLimits.URBAN);
        double[] rural = distance(edges, at, OsmLimits.RURAL);
        for (int i = 0; i < zones.length; i++) {
            boolean city = urban[i] <= MAX_METERS, country = rural[i] <= MAX_METERS;
            if (city != country) zones[i] = city ? OsmLimits.URBAN : OsmLimits.RURAL;
        }
        return zones;
    }

    private static void index(Map<String, List<Integer>> at, String road, String node, int edge) {
        if (node == null) return;
        String key = road + "\n" + node;
        List<Integer> links = at.get(key);
        if (links == null) {
            links = new ArrayList<>();
            at.put(key, links);
        }
        links.add(edge);
    }

    private static double[] distance(List<Edge> edges, Map<String, List<Integer>> at, int zone) {
        double[] result = new double[edges.size()];
        Arrays.fill(result, Double.POSITIVE_INFINITY);
        PriorityQueue<Path> queue = new PriorityQueue<>(11, (a, b) -> Double.compare(a.distance, b.distance));
        for (int i = 0; i < edges.size(); i++) {
            if (edges.get(i).zone == zone) {
                result[i] = 0;
                queue.add(new Path(i, 0));
            }
        }
        while (!queue.isEmpty()) {
            Path path = queue.remove();
            if (path.distance != result[path.edge]) continue;
            Edge edge = edges.get(path.edge);
            visit(edges, at, result, queue, edge, edge.start, path.distance);
            visit(edges, at, result, queue, edge, edge.end, path.distance);
        }
        return result;
    }

    private static void visit(List<Edge> edges, Map<String, List<Integer>> at, double[] result,
            PriorityQueue<Path> queue, Edge from, String node, double distance) {
        if (node == null) return;
        List<Integer> links = at.get(from.road + "\n" + node);
        for (int index : links) {
            Edge next = edges.get(index);
            double candidate = distance + next.meters;
            if (next.zone == 0 && candidate <= MAX_METERS && candidate < result[index]) {
                result[index] = candidate;
                queue.add(new Path(index, candidate));
            }
        }
    }
}
