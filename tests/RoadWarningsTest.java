package io.github.burimbasic.roadsigns;

import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.kxml2.io.KXmlParser;

public final class RoadWarningsTest {
    private static void expect(boolean good, String reason) {
        if (!good) throw new AssertionError(reason);
    }

    private static String tag(String key, String value) { return "<tag k='" + key + "' v='" + value + "'/>"; }
    private static String node(String id, String tags) { return "<node id='" + id + "'>" + tags + "</node>"; }
    private static String point(String id, String lat, String lon) {
        return "<nd ref='" + id + "' lat='" + lat + "' lon='" + lon + "'/>";
    }

    private static String way(String id, String points, String tags) {
        return "<way id='" + id + "'>" + points + tag("highway", "residential") + tags + "</way>";
    }

    private static String member(String type, String role, String ref) {
        return "<member type='" + type + "' role='" + role + "' ref='" + ref + "'/>";
    }

    private static String turn(String from, String to, String via, String restriction, String extra) {
        return "<relation>" + member("way", "from", from) + via + member("way", "to", to)
                + tag("type", "restriction") + tag("restriction", restriction) + extra + "</relation>";
    }

    private static List<RoadMatcher.Segment> parse(String xml) throws Exception {
        StringWriter result = new StringWriter();
        try (BufferedWriter out = new BufferedWriter(result)) {
            OverpassRoadParser.parse(new KXmlParser(),
                    new ByteArrayInputStream(("<osm>" + xml + "</osm>").getBytes(StandardCharsets.UTF_8)), out, true);
        }
        List<RoadMatcher.Segment> roads = new ArrayList<>();
        String[] csv = result.toString().split("\n");
        for (int i = 1; i < csv.length; i++) {
            String[] x = csv[i].split(",", -1);
            roads.add(new RoadMatcher.Segment(Double.parseDouble(x[0]), Double.parseDouble(x[1]),
                    Double.parseDouble(x[2]), Double.parseDouble(x[3]),
                    new RoadRules(Integer.parseInt(x[4]), false, 0, RoadRules.mappedSigns(x[10])),
                    new RoadRules(Integer.parseInt(x[5]), false, 0, RoadRules.mappedSigns(x[11])),
                    RoadRules.mappedSigns(x[12]), RoadRules.mappedSigns(x[13])));
        }
        return roads;
    }

    private static void routeEvents() throws Exception {
        String n1 = point("1", "55.70000", "37.57"), n2 = point("2", "55.70025", "37.57"),
                n3 = point("3", "55.70045", "37.57"), n4 = point("4", "55.70065", "37.57"),
                n5 = point("5", "55.70065", "37.5695"), n6 = point("6", "55.70088", "37.57"),
                n7 = point("7", "55.70110", "37.57"), n8 = point("8", "55.70065", "37.571");
        List<RoadMatcher.Segment> roads = parse(node("2", tag("traffic_calming", "hump"))
                + node("3", tag("highway", "crossing") + tag("traffic_calming", "table"))
                + node("6", tag("railway", "level_crossing"))
                + turn("10", "20", member("node", "via", "4"), "no_left_turn", "")
                + turn("10", "20", member("node", "via", "4"), "no_right_turn", tag("except", "motorcar"))
                + turn("10", "20", member("node", "via", "4"), "no_u_turn",
                        tag("restriction:conditional", "no_u_turn @ (Mo-Fr)"))
                + way("10", n1 + n2 + n3 + n4, tag("maxspeed", "60") + tag("toll", "yes"))
                + way("20", n4 + n5, "") + way("30", n4 + n6 + n7, "")
                + way("40", n8 + n4, ""));
        SignMatcher.Fix initial = new SignMatcher.Fix(55.70012, 37.57, 0, 10, 2, 0);
        RoadMatcher.Match ahead = RoadMatcher.match(initial, roads);
        expect(ahead.limit == 60 && ahead.baseRules.tollRoad(), "Toll marker was lost on a matched road");
        expect(ahead.rules.mapped.containsAll(Arrays.asList("RU:1.17", "RU:5.19.1", "RU:3.18.2")),
                "Six-second path should include a later crossing and a direction-specific ban");
        expect(!ahead.rules.mapped.contains("RU:3.18.1") && !ahead.rules.mapped.contains("RU:3.19"),
                "Exceptions and conditional restrictions cannot become unconditional signs");

        PointSignDisplay display = new PointSignDisplay();
        display.update(ahead.points, initial, 1_000, 1_000);
        expect(display.visible(1_000).contains("RU:5.19.1") && !display.visible(1_000).contains("RU:1.17"),
                "Crosswalk and speed hump appeared together");

        SignMatcher.Fix reverse = new SignMatcher.Fix(55.70057, 37.57, 180, 8, 2, 0);
        expect(!RoadMatcher.match(reverse, roads).rules.mapped.contains("RU:3.18.2"), "Restriction leaked to reverse traffic");
        SignMatcher.Fix west = new SignMatcher.Fix(55.70065, 37.57035, 270, 10, 2, 0);
        expect(!RoadMatcher.match(west, roads).rules.mapped.contains("RU:3.18.2"), "Restriction leaked to a different approach");
        SignMatcher.Fix rail = new SignMatcher.Fix(55.70077, 37.57, 0, 10, 2, 0);
        expect(RoadMatcher.match(rail, roads).rules.mapped.contains(RoadRules.UNKNOWN_RAILWAY_CROSSING),
                "A crossing with an unknown barrier should still be marked");
        expect(!roads.get(0).forward.ranked().contains("toll_road"), "Toll is not an ordinary road sign");

        SignMatcher.Fix before = new SignMatcher.Fix(55.70081, 37.57, 0, 10, 2, 0);
        SignMatcher.Fix after = new SignMatcher.Fix(55.70095, 37.57, 0, 10, 2, 0);
        display.reset();
        display.update(RoadMatcher.match(before, roads).points, before, 2_000, 2_000);
        display.update(Collections.emptyList(), after, 3_000, 3_000);
        expect(display.visible(3_200).contains(RoadRules.UNKNOWN_RAILWAY_CROSSING)
                && display.visible(3_260).isEmpty(), "Rail crossing animation must end one second after passage");
    }

    private static void viaWayAndRoadTags() throws Exception {
        String a = point("a", "55.70010", "37.57"), b = point("b", "55.70050", "37.57"),
                c = point("c", "55.70050", "37.57023"), d = point("d", "55.70090", "37.57023");
        List<RoadMatcher.Segment> roads = parse(turn("1", "3", member("way", "via", "2"), "no_left_turn", "")
                + way("1", a + b, "") + way("2", b + c, tag("oneway", "yes") + tag("traffic_calming", "table"))
                + way("3", c + d, ""));
        expect(roads.get(0).forwardPoints.contains("RU:3.18.2") && roads.get(0).backwardPoints.isEmpty(),
                "Via-way relation should be visible only on the entry approach");
        expect(roads.size() == 4 && roads.get(1).forwardPoints.contains("RU:1.17"),
                "Short mapped raised table must be a point warning");
        Map<String, String> tags = new HashMap<>();
        tags.put("toll", "yes");
        tags.put("toll:motorcar:backward", "no");
        RoadRules[] toll = RoadRules.forWay(tags);
        expect(toll[0].tollRoad() && !toll[1].tollRoad() && !toll[0].hasSigns(), "Directional car toll and sign count");
        tags.put("toll:motorcar:conditional", "no @ (Su)");
        expect(!RoadRules.forWay(tags)[0].tollRoad(), "Do not assume conditional toll");
        tags.clear();
        tags.put("railway", "level_crossing");
        tags.put("crossing:barrier", "half");
        expect(RoadRules.physicalWarnings(tags, "forward").contains("RU:1.1"), "A mapped gate uses the guarded sign");
        tags.put("crossing:barrier", "no");
        expect(RoadRules.physicalWarnings(tags, "forward").contains("RU:1.2"), "A mapped ungated crossing uses the ungated sign");
    }

    public static void main(String[] args) throws Exception {
        routeEvents();
        viaWayAndRoadTags();
        expect(LiveBadge.limitIcon(true, true, true) == LiveBadge.LimitIcon.CAMERA, "Camera takes precedence");
        expect(LiveBadge.limitIcon(false, true, true) == LiveBadge.LimitIcon.TOLL, "Toll comes back when camera clears");
        expect(LiveBadge.limitIcon(false, true, false) == LiveBadge.LimitIcon.NONE, "Toll needs a speed-limit sign");
        System.out.println("Directional turn, speed hump, crosswalk, railway and toll badge checks passed");
    }
}
