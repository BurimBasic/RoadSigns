package io.github.burimbasic.roadsigns;

import java.util.LinkedHashMap;
import java.util.Map;

final class CameraApproach {
    static final int DEFAULT_SHOW_METERS = 500;
    static final int DEFAULT_SOUND_METERS = 200;
    static final int MAX_METERS = 2000;
    private static final long APPROACH_GAP_MS = 60_000;

    final long id;
    final double distance;

    CameraApproach(long id, double distance) {
        this.id = id;
        this.distance = distance;
    }

    static String label(double distance) {
        int step = distance >= 100 ? 100 : 10;
        int down = (int) (distance / step) * step;
        return down == 0 ? "<10 м" : down + " м";
    }

    // Remember a camera even when a GPS update briefly loses its match.
    static final class SoundGate {
        private final Map<Long, Long> heard = new LinkedHashMap<>();

        boolean shouldPlay(CameraApproach ahead, int threshold, boolean enabled, long elapsed) {
            if (ahead == null) return false;
            Long last = heard.get(ahead.id);
            if (last != null && elapsed - last < APPROACH_GAP_MS) {
                heard.put(ahead.id, elapsed);
                return false;
            }
            if (!enabled || ahead.distance > threshold || ahead.distance <= 0) return false;
            heard.put(ahead.id, elapsed);
            if (heard.size() > 32) heard.remove(heard.keySet().iterator().next());
            return true;
        }
    }
}
