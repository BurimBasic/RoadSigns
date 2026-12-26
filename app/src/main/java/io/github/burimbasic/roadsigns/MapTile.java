package io.github.burimbasic.roadsigns;

import java.util.Locale;

final class MapTile {
    private static final double STEP = 0.045;
    final String name;
    final double south, west, north, east;

    private MapTile(String name, double south, double west, double north, double east) {
        this.name = name;
        this.south = south;
        this.west = west;
        this.north = north;
        this.east = east;
    }

    static MapTile at(double lat, double lon) {
        if (!(Math.abs(lat) < 85 && Math.abs(lon) <= 180)) return null;
        int row = (int) Math.floor((lat + 90) / STEP);
        double south = row * STEP - 90;
        double scale = Math.cos(Math.toRadians(south + STEP / 2));
        int columns = (int) Math.ceil(360 * scale / STEP);
        double width = 360.0 / columns;
        int column = Math.min(columns - 1, (int) Math.floor((lon + 180) / width));
        double west = column * width - 180;
        double margin = 0.003;
        return new MapTile("auto-road-v1-" + row + "-" + column + ".db",
                south - margin, Math.max(-180, west - margin / scale),
                south + STEP + margin, Math.min(180, west + width + margin / scale));
    }

    String query() {
        String bounds = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", south, west, north, east);
        return "[out:xml][timeout:25][maxsize:33554432];way[highway~\"^(motorway|trunk|primary|"
                + "secondary|tertiary)(_link)?$|^(unclassified|residential|living_street|service|road|track)$\"]"
                + "(" + bounds + ");out geom(" + bounds + ");";
    }
}
