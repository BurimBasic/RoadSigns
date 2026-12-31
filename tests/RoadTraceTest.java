package io.github.burimbasic.roadsigns;

import java.util.Arrays;
import java.util.List;

public final class RoadTraceTest {
    private static double degrees(double meters) { return meters / RoadMatcher.METERS_PER_DEGREE; }

    private static RoadMatcher.Segment road(double east, double start, double end, int limit) {
        return new RoadMatcher.Segment(degrees(start), degrees(east), degrees(end), degrees(east), limit, -1);
    }

    private static void expect(RoadTrace trace, List<RoadMatcher.Segment> roads, double north, double east,
            long time, int limit) {
        SignMatcher.Fix fix = new SignMatcher.Fix(degrees(north), degrees(east), 0, 12, 8, 0);
        RoadMatcher.Match match = trace.update(fix, time, roads, 10);
        if (match.limit != limit) throw new AssertionError("At " + north + "m expected " + limit + ", got "
                + match.limit + " (" + match.reason + ")");
    }

    public static void main(String[] args) {
        List<RoadMatcher.Segment> parallel = Arrays.asList(road(0, -30, 25, 60), road(0, 25, 110, 60),
                road(12, 10, 110, 40));
        RoadTrace trace = new RoadTrace();
        expect(trace, parallel, -16, 0, 1000, 60);
        expect(trace, parallel, 0, 0, 2250, 60);
        expect(trace, parallel, 12, 0, 3250, 60);
        expect(trace, parallel, 37, 0, 5250, 60);
        expect(trace, parallel, 48, 12, 6250, 0); // GPS is now on the other road. Do not retain 60.
        expect(trace, parallel, 60, 12, 7250, 0);
        trace.reset();
        expect(trace, parallel, 37, 0, 1000, 0); // Cold start with equally plausible, disconnected roads.
        expect(trace, parallel, 37, 0, 1000, 0); // UI redraw cannot add a fix.
        expect(trace, parallel, 49, 0, 2000, 0);
        expect(trace, parallel, 61, 0, 3000, 0);
        trace.reset();
        expect(trace, parallel, -16, 0, 1000, 60);
        expect(trace, parallel, 0, 0, 2250, 60);
        expect(trace, parallel, 12, 0, 7000, 0); // Gap cannot carry a previous hypothesis.

        List<RoadMatcher.Segment> signedTurn = Arrays.asList(road(0, -30, 0, 60), road(0, 0, 100, 40));
        trace.reset();
        expect(trace, signedTurn, -20, 0, 1000, 60);
        expect(trace, signedTurn, -10, 0, 2000, 60);
        expect(trace, signedTurn, 12, 0, 4000, 40); // Use the current road's limit after a transition.
        System.out.println("GPS trace, junction, parallel road, repeated fix and staleness checks passed");
    }
}
