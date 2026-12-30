package io.github.burimbasic.roadsigns;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Associates explicitly oriented roadside signs with a unique, nearby carriageway. */
final class RoadsideSigns {
    private static final double CELL = .00035;
    private static final double METERS = RoadMatcher.METERS_PER_DEGREE;
    private static final double RANGE = 13;
    private static final double MIN_SEPARATION = 4;
    private final Map<Long, List<Sign>> grid = new HashMap<>();
    private final Map<String, Sign> byId = new HashMap<>();

    static final class Sign {
        final double lat, lon, travel;
        final boolean left;
        final List<String> codes;
        boolean onWay;
        Candidate best;
        Candidate alternative;

        Sign(double lat, double lon, double travel, boolean left, List<String> codes) {
            this.lat = lat;
            this.lon = lon;
            this.travel = travel;
            this.left = left;
            this.codes = codes;
        }

        void consider(Candidate next) {
            if (best == null || next.distance < best.distance) {
                if (best != null && !best.way.equals(next.way)) alternative = best;
                best = next;
            } else if (!best.way.equals(next.way) && (alternative == null || next.distance < alternative.distance)) {
                alternative = next;
            }
        }
    }

    private static final class Candidate {
        final String way;
        final int piece;
        final double distance, fraction;
        final boolean forward;

        Candidate(String way, int piece, double distance, double fraction, boolean forward) {
            this.way = way;
            this.piece = piece;
            this.distance = distance;
            this.fraction = fraction;
            this.forward = forward;
        }
    }

    static final class Approach {
        final double fraction;
        final boolean forward;
        final List<String> codes;

        Approach(Sign sign) {
            this(sign.best.fraction, sign.best.forward, sign.codes);
        }

        Approach(double fraction, boolean forward, List<String> codes) {
            this.fraction = fraction;
            this.forward = forward;
            this.codes = codes;
        }
    }

    void add(String id, double lat, double lon, Map<String, String> tags) {
        if (!(Math.abs(lat) < 85 && Math.abs(lon) <= 180) || !tags.containsKey("traffic_sign")) return;
        String face = RoadRules.directionTag(tags);
        if (face == null) return;
        double bearing = facing(face);
        if (!(bearing >= 0 && bearing <= 360)) return;
        List<String> codes = RoadRules.pointCodes(tags);
        if (codes.isEmpty()) return;
        long key = key(cell(lat), cell(lon));
        List<Sign> signs = grid.get(key);
        if (signs == null) {
            signs = new ArrayList<>();
            grid.put(key, signs);
        }
        // An off-road OSM sign's absolute bearing describes its face.
        Sign sign = new Sign(lat, lon, (bearing + 180) % 360, "left".equals(tags.get("side")), codes);
        signs.add(sign);
        byId.put(id, sign);
    }

    void markRoadNode(String id) {
        Sign sign = byId.get(id);
        if (sign != null) sign.onWay = true;
    }

    void offer(String way, int piece, double aLat, double aLon, double bLat, double bLon, RoadRules[] rules) {
        if (grid.isEmpty()) return;
        double scale = METERS * Math.cos(Math.toRadians((aLat + bLat) / 2));
        if (scale < 1000) return;
        double dx = (bLon - aLon) * scale, dy = (bLat - aLat) * METERS;
        double length = Math.hypot(dx, dy);
        if (!(length > 2)) return;
        double heading = (Math.toDegrees(Math.atan2(dx, dy)) + 360) % 360;
        for (int i = cell(Math.min(aLat, bLat) - RANGE / METERS);
                i <= cell(Math.max(aLat, bLat) + RANGE / METERS); i++) {
            for (int j = cell(Math.min(aLon, bLon) - RANGE / scale);
                    j <= cell(Math.max(aLon, bLon) + RANGE / scale); j++) {
                List<Sign> nearby = grid.get(key(i, j));
                if (nearby == null) continue;
                for (Sign sign : nearby) {
                    double diff = Math.abs((sign.travel - heading + 540) % 360 - 180);
                    boolean forward = diff <= 25;
                    if ((!forward && diff < 155) || rules[forward ? 0 : 1].speed < 0) continue;
                    double x = (sign.lon - aLon) * scale, y = (sign.lat - aLat) * METERS;
                    double along = (x * dx + y * dy) / length;
                    double side = (x * dy - y * dx) / length * (forward ? 1 : -1);
                    double distance = Math.abs(side);
                    if (distance < 1 || distance > RANGE || (sign.left ? side >= 0 : side <= 0)) continue;
                    if (along <= .5 || along >= length - .5) continue;
                    sign.consider(new Candidate(way, piece, distance, along / length, forward));
                }
            }
        }
    }

    Map<Integer, List<Approach>> finish() {
        Map<Integer, List<Approach>> result = new HashMap<>();
        for (List<Sign> signs : grid.values()) {
            for (Sign sign : signs) {
                if (sign.onWay || sign.best == null || (sign.alternative != null
                        && sign.alternative.distance - sign.best.distance < MIN_SEPARATION)) continue;
                List<Approach> list = result.get(sign.best.piece);
                if (list == null) {
                    list = new ArrayList<>();
                    result.put(sign.best.piece, list);
                }
                list.add(new Approach(sign));
            }
        }
        return result;
    }

    private static int cell(double value) { return (int) Math.floor(value / CELL); }
    private static long key(int lat, int lon) { return ((long) lat << 32) ^ (lon & 0xffffffffL); }

    private static double facing(String value) {
        switch (value) {
            case "N": return 0;
            case "NE": return 45;
            case "E": return 90;
            case "SE": return 135;
            case "S": return 180;
            case "SW": return 225;
            case "W": return 270;
            case "NW": return 315;
            default:
                try { return Double.parseDouble(value); }
                catch (NumberFormatException e) { return Double.NaN; }
        }
    }
}
