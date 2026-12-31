package io.github.burimbasic.roadsigns;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** An OSM locality polygon, assembled from complete outer and inner rings. */
final class SettlementAreas {
    private final List<Area> areas = new ArrayList<>();

    static boolean locality(Map<String, String> tags) {
        String place = tags.get("place");
        return "RU".equals(tags.get("addr:country")) && (place != null
                && ("city".equals(place) || "town".equals(place) || "village".equals(place) || "hamlet".equals(place)));
    }

    void add(List<List<double[]>> outer, List<List<double[]>> inner) {
        List<Ring> outline = rings(outer);
        List<Ring> holes = rings(inner);
        if (areas.size() < 150 && outline != null && !outline.isEmpty() && holes != null) {
            areas.add(new Area(outline, holes));
        }
    }

    boolean containsRoad(double a, double b, double c, double d) {
        for (Area area : areas) {
            if (area.contains(a, b) && area.contains(c, d)
                    && area.contains((a + c) / 2, (b + d) / 2)) return true;
        }
        return false;
    }

    private static List<Ring> rings(List<List<double[]>> source) {
        List<List<double[]>> pending = new ArrayList<>(source);
        List<Ring> result = new ArrayList<>();
        while (!pending.isEmpty()) {
            List<double[]> ring = new ArrayList<>(pending.remove(pending.size() - 1));
            if (ring.size() < 2 || ring.contains(null)) return null;
            while (!same(ring.get(0), ring.get(ring.size() - 1))) {
                int next = -1;
                boolean reverse = false;
                for (int i = 0; i < pending.size(); i++) {
                    List<double[]> part = pending.get(i);
                    if (part.size() < 2 || part.contains(null)) return null;
                    if (same(ring.get(ring.size() - 1), part.get(0))) { next = i; break; }
                    if (same(ring.get(ring.size() - 1), part.get(part.size() - 1))) {
                        next = i; reverse = true; break;
                    }
                }
                if (next < 0 || ring.size() > 20000) return null;
                List<double[]> part = pending.remove(next);
                if (reverse) Collections.reverse(part);
                ring.addAll(part.subList(1, part.size()));
            }
            if (ring.size() < 4) return null;
            result.add(new Ring(ring));
        }
        return result;
    }

    private static boolean same(double[] a, double[] b) { return a[0] == b[0] && a[1] == b[1]; }

    private static final class Area {
        final List<Ring> outer, inner;
        Area(List<Ring> outer, List<Ring> inner) { this.outer = outer; this.inner = inner; }

        boolean contains(double lat, double lon) {
            for (Ring ring : inner) if (ring.contains(lat, lon)) return false;
            for (Ring ring : outer) if (ring.contains(lat, lon)) return true;
            return false;
        }
    }

    private static final class Ring {
        final List<double[]> points;
        double minLat = 90, maxLat = -90, minLon = 180, maxLon = -180;

        Ring(List<double[]> points) {
            this.points = points;
            for (double[] p : points) {
                minLat = Math.min(minLat, p[0]);
                maxLat = Math.max(maxLat, p[0]);
                minLon = Math.min(minLon, p[1]);
                maxLon = Math.max(maxLon, p[1]);
            }
        }

        boolean contains(double lat, double lon) {
            if (lat <= minLat || lat >= maxLat || lon <= minLon || lon >= maxLon) return false;
            boolean inside = false;
            double[] previous = points.get(points.size() - 1);
            for (double[] next : points) {
                if ((previous[0] > lat) != (next[0] > lat)
                        && lon < previous[1] + (next[1] - previous[1]) * (lat - previous[0]) / (next[0] - previous[0])) {
                    inside = !inside;
                }
                previous = next;
            }
            return inside;
        }
    }
}
