import io.github.burimbasic.roadsigns.RoadMatcher;
import io.github.burimbasic.roadsigns.SignMatcher;
import java.util.Arrays;

public final class RoadMatcherTest {
    private static double deg(double meters) {
        return meters / 111195.0;
    }

    private static RoadMatcher.Segment road(double east, double start, double end, int forward, int backward) {
        return new RoadMatcher.Segment(deg(start), deg(east), deg(end), deg(east), forward, backward);
    }

    private static void expect(String name, int expected, double heading, long age,
                               RoadMatcher.Segment... roads) {
        SignMatcher.Fix fix = new SignMatcher.Fix(0, 0, heading, 12, 5, age);
        int actual = RoadMatcher.limitAt(fix, Arrays.asList(roads));
        if (actual != expected) throw new AssertionError(name + ": " + actual + " != " + expected);
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        RoadMatcher.Segment main = road(0, -70, 60, 50, 70);
        expect("road forward", 50, 0, 1000, main);
        expect("road backward", 70, 180, 1000, main);
        expect("one-way rejected", 0, 180, 1000, road(0, -70, 60, 50, -1));
        expect("reverse one-way accepted", 70, 180, 1000, road(0, -70, 60, -1, 70));
        expect("crossing road direction", 0, 90, 1000, main);
        expect("before segment start", 0, 0, 1000, road(0, 5, 65, 50, 50));
        expect("after segment end", 0, 0, 1000, road(0, -60, -5, 50, 50));
        expect("parallel road conflict", 0, 0, 1000, main, road(13, -60, 60, 80, 80));
        expect("parallel untagged road", 0, 0, 1000, main, road(13, -60, 60, 0, 0));
        expect("same-speed parallel road", 50, 0, 1000, main, road(13, -60, 60, 50, 50));
        expect("outside corridor", 0, 0, 1000, road(13, -60, 60, 50, 50));
        expect("untagged continuation still ahead", 50, 0, 1000, main, road(0, 12, 72, 0, 0));
        expect("limit transition within GPS uncertainty", 0, 0, 1000, main, road(0, 3, 72, 40, 40));
        expect("stale fix", 0, 0, 4000, main);
    }
}
