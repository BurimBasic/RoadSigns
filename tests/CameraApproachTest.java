package io.github.burimbasic.roadsigns;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public final class CameraApproachTest {
    private static double degrees(double n) { return n / RoadMatcher.METERS_PER_DEGREE; }

    private static void expect(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static RoadCameras.Leg leg(String way, String road, String a, String b,
            double start, double end, double east, boolean forwards, boolean backwards) {
        return new RoadCameras.Leg(way, road, a, b, degrees(start), degrees(east),
                degrees(end), degrees(east), forwards, backwards);
    }

    private static RoadRules[] russianRoad(String key, String value, String roadType) {
        Map<String, String> tags = new HashMap<>();
        tags.put("highway", roadType);
        tags.put(key, value);
        return RoadRules.forWay(tags);
    }

    public static void main(String[] args) {
        expect(CameraApproach.label(499).equals("400 м"), "round to hundreds");
        expect(CameraApproach.label(100).equals("100 м"), "100 boundary");
        expect(CameraApproach.label(99).equals("90 м"), "round to tens");
        expect(CameraApproach.label(9).equals("<10 м"), "last few metres");
        CameraApproach.SoundGate chime = new CameraApproach.SoundGate();
        expect(!chime.shouldPlay(new CameraApproach(40, 201), 200, true, 1_000), "sound threshold ahead");
        expect(!chime.shouldPlay(new CameraApproach(40, 200), 200, false, 1_500), "muted");
        expect(chime.shouldPlay(new CameraApproach(40, 200), 200, true, 2_000), "sound threshold reached");
        expect(!chime.shouldPlay(new CameraApproach(40, 90), 200, true, 3_000), "no repeated chime");
        expect(!chime.shouldPlay(null, 200, true, 4_000), "lost match");
        expect(!chime.shouldPlay(new CameraApproach(40, 75), 200, true, 5_000), "no repeat after GPS flicker");

        RoadCameras graph = new RoadCameras();
        RoadCameras.Leg a = leg("10", "М-1", "1", "2", 0, 300, 0, true, false);
        RoadCameras.Leg b = leg("11", "М-1", "2", "3", 300, 500, 0, true, false);
        RoadCameras.Leg parallel = leg("12", "М-1", "4", "5", 0, 500, 8, false, true);
        graph.add(a); graph.add(b); graph.add(parallel);
        graph.resolve(Collections.singletonList(new RoadCameras.Marker(55, "3", null, null)));
        expect(b.forwardCamera != null && b.forwardCamera.distance == 0, "camera tied to one-way arrival");
        expect(a.forwardCamera != null && Math.abs(a.forwardCamera.distance - 200) < 1, "distance across contiguous ways");
        expect(parallel.backwardCamera == null, "other carriageway stays silent");

        RoadRules forward = new RoadRules(60, false, 0);
        RoadRules reverse = new RoadRules(-1, false, 0);
        RoadMatcher.Segment main = new RoadMatcher.Segment(degrees(-100), 0, degrees(300), 0,
                forward, reverse, Collections.emptyList(), Collections.emptyList(), new CameraApproach(55, 200), null);
        SignMatcher.Fix fix = new SignMatcher.Fix(0, 0, 0, 10, 5, 0);
        RoadMatcher.Match matched = RoadMatcher.match(fix, Collections.singletonList(main));
        expect(matched.camera != null && Math.abs(matched.camera.distance - 500) < 1, "distance from position on segment");
        RoadMatcher.Segment wrong = new RoadMatcher.Segment(degrees(-100), degrees(4),
                degrees(300), degrees(4), 60, 60);
        expect(RoadMatcher.match(fix, Arrays.asList(main, wrong)).camera == null, "ambiguous adjacent segment stays silent");

        java.util.Map<String, String> highway = new java.util.HashMap<>();
        highway.put("oneway", "yes");
        highway.put("lanes", "7");
        RoadRules wide = RoadRules.forWay(highway)[0];
        RoadMatcher.Segment wideRoad = new RoadMatcher.Segment(degrees(-100), 0, degrees(300), 0,
                wide, reverse, Collections.emptyList(), Collections.emptyList(), new CameraApproach(55, 200), null);
        for (int offset : new int[]{-15, 0, 15}) {
            SignMatcher.Fix lane = new SignMatcher.Fix(0, degrees(offset), 0, 10, 4, 0);
            expect(RoadMatcher.match(lane, Collections.singletonList(wideRoad)).camera != null,
                    "same directed camera visible across mapped wide carriageway");
        }
        expect(RoadMatcher.match(new SignMatcher.Fix(0, degrees(-15), 180, 10, 4, 0),
                Collections.singletonList(wideRoad)).camera == null, "opposite direction stays silent");
        expect(!wide.hasSigns(), "lane metadata is not a displayed sign");

        RoadMatcher.Segment shortLeg = new RoadMatcher.Segment(degrees(-20), 0, degrees(-4), 0, forward, reverse);
        RoadMatcher.Segment marked = new RoadMatcher.Segment(degrees(-4), 0, 0, 0, forward, reverse,
                Collections.singletonList("give_way"), Collections.emptyList());
        SignMatcher.Fix before = new SignMatcher.Fix(degrees(-10), 0, 0, 5, 2, 0);
        expect(RoadMatcher.match(before, Arrays.asList(shortLeg, marked)).rules.mapped.contains("give_way"),
                "yield visible ten metres ahead across a short segment boundary");
        RoadMatcher.Segment branch = new RoadMatcher.Segment(degrees(-4), 0, 0, degrees(2), forward, reverse);
        expect(!RoadMatcher.match(before, Arrays.asList(shortLeg, marked, branch)).rules.mapped.contains("give_way"),
                "do not predict yield on one arm of an ambiguous fork");

        java.util.Map<String, String> curb = new java.util.HashMap<>();
        curb.put("parking:right:restriction", "no_stopping");
        RoadRules[] curbRules = RoadRules.forWay(curb);
        RoadMatcher.Segment curbRoad = new RoadMatcher.Segment(degrees(-30), 0, degrees(30), 0,
                curbRules[0], curbRules[1]);
        RoadMatcher.Match parked = RoadMatcher.atCurb(new SignMatcher.Fix(0, degrees(5), 0, 0, 2, 0),
                Collections.singletonList(curbRoad), 10);
        expect(parked.nearRightCurb && parked.rules.mapped.contains("RU:3.27"), "read mapped curb restriction while parked");
        curb.clear();
        curb.put("traffic_sign", "city_limit");
        curb.put("city_limit", "end");
        curb.put("colour:back", "white");
        curb.put("noname", "yes");
        expect(RoadRules.pointCodes(curb).contains("city_end_outline"), "mapped unsigned-name town outline is visible");

        RoadCameras fork = new RoadCameras();
        RoadCameras.Leg approach = leg("20", "Р-1", "10", "11", 0, 300, 0, true, false);
        fork.add(approach);
        fork.add(leg("21", "Р-1", "11", "12", 300, 500, 0, true, false));
        fork.add(leg("22", "Р-1", "11", "13", 300, 500, 0, true, false));
        fork.resolve(Collections.singletonList(new RoadCameras.Marker(55, "12", null, null)));
        expect(approach.forwardCamera == null, "do not predict ambiguous fork");

        RoadCameras relation = new RoadCameras();
        RoadCameras.Leg twoWay = leg("31", "Тест", "20", "21", 0, 300, 0, true, true);
        relation.add(twoWay);
        relation.resolve(Collections.singletonList(new RoadCameras.Marker(-500, "21", "20", null)));
        expect(twoWay.forwardCamera != null && twoWay.backwardCamera == null, "relation approach direction");

        expect(russianRoad("zone:traffic", "RU:urban", "tertiary")[0].speed == 60, "urban zone");
        expect(russianRoad("source:maxspeed", "RU:rural", "motorway")[0].speed == 110, "motorway outside town");
        expect(russianRoad("maxspeed:type", "RU:urban", "living_street")[0].speed == 20, "living street");
        expect(russianRoad("maxspeed", "signals", "motorway")[0].speed == 0, "do not guess variable limit");
        expect(russianRoad("maxspeed", "40", "motorway")[0].speed == 40, "explicit limit wins");
        expect(DriveDisplay.slotCenter(350, 80, 10, 0, false) == 310
                && DriveDisplay.slotCenter(350, 80, 10, 1, false) == 220, "positions counted right to left");
        System.out.println("Camera matching, distance, chime, speed defaults and layout checks passed");
    }
}
