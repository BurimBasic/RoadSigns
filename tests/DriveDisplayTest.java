package io.github.burimbasic.roadsigns;

public final class DriveDisplayTest {
    private static void expect(boolean condition, String meaning) {
        if (!condition) throw new AssertionError(meaning);
    }

    public static void main(String[] args) {
        DriveDisplay state = new DriveDisplay();
        expect(!state.update(4.99, 0), "starts only at five");
        expect(state.update(5, 1_000), "starts at five");
        expect(state.update(2, 2_000), "stays visible while crawling");
        expect(state.update(0, 3_000), "starts stationary grace");
        expect(state.update(0, 122_999), "visible right before two minutes");
        expect(!state.update(0, 123_000), "hidden at two minutes");
        expect(!state.update(3, 124_000), "stays hidden below five");
        expect(state.update(5, 125_000), "returns at five");
        expect(state.update(.3, 126_000), "GPS noise displayed as zero");
        expect(state.update(1, 200_000), "movement clears the stationary timer");
        expect(state.update(0, 201_000), "a new stop starts a new timer");
        expect(!state.update(Double.NaN, 350_000), "missing speed cannot imply stationary");
        expect(state.update(0, 351_000), "does not count the GPS gap towards the stationary timer");
        expect(!state.update(0, 471_000), "new two-minute stop expires");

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
