package io.github.burimbasic.roadsigns;

final class DriveDisplay {
    static final double START_KMH = 5;
    static final long STOP_MS = 120_000;
    static final int DEFAULT_FIRST = 5, DEFAULT_SECOND = 15;
    static final int MAX_THRESHOLD = 60;
    private static final double ZERO_KMH = 0.5; // GPS values that round to a displayed 0.
    private boolean active;
    private long stoppedSince = -1;

    boolean update(double speedKmh, long fixTimeMs) {
        if (!validSpeed(speedKmh)) {
            stoppedSince = -1;
            return false;
        }
        if (speedKmh >= START_KMH) active = true;
        if (speedKmh >= ZERO_KMH) {
            stoppedSince = -1;
        } else if (active) {
            if (stoppedSince < 0) stoppedSince = fixTimeMs;
            if (fixTimeMs - stoppedSince >= STOP_MS) {
                stoppedSince = -1;
                active = false;
            }
        }
        return active;
    }

    static boolean validSpeed(double speedKmh) {
        return speedKmh >= 0 && !Double.isInfinite(speedKmh);
    }

    static int first(int value) {
        return Math.max(0, Math.min(MAX_THRESHOLD - 1, value));
    }

    static int second(int first, int value) {
        return Math.max(first + 1, Math.min(MAX_THRESHOLD, value));
    }

    static int overspeed(double speedKmh, int limit, int first, int second) {
        if (limit <= 0 || !validSpeed(speedKmh)) return 0;
        double excess = speedKmh - limit;
        if (excess > second) return 2;
        return excess > first ? 1 : 0;
    }

    static float slotCenterFromRight(int width, int size, int gap, int slot) {
        return width - size / 2f - slot * (size + gap);
    }

    static long blinkHalfPeriod(int level) {
        return level == 2 ? 300 : level == 1 ? 700 : 0;
    }
}
