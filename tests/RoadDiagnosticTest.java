package io.github.burimbasic.roadsigns;

import java.util.Arrays;
import java.util.Collections;

public final class RoadDiagnosticTest {
    private static void reason(String expected, RoadMatcher.Match match) {
        if (match.limit != 0 || !expected.equals(match.reason)) throw new AssertionError(match.reason);
    }

    public static void main(String[] args) {
        SignMatcher.Fix good = new SignMatcher.Fix(0, 0, 0, 12, 5, 1000);
        RoadMatcher.Segment known = new RoadMatcher.Segment(-.001, 0, .001, 0, 50, 50);
        RoadMatcher.Segment unknown = new RoadMatcher.Segment(-.001, .0001, .001, .0001, 0, 0);
        reason("GPS accuracy over 10 m", RoadMatcher.match(
                new SignMatcher.Fix(0, 0, 0, 12, 20, 1000), Collections.singletonList(known)));
        reason("No road segments nearby in the downloaded map", RoadMatcher.match(good, Collections.emptyList()));
        reason("Nearby roads have different or unknown limits", RoadMatcher.match(good, Arrays.asList(known, unknown)));
        reason("Matched road has no mapped speed limit", RoadMatcher.match(good, Collections.singletonList(unknown)));
        if (RoadMatcher.match(good, Collections.singletonList(known)).limit != 50) throw new AssertionError();
        System.out.println("Road display reasoning checks passed");
    }
}
