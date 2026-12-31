package io.github.burimbasic.roadsigns;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

final class RoadCache {
    static final long MIB = 1024L * 1024;
    private static final long RESERVE = 128 * MIB;
    static final long STAGING_SPACE = 64 * MIB;
    static final long MAX_TILE_BYTES = 32 * MIB;
    static final String LIMIT = "road_cache_limit_mib";
    static final String STATUS = "road_cache_status";
    static final Object LOCK = new Object();
    static final Set<String> OPEN = new HashSet<>();
    private static final String LEGACY = "auto-road-v1-";
    private static final String PREVIOUS = "auto-road-v2-";
    private static final String SIGNS_V3 = "auto-road-v3-";
    private static final String SIGNS_V4 = "auto-road-v4-";
    private static final String CAMERAS_V5 = "auto-road-v5-";
    private static final String PREVIOUS_CURRENT = "auto-road-v6-";
    private static final String LANES_V7 = "auto-road-v7-";
    private static final String LANES_V8 = "auto-road-v8-";
    private static final String LABELS_V9 = "auto-road-v9-";
    private static final String CURRENT = "auto-road-v10-";
    private final Context app;
    private final SharedPreferences prefs;

    RoadCache(Context app) {
        this.app = app;
        prefs = app.getSharedPreferences(OverlayService.PREFS, 0);
    }

    static int limitMiB(SharedPreferences prefs) {
        int value = prefs.getInt(LIMIT, 128);
        return value == 64 || value == 256 ? value : 128;
    }

    static String currentName(String name) {
        return CURRENT + name.substring(LEGACY.length());
    }

    static String formatBytes(long bytes) {
        return bytes < MIB
                ? String.format(Locale.US, "%.1f KiB", bytes / 1024.0)
                : String.format(Locale.US, "%.1f MiB", bytes / (double) MIB);
    }

    static String previousName(String legacy) {
        return PREVIOUS + legacy.substring(LEGACY.length());
    }

    String bestName(String legacy) {
        String current = currentName(legacy);
        if (app.getDatabasePath(current).isFile()) return current;
        String v9 = LABELS_V9 + legacy.substring(LEGACY.length());
        if (app.getDatabasePath(v9).isFile()) return v9;
        String v8 = LANES_V8 + legacy.substring(LEGACY.length());
        if (app.getDatabasePath(v8).isFile()) return v8;
        String v7 = LANES_V7 + legacy.substring(LEGACY.length());
        if (app.getDatabasePath(v7).isFile()) return v7;
        String v6 = PREVIOUS_CURRENT + legacy.substring(LEGACY.length());
        if (app.getDatabasePath(v6).isFile()) return v6;
        String v5 = CAMERAS_V5 + legacy.substring(LEGACY.length());
        if (app.getDatabasePath(v5).isFile()) return v5;
        String v4 = SIGNS_V4 + legacy.substring(LEGACY.length());
        if (app.getDatabasePath(v4).isFile()) return v4;
        String v3 = SIGNS_V3 + legacy.substring(LEGACY.length());
        if (app.getDatabasePath(v3).isFile()) return v3;
        String previous = previousName(legacy);
        return app.getDatabasePath(previous).isFile() ? previous : legacy;
    }

    private static boolean isTile(String name) {
        return (name.startsWith(LEGACY) || name.startsWith(PREVIOUS) || name.startsWith(SIGNS_V3) || name.startsWith(SIGNS_V4) || name.startsWith(CAMERAS_V5) || name.startsWith(PREVIOUS_CURRENT) || name.startsWith(LANES_V7) || name.startsWith(LANES_V8) || name.startsWith(LABELS_V9) || name.startsWith(CURRENT)) && name.endsWith(".db");
    }

    private File directory() {
        return app.getDatabasePath("roads.db").getParentFile();
    }

    private File[] tiles() {
        File[] files = directory().listFiles((dir, name) -> isTile(name));
        return files == null ? new File[0] : files;
    }

    private long size(File tile) {
        String path = tile.getPath();
        return tile.length() + new File(path + "-wal").length()
                + new File(path + "-shm").length() + new File(path + "-journal").length();
    }

    private long free() {
        File dir = directory();
        return (dir.isDirectory() ? dir : app.getFilesDir()).getUsableSpace();
    }

    boolean hasPrefetchSpace() {
        long used = 0;
        for (File tile : tiles()) used += size(tile);
        return used + 16 * MIB <= limitMiB(prefs) * MIB && free() >= RESERVE + STAGING_SPACE;
    }

    private Set<String> protectedTiles() {
        Set<String> pinned = new HashSet<>(prefs.getStringSet(OfflineArea.ACTIVE, Collections.emptySet()));
        pinned.addAll(prefs.getStringSet(OfflineArea.READY, Collections.emptySet()));
        Set<String> keep = new HashSet<>(OPEN);
        for (String tile : pinned) {
            keep.add(bestName(tile));
        }
        return keep;
    }

    // All file mutations and reads of open tiles share LOCK with OnlineRoads.
    String makeRoom(long incomingBytes, long stagingBytes, String replacing) {
        File[] files = tiles();
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        Set<String> keep = protectedTiles();
        long limit = limitMiB(prefs) * MIB;
        long used = 0;
        for (File tile : files) used += size(tile);

        // A successful replacement makes its legacy copy redundant. Keep it
        // until publication succeeds, and count its real disk space meanwhile.
        File older = replacing == null ? null : app.getDatabasePath(replacing);
        long reclaimable = older == null || OPEN.contains(replacing) ? 0 : size(older);
        for (File tile : files) {
            String name = tile.getName();
            if (keep.contains(name) || name.equals(replacing)) continue;
            String legacy = LEGACY + name.substring(LEGACY.length());
            boolean superseded = !name.equals(bestName(legacy));
            if (superseded || used - reclaimable + incomingBytes > limit || free() < RESERVE + stagingBytes) {
                long bytes = size(tile);
                if (app.deleteDatabase(name)) used -= bytes;
            }
        }
        report();
        if (free() < RESERVE + stagingBytes) return "Map downloads paused · low storage";
        if (used - reclaimable + incomingBytes > limit || (stagingBytes > 0 && used - reclaimable >= limit)) {
            return "Map downloads paused · cache limit reached";
        }
        return null;
    }

    void report() {
        File[] files = tiles();
        long used = 0;
        for (File tile : files) used += size(tile);
        int limit = limitMiB(prefs);
        String status = formatBytes(used) + " / " + limit + " MiB · " + files.length
                + (files.length == 1 ? " cached cell" : " cached cells");
        if (used > limit * MIB) status += "\nCache is above the limit";
        if (!status.equals(prefs.getString(STATUS, ""))) prefs.edit().putString(STATUS, status).apply();
    }

    void cleanStaging() {
        File[] temporary = directory().listFiles((dir, name) ->
                name.endsWith(".pending") && isTile(name.substring(0, name.length() - ".pending".length())));
        if (temporary != null) {
            for (File file : temporary) app.deleteDatabase(file.getName());
        }
        File[] csv = app.getCacheDir().listFiles((dir, name) ->
                (name.startsWith("roadsigns-area-") || name.startsWith("roadsigns-mirror-"))
                        && name.endsWith(".csv"));
        if (csv != null) {
            for (File file : csv) file.delete();
        }
    }
}
