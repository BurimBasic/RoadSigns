package io.github.burimbasic.roadsigns;

import java.util.HashMap;
import java.util.Map;

public final class MapTileTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) {
        MapTile tile = MapTile.at(55.2, 37.2);
        check(tile.name.equals(MapTile.at(55.2001, 37.2001).name));
        check(!tile.name.equals(MapTile.at(55.4, 37.4).name));
        check(tile.south < 55.2 && tile.north > 55.2 && tile.west < 37.2 && tile.east > 37.2);
        check(tile.query().contains("out geom("));
        check(MapTile.at(30, 180).east == 180 && MapTile.at(30, -180).west == -180);
        check(MapTile.at(Double.NaN, 0) == null && MapTile.at(88, 0) == null);
        java.util.Set<String> pack = MapTile.square(55.2, 37.2, 100);
        check(pack.size() >= 400 && pack.size() <= 500 && pack.contains(tile.name));
        check(MapTile.named(tile.name).query().equals(tile.query()));
        check(MapTile.square(30, 179.99, 50).contains(MapTile.at(30, -179.99).name));
        Map<String, String> tags = new HashMap<>();
        tags.put("highway", "residential");
        tags.put("maxspeed", "50");
        tags.put("maxspeed:forward", "60 km/h");
        int[] limits = OsmLimits.forWay(tags);
        check(limits[0] == 60 && limits[1] == 50);
        tags.put("oneway", "-1");
        limits = OsmLimits.forWay(tags);
        check(limits[0] == -1 && limits[1] == 50);
        tags.put("maxspeed:conditional", "30 @ (wet)");
        limits = OsmLimits.forWay(tags);
        check(limits[0] == 0 && limits[1] == 0);
        double lat = 55.2, lon = 37.2;
        MapTile north = MapTile.at(lat + .045, lon), south = MapTile.at(lat - .045, lon);
        check(tile.priority(lat, lon, 0) < north.priority(lat, lon, 0));
        check(north.priority(lat, lon, 0) < south.priority(lat, lon, 0));
        check(south.priority(lat, lon, 180) < north.priority(lat, lon, 180));
        check(north.priority(lat, lon, Double.NaN) < MapTile.at(lat + .15, lon).priority(lat, lon, Double.NaN));
        check(MapTile.nearby(lat, lon, 0).contains(north.name));
        check(!MapTile.nearby(lat, lon, 0).contains(south.name));
        check(MapTile.nearby(lat, lon, Double.NaN).contains(tile.name));
        check(MapTile.nearby(30, 179.99, 90).contains(MapTile.at(30, -179.95).name));
        MapTile lower = MapTile.at(55.2, 37.2);
        double seam = lower.north - .005;
        MapTile upper = MapTile.at(seam + .0005, 37.2);
        check(!upper.name.equals(lower.name));
        check(MapTile.cachedAt(seam + .0005, 37.2, lower.name::equals).name.equals(lower.name));
        check(MapTile.cachedAt(seam + .0005, 37.2, name -> true).name.equals(upper.name));
        check(MapTile.cachedAt(seam + .0025, 37.2, lower.name::equals) == null);
        check(MapTile.cachedAt(seam + .0005, 37.2, name -> false) == null);
        // East/west margins overlap within a latitude band as well.
        MapTile next = MapTile.at(lat, lon + .08);
        MapTile currentSide = MapTile.at(lat, (next.east + next.west) / 2);
        double longitudeSeam = currentSide.east - .005 / Math.cos(Math.toRadians((next.north + next.south) / 2));
        double across = longitudeSeam + .0005;
        check(!MapTile.at(lat, across).name.equals(currentSide.name));
        check(MapTile.cachedAt(lat, across, currentSide.name::equals).name.equals(currentSide.name));
        check(MapTile.cachedAt(30, 180, MapTile.at(30, -180).name::equals) == null);
        System.out.println("Automatic area and GPS download ordering checks passed");
    }
}
