package io.github.burimbasic.roadsigns;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public final class RoadDiagnosticTest {
    private static void reason(String expected, RoadMatcher.Match match) {
        if (match.limit != 0 || !expected.equals(match.reason)) throw new AssertionError(match.reason);
    }

    public static void main(String[] args) {
        SignMatcher.Fix good = new SignMatcher.Fix(0, 0, 0, 12, 5, 1000);
        RoadMatcher.Segment known = new RoadMatcher.Segment(-.001, 0, .001, 0, 50, 50);
        RoadMatcher.Segment unknown = new RoadMatcher.Segment(-.001, .0001, .001, .0001, 0, 0);
        reason("GPS accuracy ±20 m; limit 10 m", RoadMatcher.match(
                new SignMatcher.Fix(0, 0, 0, 12, 20, 1000), Collections.singletonList(known)));
        reason("No road segments nearby in the downloaded map", RoadMatcher.match(good, Collections.emptyList()));
        reason("Nearby roads have different or unknown limits", RoadMatcher.match(good, Arrays.asList(known, unknown)));
        reason("Matched road has no supported signs in the map", RoadMatcher.match(good, Collections.singletonList(unknown)));
        if (RoadMatcher.match(good, Collections.singletonList(known)).limit != 50) throw new AssertionError();
        SignMatcher.Fix weak = new SignMatcher.Fix(0, 0, 0, 12, 20, 1000);
        Map<String, String> tags = new HashMap<>();
        tags.put("maxspeed", "50");
        tags.put("overtaking:forward", "no");
        tags.put("maxweight", "7.5 t");
        RoadRules[] rules = RoadRules.forWay(tags);
        RoadMatcher.Segment signed = new RoadMatcher.Segment(-.001, 0, .001, 0, rules[0], rules[1]);
        RoadMatcher.Match all = RoadMatcher.match(weak, Collections.singletonList(signed), 25);
        if (all.rules.signCount() != 3 || all.rules.weightTenths != 75) throw new AssertionError("Expected three signs");
        SignMatcher.Fix reverse = new SignMatcher.Fix(0, 0, 180, 12, 5, 1000);
        if (RoadMatcher.match(reverse, Collections.singletonList(signed)).rules.signCount() != 2)
            throw new AssertionError("Directional overtaking leaked");
        if (RoadMatcher.match(good, Arrays.asList(signed, unknown)).rules.hasSigns())
            throw new AssertionError("Uncertain road association");
        tags.put("oneway", "yes");
        tags.put("maxspeed:conditional", "30 @ wet");
        if (RoadRules.forWay(tags)[1].speed != -1) throw new AssertionError("One-way direction lost");
        tags.put("maxweight:conditional", "5 @ wet");
        if (RoadRules.forWay(tags)[0].weightTenths != 0) throw new AssertionError("Conditional limit leaked");
        tags.clear();
        tags.put("traffic_sign:forward", "RU:2.4;3.16,1.1;city_limit");
        RoadRules[] generic = RoadRules.forWay(tags);
        if (!generic[0].mapped.equals(Arrays.asList("RU:2.4", "RU:3.16", "RU:1.1"))
                || generic[1].hasSigns()) throw new AssertionError("Directional map signs lost");
        RoadRules selected = new RoadRules(40, false, 0, generic[0].mapped);
        if (!selected.displayed(2).equals(Arrays.asList("RU:2.4", "speed=40"))
                || selected.displayed(8).size() != 4) throw new AssertionError("Display priority or limit");
        RoadMatcher.Segment approach = new RoadMatcher.Segment(-.001, 0, .00015, 0,
                RoadRules.NONE, RoadRules.NONE, Collections.singletonList("stop"), Collections.emptyList());
        if (!RoadMatcher.match(good, Collections.singletonList(approach)).rules.mapped.contains("stop")
                || RoadMatcher.match(reverse, Collections.singletonList(approach)).rules.hasSigns())
            throw new AssertionError("Point sign shown outside its approach");
        SignMatcher.Fix early = new SignMatcher.Fix(-.00065, 0, 0, 12, 5, 1000);
        if (RoadMatcher.match(early, Collections.singletonList(approach)).rules.hasSigns())
            throw new AssertionError("Point sign was displayed before the warning distance");
        tags.clear();
        tags.put("parking:right:restriction", "no_stopping");
        tags.put("parking:left:restriction", "no_parking");
        RoadRules[] parked = RoadRules.forWay(tags);
        if (!parked[0].mapped.equals(Collections.singletonList("RU:3.27"))
                || !parked[1].mapped.equals(Collections.singletonList("RU:3.28")))
            throw new AssertionError("Wrong parking side");
        tags.put("parking:right:restriction:conditional", "none @ (Su)");
        if (RoadRules.forWay(tags)[0].hasSigns()) throw new AssertionError("Conditional parking treated as unconditional");
        System.out.println("Road display reasoning checks passed");
    }
}
