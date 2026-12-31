package io.github.burimbasic.roadsigns;

import android.content.SharedPreferences;
import android.location.Location;
import android.os.SystemClock;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

final class OfflineArea {
    private static final long POLL_MS = 1000;
    private static final String REQUEST = "cover_requested_km";
    private static final String CENTER = "cover_center";
    static final String ACTIVE = "cover_active";
    static final String READY = "cover_ready";
    static final String STATUS = "cover_status";
    private final SharedPreferences prefs;
    private final OnlineRoads roads;
    private long lastPoll = -POLL_MS;

    OfflineArea(SharedPreferences prefs, OnlineRoads roads) {
        this.prefs = prefs;
        this.roads = roads;
    }

    static void request(SharedPreferences prefs, int size) {
        prefs.edit().putInt(REQUEST, size).putString(STATUS, "Offline area: finding GPS position").apply();
    }

    static void cancel(SharedPreferences prefs) {
        prefs.edit().remove(REQUEST).remove(ACTIVE).putString(STATUS, "Offline area download cancelled").apply();
    }

    void poll(Location fix, long ageMs, boolean connected) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastPoll < POLL_MS) return;
        lastPoll = now;
        int requested = prefs.getInt(REQUEST, 0);
        Set<String> active = prefs.getStringSet(ACTIVE, Collections.emptySet());
        String waiting = OfflineGps.waitingReason(fix != null, ageMs,
                fix != null && fix.hasAccuracy(), fix == null ? 0 : fix.getAccuracy());
        double lat = waiting == null ? fix.getLatitude() : Double.NaN;
        double lon = waiting == null ? fix.getLongitude() : Double.NaN;
        double speed = waiting == null && fix.hasSpeed() ? fix.getSpeed() * 3.6 : Double.NaN;
        double bearing = ageMs <= 3000 && DriveDisplay.validSpeed(speed) && speed >= DriveDisplay.START_KMH
                && fix.hasBearing() ? fix.getBearing() : Double.NaN;
        if (requested != 0) {
            // GPS is needed once to choose the center. The saved tile queue
            // can run independently even if the device later loses its fix.
            if (waiting != null) {
                status(waiting);
                return;
            }
            active = MapTile.square(fix.getLatitude(), fix.getLongitude(), requested);
            if (active.isEmpty()) {
                status("GPS location outside map coverage");
                return;
            }
            prefs.edit().putStringSet(ACTIVE, new HashSet<>(active))
                    .putString(CENTER, lat + "," + lon).remove(REQUEST).apply();
        }
        Set<String> candidates = new HashSet<>(active);
        if (connected && waiting == null) {
            if (active.isEmpty() && Double.isNaN(bearing) && roads.hasBackgroundSpace()) {
                candidates.addAll(MapTile.square(lat, lon, 100));
            }
            else if (!Double.isNaN(bearing)) candidates.addAll(MapTile.nearby(lat, lon, bearing));
            MapTile here = MapTile.at(lat, lon);
            if (here != null) candidates.add(here.name);
        } else if (connected && !active.isEmpty()) {
            String[] center = prefs.getString(CENTER, "").split(",");
            if (center.length == 2) {
                try {
                    lat = Double.parseDouble(center[0]);
                    lon = Double.parseDouble(center[1]);
                } catch (NumberFormatException ignored) {
                    lat = Double.NaN;
                }
            }
        }
        MapTile next = null;
        double nearest = Double.POSITIVE_INFINITY;
        int done = 0;
        long stored = 0;
        Set<String> measured = active.isEmpty() && Double.isNaN(bearing) && waiting == null
                ? MapTile.square(lat, lon, 100) : active;
        for (String tile : measured) {
            long bytes = roads.storedBytes(tile);
            if (bytes > 0) {
                done++;
                stored += bytes;
            }
        }
        String progress = done + " / " + measured.size() + " cells · " + RoadCache.formatBytes(stored);
        if (!active.isEmpty() && done == active.size()) {
            prefs.edit().putStringSet(READY, new HashSet<>(active)).remove(ACTIVE)
                    .putString(STATUS, "Offline area ready · " + progress).apply();
        } else if (!active.isEmpty()) {
            status("Offline area · " + progress);
        } else if (!measured.isEmpty()) {
            status("Nearby offline area · " + progress);
        }
        if (!connected) return;
        for (String name : candidates) {
            if (roads.containsCurrentData(name) || !roads.retryDue(name)) continue;
            MapTile tile = MapTile.named(name);
            double cost = Double.isNaN(lat) ? 0 : tile.priority(lat, lon, bearing);
            if (next == null || cost < nearest || (cost == nearest && name.compareTo(next.name) < 0)) {
                next = tile;
                nearest = cost;
            }
        }
        if (next != null) roads.request(next);
    }

    private void status(String text) {
        if (!text.equals(prefs.getString(STATUS, ""))) prefs.edit().putString(STATUS, text).apply();
    }
}
