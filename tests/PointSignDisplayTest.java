package io.github.burimbasic.roadsigns;

import java.util.Collections;
import java.util.List;

public final class PointSignDisplayTest {
    private static double degrees(double meters) { return meters / RoadMatcher.METERS_PER_DEGREE; }

    private static SignMatcher.Fix fix(double meters, double speed) {
        return new SignMatcher.Fix(degrees(meters), 0, 0, speed, 2, 0);
    }

    private static PointSignDisplay.Point point(String code, double meters) {
        return new PointSignDisplay.Point(code, degrees(meters), 0, 0, 1);
    }

    private static void expect(boolean good, String message) {
        if (!good) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        PointSignDisplay state = new PointSignDisplay();
        List<PointSignDisplay.Point> crossing = Collections.singletonList(point("RU:5.19.1", 0));
        expect(PointSignDisplay.leadMeters(10) == 30, "three seconds at 36 km/h");
        state.update(crossing, fix(-30, 10), 1000, 1000);
        state.update(Collections.emptyList(), fix(-2, 0), 4000, 4000);
        state.update(Collections.emptyList(), fix(-2, 0), 9500, 9500);
        expect(state.visible(9500).contains("RU:5.19.1"), "waiting before the crossing does not start the exit timer");
        state.update(Collections.emptyList(), fix(2, 4), 10500, 10500);
        long leave = 10000 + 1000 - PointSignDisplay.SLIDE_MS;
        expect(state.nextChange(10500) == leave, "exit animation finishes one second after interpolated passage");
        expect(state.visible(leave - 1).contains("RU:5.19.1"), "warning still visible before retraction");
        expect(state.visible(leave).isEmpty(), "start retracting at the deadline");
        state.update(crossing, fix(-1, 4), 11100, 11100);
        expect(state.visible(11100).isEmpty(), "backward GPS jitter cannot retrigger the crossing");

        state.reset();
        state.update(crossing, fix(-12, 4), 12000, 12000);
        state.lostApproach(15000);
        expect(state.visible(15000).isEmpty(), "an unconfirmed crossing expires when GPS or matching is lost");

        state.reset();
        List<PointSignDisplay.Point> exit = Collections.singletonList(point("city_end:Баковка", 0));
        state.update(exit, fix(-4, 8), 20000, 20000);
        expect(state.visible(24999).contains("city_end:Баковка"), "town sign holds for five seconds");
        List<PointSignDisplay.Point> entry = Collections.singletonList(point("city_begin:Новоивановское", 12));
        state.update(entry, fix(5, 8), 21200, 21200);
        expect(state.visible(21200).equals(Collections.singletonList("city_begin:Новоивановское")),
                "next town entrance replaces the preceding town exit");
        expect(state.visible(21200 + 5000 + PointSignDisplay.SLIDE_MS - 1).size() == 1, "new town gets its own hold");
        expect(state.visible(21200 + 5000 + PointSignDisplay.SLIDE_MS).isEmpty(), "town times out after hold");
        System.out.println("Point sign approach, passage, stationary fix and town priority checks passed");
    }
}
