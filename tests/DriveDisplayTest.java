package io.github.burimbasic.roadsigns;

public final class DriveDisplayTest {
    private static void expect(boolean condition, String meaning) {
        if (!condition) throw new AssertionError(meaning);
    }

    private static void speedReadout() {
        DriveDisplay.SpeedReadout speed = new DriveDisplay.SpeedReadout();
        expect(speed.current(1_000) == -1, "The speed circle starts empty before the first measurement");
        speed.observe(0, 1_000);
        expect(speed.current(1_000) == 0, "A stationary GPS reading displays zero");
        speed.observe(47.4, 2_000);
        expect(speed.current(2_000) == 47 && speed.nextChange(2_000) == 4_000, "Start the two-second hold on a valid sample");
        speed.observe(Double.NaN, 3_000);
        speed.observe(164, 3_500);
        speed.observe(32, 1_950);
        speed.observe(47.4, 2_000);
        expect(speed.current(3_999) == 47, "Missing, impossible, stale and repeated samples cannot move the deadline");
        expect(speed.current(4_000) == -1 && speed.nextChange(4_000) == Long.MAX_VALUE,
                "The circle becomes empty at exactly two seconds");
        speed.observe(36, 4_010);
        expect(speed.current(4_010) == 36 && speed.nextChange(4_010) == 6_010, "New speed is shown immediately");
    }

    public static void main(String[] args) {
        speedReadout();
        DriveDisplay state = new DriveDisplay();
        expect(!state.update(4.99, 0, false), "starts only at five");
        expect(state.update(5, 1_000, false), "starts at five");
        expect(state.update(2, 2_000, false), "stays visible while crawling");
        expect(state.update(0, 3_000, false), "starts stationary grace");
        expect(state.update(0, 122_999, false), "visible right before two minutes");
        expect(!state.update(0, 123_000, false), "hidden at two minutes");
        expect(!state.update(3, 124_000, false), "stays hidden below five");
        expect(state.update(5, 125_000, false), "returns at five");
        expect(state.update(.3, 126_000, false), "GPS noise displayed as zero");
        expect(state.update(1, 200_000, false), "movement clears the stationary timer");
        expect(state.update(0, 201_000, false), "a new stop starts a new timer");
        expect(state.update(Double.NaN, 320_999, false), "a missing fix doesn't reset the parking timer");
        expect(!state.update(161, 321_000, false), "an invalid speed doesn't restart a parked overlay");
        expect(!state.update(4, 321_100, false), "still parked below five");
        expect(state.update(5, 322_000, false), "moving restarts the overlay");
        expect(state.update(1.7, 323_000, true), "GPS jitter at a fixed position starts parking grace");
        expect(!state.update(1.9, 443_000, true), "jitter does not keep signs visible past two minutes");
        expect(DriveDisplay.shownSpeed(160) == 160, "160 km/h is still valid");
        expect(DriveDisplay.shownSpeed(160.1) == -1, "an outlier has no speed value");
        expect(DriveDisplay.shownSpeed(Double.NaN) == -1, "missing speed cannot appear as zero");
        expect(DriveDisplay.overspeed(161, 60, 5, 15) == 0, "an outlier never triggers blinking");
        expect(DriveDisplay.slotCenter(350, 80, 10, 0, true) == 40
                && DriveDisplay.slotCenter(350, 80, 10, 1, true) == 130, "left-side order");

        expect(!RoadRules.isParking("RU:6.4"), "the parking sign alone is not a paid parking restriction");
        expect(RoadRules.isParking(RoadRules.PAID_PARKING), "paid parking is curb-only");
        expect(DriveDisplay.overspeed(65, 60, 5, 15) == 0, "first threshold inclusive");
        expect(DriveDisplay.overspeed(65.01, 60, 5, 15) == 1, "over first threshold");
        expect(DriveDisplay.overspeed(75, 60, 5, 15) == 1, "second threshold inclusive");
        expect(DriveDisplay.overspeed(75.01, 60, 5, 15) == 2, "over second threshold");
        expect(DriveDisplay.overspeed(80, 0, 5, 15) == 0, "no warning without an applicable limit");
        expect(DriveDisplay.second(15, 5) == 16, "second threshold above first");
        expect(DriveDisplay.blinkHalfPeriod(2) < DriveDisplay.blinkHalfPeriod(1), "second warning faster");
        System.out.println("Drive display checks passed");
    }
}
