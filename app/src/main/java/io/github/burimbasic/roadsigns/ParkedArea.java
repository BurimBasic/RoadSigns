package io.github.burimbasic.roadsigns;

import android.content.SharedPreferences;
import android.location.Location;
import android.os.SystemClock;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

final class ParkedArea {
    private static final long STILL_MS = 15000;
    private static final long POLL_MS = 3000;
    private static final String REQUEST = "cover_requested_km";
    private static final String ACTIVE = "cover_active";
    private static final String READY = "cover_ready";
    static final String STATUS = "cover_status";
    private final SharedPreferences prefs;
    private final OnlineRoads roads;
    private Location stationaryOrigin;
    private long stillSince;
    private long lastPoll = -POLL_MS;

    ParkedArea(SharedPreferences prefs, OnlineRoads roads) {
        this.prefs = prefs;
        this.roads = roads;
    }

    static void request(SharedPreferences prefs, int size) {
        prefs.edit().putInt(REQUEST, size).putString(STATUS, "Waiting for GPS and a stop").apply();
    }

    static void cancel(SharedPreferences prefs) {
        prefs.edit().remove(REQUEST).remove(ACTIVE).putString(STATUS, "Offline area download cancelled").apply();
    }

    void poll(Location fix, long ageMs) {
        long now = SystemClock.elapsedRealtime();
        if (fix == null || ageMs < 0 || ageMs > 3000 || !fix.hasAccuracy() ||
                fix.getAccuracy() > 25 || (fix.hasSpeed() && fix.getSpeed() > 0.8f)) {
            stationaryOrigin = null;
        } else if (stationaryOrigin == null || stationaryOrigin.distanceTo(fix) > 12) {
            stationaryOrigin = new Location(fix);
            stillSince = now;
        }
        if (now - lastPoll < POLL_MS) return;
        lastPoll = now;
        int requested = prefs.getInt(REQUEST, 0);
        Set<String> active = prefs.getStringSet(ACTIVE, Collections.emptySet());
        if (requested == 0 && active.isEmpty()) return;
        if (stationaryOrigin == null || now - stillSince < STILL_MS) {
            status("Paused until parked and GPS settles");
            return;
        }
        if (requested != 0) {
            active = MapTile.square(fix.getLatitude(), fix.getLongitude(), requested);
            if (active.isEmpty()) {
                status("GPS location outside map coverage");
                return;
            }
            prefs.edit().putStringSet(ACTIVE, new HashSet<>(active)).remove(REQUEST).apply();
        }
        if (!roads.canPrefetch()) {
            status("Area paused: less than 128 MiB free");
            return;
        }
        String next = null;
        int done = 0;
        for (String tile : active) {
            if (roads.contains(tile)) done++;
            else if (roads.retryDue(tile) && (next == null || tile.compareTo(next) < 0)) next = tile;
        }
        if (done == active.size()) {
            prefs.edit().putStringSet(READY, new HashSet<>(active)).remove(ACTIVE)
                    .putString(STATUS, "Offline area ready (" + done + " cells)").apply();
            return;
        }
        status("Offline area: " + done + " / " + active.size() + " cells");
        if (next != null) roads.request(MapTile.named(next));
    }

    private void status(String text) {
        if (!text.equals(prefs.getString(STATUS, ""))) prefs.edit().putString(STATUS, text).apply();
    }
}
