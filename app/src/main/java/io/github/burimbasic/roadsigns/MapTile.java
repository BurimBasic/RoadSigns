package io.github.burimbasic.roadsigns;

import java.util.Locale;
import java.util.LinkedHashSet;
import java.util.Set;

final class MapTile {
    private static final double STEP = 0.045;
    final String name;
    final double south, west, north, east;
    private final double centerLat, centerLon;

    private MapTile(String name, double south, double west, double north, double east, double centerLat, double centerLon) {
        this.name = name;
        this.south = south;
        this.west = west;
        this.north = north;
        this.east = east;
        this.centerLat = centerLat;
        this.centerLon = centerLon;
    }

    static MapTile at(double lat, double lon) {
        if (!(Math.abs(lat) < 85 && Math.abs(lon) <= 180)) return null;
        int row = (int) Math.floor((lat + 90) / STEP);
        int columns = columns(row);
        int column = Math.min(columns - 1, (int) Math.floor((lon + 180) * columns / 360));
        return of(row, column);
    }

    private static int columns(int row) {
        double center = (row + 0.5) * STEP - 90;
        return (int) Math.ceil(360 * Math.cos(Math.toRadians(center)) / STEP);
    }

    static MapTile named(String name) {
        String[] parts = name.substring("auto-road-v1-".length(), name.length() - 3).split("-");
        return of(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
    }

    static Set<String> square(double lat, double lon, int km) {
        Set<String> names = new LinkedHashSet<>();
        if (at(lat, lon) == null || km < 5 || km > 100) return names;
        double half = km / (2 * 111.195);
        double south = Math.max(-85, lat - half), north = Math.min(85, lat + half);
        int first = (int) Math.floor((south + 90) / STEP);
        int last = (int) Math.floor((north + 90) / STEP);
        double halfLon = half / Math.cos(Math.toRadians(lat));
        for (int row = first; row <= last; row++) {
            int columns = columns(row);
            double width = 360.0 / columns;
            int west = (int) Math.floor((lon + 180 - halfLon) / width);
            int east = (int) Math.floor((lon + 180 + halfLon) / width);
            for (int col = west; col <= east; col++) {
                int wrapped = ((col % columns) + columns) % columns;
                names.add(of(row, wrapped).name);
            }
        }
        return names;
    }

    private static MapTile of(int row, int column) {
        double south = row * STEP - 90;
        double scale = Math.cos(Math.toRadians(south + STEP / 2));
        double width = 360.0 / columns(row);
        double west = column * width - 180;
        double margin = 0.005;
        return new MapTile("auto-road-v1-" + row + "-" + column + ".db",
                south - margin, Math.max(-180, west - margin / scale),
                south + STEP + margin, Math.min(180, west + width + margin / scale),
                south + STEP / 2, west + width / 2);
    }

    static Set<String> nearby(double lat, double lon, double bearing) {
        Set<String> names = new LinkedHashSet<>();
        MapTile here = at(lat, lon);
        if (here == null) return names;
        names.add(here.name);
        if (validBearing(bearing)) {
            double radians = Math.toRadians(bearing);
            for (double km : new double[]{2.5, 5, 7.5, 10}) {
                double y = lat + km * Math.cos(radians) / 111.195;
                double x = lon + km * Math.sin(radians) / (111.195 * Math.cos(Math.toRadians(lat)));
                MapTile ahead = at(y, wrapLongitude(x));
                if (ahead != null) names.add(ahead.name);
            }
        } else {
            names.addAll(square(lat, lon, 10));
        }
        return names;
    }

    double priority(double lat, double lon, double bearing) {
        MapTile here = at(lat, lon);
        if (here != null && name.equals(here.name)) return -1;
        double northKm = (centerLat - lat) * 111.195;
        double eastKm = wrapLongitude(centerLon - lon) * 111.195 * Math.cos(Math.toRadians(lat));
        double distance = Math.hypot(northKm, eastKm);
        if (!validBearing(bearing)) return distance;
        double angle = Math.toRadians(bearing);
        double ahead = northKm * Math.cos(angle) + eastKm * Math.sin(angle);
        double across = Math.abs(eastKm * Math.cos(angle) - northKm * Math.sin(angle));
        // Prefer nearby cells in the forward corridor. Distance still bounds the advantage.
        return distance + 2 * across + (ahead < 0 ? 8 : 0);
    }

    private static boolean validBearing(double bearing) {
        return bearing >= 0 && bearing < 360;
    }

    private static double wrapLongitude(double lon) {
        return (lon + 540) % 360 - 180;
    }

    String query() {
        String bounds = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", south, west, north, east);
        return "[out:xml][timeout:20][maxsize:33554432];way[highway~\"^(motorway|trunk|primary|"
                + "secondary|tertiary)(_link)?$|^(unclassified|residential|living_street|service|road|track)$\"]"
                + "(" + bounds + ")->.roads;"
                + "(node[traffic_sign](" + bounds + ");node[highway=speed_camera](" + bounds + ");"
                + "node[\"traffic_sign:forward\"](" + bounds + ");"
                + "node[\"traffic_sign:backward\"](" + bounds + ");"
                + "node(w.roads)[highway~\"^(stop|give_way|crossing)$\"](" + bounds + "););out body;"
                + "rel[type=enforcement][enforcement~\"^(maxspeed|traffic_signals|red_light)$\"](" + bounds + ");out body;"
                + ".roads out geom(" + bounds + ");";
    }
}
