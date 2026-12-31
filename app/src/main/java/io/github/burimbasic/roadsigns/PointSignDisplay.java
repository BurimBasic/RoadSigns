package io.github.burimbasic.roadsigns;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Timing for mapped roadside points, using consecutive fixes from the same approach. */
final class PointSignDisplay {
    static final long SLIDE_MS = 240;
    private static final long AFTER_PASS_MS = 1000;
    private static final long TOWN_MS = 5000;
    private static final long LOST_APPROACH_MS = 2500;

    static final class Point {
        final String code;
        final double lat, lon, east, north;

        Point(String code, double lat, double lon, double east, double north) {
            this.code = code;
            this.lat = lat;
            this.lon = lon;
            this.east = east;
            this.north = north;
        }

        boolean same(Point other) {
            return other != null && code.equals(other.code)
                    && east * other.east + north * other.north > .7
                    && RoadMatcher.distance(lat, lon, other.lat, other.lon) <= 5;
        }

        private double x(SignMatcher.Fix fix) {
            return RoadMatcher.longitudeDelta(fix.lon, lon) * RoadMatcher.METERS_PER_DEGREE
                    * Math.cos(Math.toRadians(lat));
        }

        private double y(SignMatcher.Fix fix) { return (fix.lat - lat) * RoadMatcher.METERS_PER_DEGREE; }

        double along(SignMatcher.Fix fix) { return x(fix) * east + y(fix) * north; }

        boolean onApproach(SignMatcher.Fix fix) {
            double heading = Math.toRadians(fix.heading);
            return east * Math.sin(heading) + north * Math.cos(heading) > .5
                    && Math.abs(x(fix) * north - y(fix) * east) <= 19 + fix.accuracy;
        }
    }

    private static final class Seen {
        final Point point;
        long lastSeen, sampled, exit = Long.MAX_VALUE;
        double along;

        Seen(Point point, long now, long fixTime, SignMatcher.Fix fix) {
            this.point = point;
            lastSeen = now;
            sampled = fixTime;
            along = Math.min(0, point.along(fix));
        }
    }

    private final List<Seen> active = new ArrayList<>();
    private Point town, lastTown;
    private long townUntil;
    private long lastFixTime = -1;

    static double leadMeters(double speed) { return Math.max(0, speed * 6); }
    static boolean town(String code) { return code.startsWith("city_begin") || code.startsWith("city_end"); }
    static boolean namedTown(String code) { return code.startsWith("city_begin:") || code.startsWith("city_end:"); }

    void update(List<Point> upcoming, SignMatcher.Fix fix, long fixTime, long now) {
        expire(now);
        if (fix == null || fixTime <= lastFixTime) return;
        lastFixTime = fixTime;
        if (lastTown != null && RoadMatcher.distance(lastTown.lat, lastTown.lon, fix.lat, fix.lon) > 160) {
            lastTown = null;
        }
        for (Seen item : active) {
            if (item.exit != Long.MAX_VALUE || !item.point.onApproach(fix)) continue;
            double along = item.point.along(fix);
            if (item.along <= 0 && along > 0 && fix.speed > .3 && fixTime - item.sampled <= 3500) {
                double fraction = -item.along / (along - item.along);
                long passed = item.sampled + (long) ((fixTime - item.sampled) * fraction);
                item.exit = passed + AFTER_PASS_MS - SLIDE_MS;
            }
            item.along = along;
            item.sampled = fixTime;
        }
        Point nextTown = null;
        for (Point point : upcoming) {
            if (town(point.code)) {
                if (nextTown == null || point.code.startsWith("city_begin")) nextTown = point;
                continue;
            }
            Seen existing = null;
            for (Seen item : active) if (point.same(item.point)) { existing = item; break; }
            if (existing == null) active.add(new Seen(point, now, fixTime, fix));
            else existing.lastSeen = now;
        }
        if (nextTown != null && !nextTown.same(lastTown)
                && (town == null || nextTown.code.startsWith("city_begin") && town.code.startsWith("city_end"))) {
            town = nextTown;
            lastTown = nextTown;
            townUntil = now + SLIDE_MS + TOWN_MS;
        }
        if (fix.speed >= DriveDisplay.START_KMH / 3.6) lostApproach(now);
    }

    void lostApproach(long now) {
        Iterator<Seen> it = active.iterator();
        while (it.hasNext()) {
            Seen s = it.next();
            if (s.exit == Long.MAX_VALUE && now - s.lastSeen > LOST_APPROACH_MS) it.remove();
        }
    }

    List<String> visible(long now) {
        expire(now);
        List<String> signs = new ArrayList<>();
        if (town != null) signs.add(town.code);
        for (Seen s : active) if (s.exit > now && !signs.contains(s.point.code)) signs.add(s.point.code);
        return RoadRules.preferCrosswalk(signs);
    }

    long nextChange(long now) {
        long next = town == null ? Long.MAX_VALUE : townUntil;
        for (Seen s : active) if (s.exit > now) next = Math.min(next, s.exit);
        return next;
    }

    private void expire(long now) {
        if (town != null && now >= townUntil) town = null;
        // Keep recently passed points briefly to absorb backward jitter at the same marker.
        Iterator<Seen> it = active.iterator();
        while (it.hasNext()) {
            Seen s = it.next();
            if (s.exit != Long.MAX_VALUE && now - s.exit > 3000) it.remove();
        }
    }

    void reset() {
        active.clear();
        town = lastTown = null;
        lastFixTime = -1;
    }
}
