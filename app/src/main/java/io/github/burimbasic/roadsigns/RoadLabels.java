package io.github.burimbasic.roadsigns;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class RoadLabels {
    static final class Road {
        static final Road EMPTY = new Road("", "", "");
        final String name, ref, type;

        Road(String name, String ref, String type) {
            this.name = clean(name, 100);
            this.ref = clean(ref, 30);
            this.type = clean(type, 30);
        }

        static Road from(Map<String, String> tags) {
            String name = tags.get("name:ru");
            return new Road(name == null || name.trim().isEmpty() ? tags.get("name") : name,
                    tags.get("ref"), tags.get("highway"));
        }

        boolean motorway() { return "motorway".equals(type) || "motorway_link".equals(type); }

        boolean route() { return motorway() || type.startsWith("trunk") || !ref.isEmpty(); }

        String label() {
            if (ref.isEmpty()) return name;
            if (name.isEmpty() || ref.equalsIgnoreCase(name)) return ref;
            return ref + " · " + name;
        }

        boolean same(Road other) {
            return other != null && label().equalsIgnoreCase(other.label())
                    && motorway() == other.motorway() && route() == other.route();
        }
    }

    static final class Address {
        final double lat, lon;
        final String street, number;

        Address(double lat, double lon, String street, String number) {
            this.lat = lat;
            this.lon = lon;
            this.street = streetKey(street);
            this.number = clean(number, 16);
        }

        boolean usable() {
            return Math.abs(lat) < 89.9 && Math.abs(lon) <= 180 && !street.isEmpty()
                    && number.matches("[0-9][0-9A-Za-zА-Яа-яЁё ./-]{0,15}");
        }
    }

    static final class Plaque {
        final Road road;
        final String number;

        Plaque(Road road, String number) {
            this.road = road;
            this.number = number;
        }
    }

    /** A change of street needs two consecutive fixes. Never carry a house number onto another street. */
    static final class Tracker {
        private static final long STREET_HOLD_MS = 5_000;
        private static final long HOUSE_HOLD_MS = 2_200;
        private Road candidate, shown;
        private String number = "";
        private long previousFix = -1, confirmedAt;

        void accept(Road road, String house, long fixTime) {
            if (fixTime <= previousFix) return;
            if (road == null || road.label().isEmpty()) {
                candidate = null;
                number = "";
            } else {
                if (road.same(shown) || road.same(candidate) && fixTime - previousFix <= 3500) {
                    shown = road;
                    number = house;
                    confirmedAt = fixTime;
                } else {
                    number = "";
                }
                candidate = road;
            }
            previousFix = fixTime;
        }

        Plaque current(long now) {
            return shown == null || now - confirmedAt >= STREET_HOLD_MS ? null
                    : new Plaque(shown, now - confirmedAt < HOUSE_HOLD_MS ? number : "");
        }

        long nextChange(long now) {
            if (shown == null || now - confirmedAt >= STREET_HOLD_MS) return Long.MAX_VALUE;
            return !number.isEmpty() && now - confirmedAt < HOUSE_HOLD_MS
                    ? confirmedAt + HOUSE_HOLD_MS : confirmedAt + STREET_HOLD_MS;
        }
    }

    static String houseOnRight(RoadMatcher.Candidate path, SignMatcher.Fix fix, List<Address> addresses) {
        if (path == null || fix.accuracy > 8 || path.segment.road.name.isEmpty()
                || path.segment.road.motorway()) return "";
        RoadMatcher.Segment s = path.segment;
        String street = streetKey(s.road.name);
        double scale = RoadMatcher.METERS_PER_DEGREE * Math.cos(Math.toRadians(fix.lat));
        double ax = RoadMatcher.longitudeDelta(s.lonA, fix.lon) * scale;
        double ay = (s.latA - fix.lat) * RoadMatcher.METERS_PER_DEGREE;
        double dx = RoadMatcher.longitudeDelta(s.lonB, s.lonA) * scale;
        double dy = (s.latB - s.latA) * RoadMatcher.METERS_PER_DEGREE;
        double length = Math.hypot(dx, dy);
        Address best = null, second = null;
        double nearest = 75, alternative = Double.POSITIVE_INFINITY;
        for (Address a : addresses) {
            if (!street.equals(a.street)) continue;
            double x = RoadMatcher.longitudeDelta(a.lon, fix.lon) * scale;
            double y = (a.lat - fix.lat) * RoadMatcher.METERS_PER_DEGREE;
            double right = ((x - ax) * dy - (y - ay) * dx) / length * (path.forward ? 1 : -1);
            if (right <= Math.max(3, fix.accuracy) || right > 55) continue;
            if (Math.abs((x * dx + y * dy) / length) > 40) continue;
            double distance = Math.hypot(x, y);
            if (distance < nearest) {
                if (best != null && !a.number.equals(best.number)) {
                    second = best;
                    alternative = nearest;
                }
                best = a;
                nearest = distance;
            } else if (best != null && !a.number.equals(best.number) && distance < alternative) {
                second = a;
                alternative = distance;
            }
        }
        return best == null || second != null && alternative - nearest <= Math.max(3, fix.accuracy)
                ? "" : best.number;
    }

    static String streetKey(String value) {
        String key = clean(value, 120).toLowerCase(Locale.ROOT).replace('ё', 'е');
        for (String[] aliases : new String[][]{{"улица", "ул."}, {"проспект", "пр-т"}, {"переулок", "пер."},
                {"набережная", "наб."}, {"шоссе"}, {"проезд"}, {"бульвар", "бул."}}) {
            for (String name : aliases) {
                if (key.startsWith(name + " ")) return aliases[0] + ":" + key.substring(name.length() + 1);
                if (key.endsWith(" " + name)) return aliases[0] + ":" + key.substring(0, key.length() - name.length() - 1);
            }
        }
        return key;
    }

    private static String clean(String value, int cap) {
        if (value == null) return "";
        value = value.replaceAll("[\\p{Cntrl}]+", " ").trim().replaceAll("\\s+", " ");
        return value.length() > cap ? "" : value;
    }

    static String encode(String text) {
        try {
            return URLEncoder.encode(text, "UTF-8");
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static String decode(String encoded) {
        try {
            return URLDecoder.decode(encoded, "UTF-8");
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
