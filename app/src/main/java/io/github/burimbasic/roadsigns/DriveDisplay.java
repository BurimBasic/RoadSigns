package io.github.burimbasic.roadsigns;

final class DriveDisplay {
    static final double START_KMH = 5;
    static final long STOP_MS = 120_000;
    static final int DEFAULT_FIRST = 5, DEFAULT_SECOND = 15;
    static final int MAX_THRESHOLD = 60;
    static final double MAX_KMH = 160;
    private static final double ZERO_KMH = 0.5;
    private boolean active;
    private long stoppedSince = -1;

    boolean update(double speedKmh, long now, boolean stablePosition) {
        if (validSpeed(speedKmh)) {
            if (speedKmh >= START_KMH) {
                active = true;
                stoppedSince = -1;
            } else if (active && (speedKmh < ZERO_KMH || stablePosition)) {
                if (stoppedSince < 0) stoppedSince = now;
            } else {
                stoppedSince = -1;
            }
        }
        // A missing speed or outlier does not count as movement after a confirmed stop.
        if (stoppedSince >= 0 && now - stoppedSince >= STOP_MS) {
            active = false;
            stoppedSince = -1;
        }
        return active;
    }

    static boolean validSpeed(double speedKmh) {
        return speedKmh >= 0 && speedKmh <= MAX_KMH;
    }

    static int shownSpeed(double speedKmh) {
        return validSpeed(speedKmh) ? (int) Math.round(speedKmh) : -1;
    }

    /** Display-only grace period. GPS and movement decisions use the live sample. */
    static final class SpeedReadout {
        private static final long HOLD_MS = 2_000;
        private long measuredAt = -1;
        private int speed = -1;

        void observe(double kmh, long fixTime) {
            if (fixTime <= measuredAt || !validSpeed(kmh)) return;
            measuredAt = fixTime;
            speed = shownSpeed(kmh);
        }

        int current(long now) {
            return measuredAt >= 0 && now >= measuredAt && now - measuredAt < HOLD_MS ? speed : -1;
        }

        long nextChange(long now) {
            return current(now) >= 0 ? measuredAt + HOLD_MS : Long.MAX_VALUE;
        }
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

    static float slotCenter(int width, int size, int gap, int slot, boolean fromLeft) {
        float offset = size / 2f + slot * (size + gap);
        return fromLeft ? offset : width - offset;
    }

    static long blinkHalfPeriod(int level) {
        return level == 2 ? 300 : level == 1 ? 700 : 0;
    }
}
