package io.github.burimbasic.roadsigns;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/** Offline city boundaries for regions that return a city-level traffic score. */
final class TrafficCities {
    private final List<Polygon> polygons;

    private TrafficCities(List<Polygon> polygons) { this.polygons = polygons; }

    static TrafficCities read(InputStream source) throws IOException {
        List<Polygon> polygons = new ArrayList<>();
        try (BufferedReader input = new BufferedReader(new InputStreamReader(source, "UTF-8"))) {
            for (String line; (line = input.readLine()) != null; ) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] fields = line.split("\t");
                if (fields.length < 2) throw new IOException("Missing city polygon");
                polygons.add(new Polygon(Integer.parseInt(fields[0]), fields));
            }
        }
        return new TrafficCities(polygons);
    }

    int regionAt(double lat, double lon) {
        for (Polygon polygon : polygons) if (polygon.contains(lat, lon)) return polygon.region;
        return 0;
    }

    private static final class Polygon {
        final int region;
        final Ring[] rings;

        Polygon(int region, String[] fields) throws IOException {
            this.region = region;
            rings = new Ring[fields.length - 1];
            for (int i = 0; i < rings.length; i++) rings[i] = new Ring(fields[i + 1]);
        }

        boolean contains(double lat, double lon) {
            if (!rings[0].contains(lat, lon)) return false;
            for (int i = 1; i < rings.length; i++) if (rings[i].contains(lat, lon)) return false;
            return true;
        }
    }

    private static final class Ring {
        final double[] lats, lons;
        double south = 90, north = -90, west = 180, east = -180;

        Ring(String points) throws IOException {
            String[] vertices = points.split(" ");
            if (vertices.length < 3) throw new IOException("Short city boundary");
            lats = new double[vertices.length];
            lons = new double[vertices.length];
            for (int i = 0; i < vertices.length; i++) {
                String[] xy = vertices[i].split(",", -1);
                if (xy.length != 2) throw new IOException("Invalid city coordinate");
                double lat = Double.parseDouble(xy[0]), lon = Double.parseDouble(xy[1]);
                if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) throw new IOException("Invalid city coordinate");
                lats[i] = lat;
                lons[i] = lon;
                south = Math.min(south, lat);
                north = Math.max(north, lat);
                west = Math.min(west, lon);
                east = Math.max(east, lon);
            }
        }

        boolean contains(double lat, double lon) {
            if (!(lat >= south && lat <= north && lon >= west && lon <= east)) return false;
            boolean inside = false;
            for (int i = 0, j = lats.length - 1; i < lats.length; j = i++) {
                if ((lats[i] > lat) != (lats[j] > lat) &&
                        lon < lons[i] + (lons[j] - lons[i]) * (lat - lats[i]) / (lats[j] - lats[i])) {
                    inside = !inside;
                }
            }
            return inside;
        }
    }
}
