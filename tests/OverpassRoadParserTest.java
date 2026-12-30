package io.github.burimbasic.roadsigns;

import org.kxml2.io.KXmlParser;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.Writer;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

public final class OverpassRoadParserTest {
    private static int parse(String xml) throws Exception {
        Writer discard = new Writer() {
            @Override public void write(char[] chars, int offset, int count) {}
            @Override public void flush() {}
            @Override public void close() {}
        };
        try (BufferedWriter out = new BufferedWriter(discard)) {
            return OverpassRoadParser.parse(new KXmlParser(),
                    new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), out);
        }
    }

    private static String[] csv(String xml) throws Exception {
        StringWriter result = new StringWriter();
        try (BufferedWriter out = new BufferedWriter(result)) {
            OverpassRoadParser.parse(new KXmlParser(),
                    new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), out);
        }
        return result.toString().split("\n");
    }

    private static String street(int id, int from, int to, String name, String tags) {
        return "<way id='" + id + "'><nd ref='" + from + "' lat='" + (55.7 + from / 1000.0) + "' lon='37.57'/>"
                + "<nd ref='" + to + "' lat='" + (55.7 + to / 1000.0) + "' lon='37.57'/>"
                + "<tag k='highway' v='tertiary'/><tag k='name' v='" + name + "'/>" + tags + "</way>";
    }

    private static void zoneAndCrossing() throws Exception {
        String city = "<tag k='maxspeed' v='RU:urban'/>";
        String country = "<tag k='source:maxspeed' v='RU:rural'/>";
        String crossing = "<node id='2'><tag k='highway' v='crossing'/></node>";
        String boundary = "<node id='3'><tag k='traffic_sign' v='city_limit'/><tag k='colour:back' v='white'/>"
                + "<tag k='direction' v='backward'/></node>";
        String[] result = csv("<osm>" + crossing + boundary + street(101, 1, 2, "Sosnovaya", city)
                + street(102, 2, 3, "Sosnovaya", "") + street(103, 3, 4, "Sosnovaya", "")
                + street(104, 2, 5, "Side street", "")
                + street(105, 4, 6, "Sosnovaya", "<tag k='maxspeed:conditional' v='30 @ (wet)'/>")
                + street(106, 6, 7, "Sosnovaya", "<tag k='maxspeed' v='40'/>") + "</osm>");
        if (!result[1].split(",", -1)[12].equals("RU:5.19.1")
                || !result[2].split(",", -1)[13].equals("RU:5.19.1"))
            throw new AssertionError("Crosswalk missing at an OSM way split");
        if (!result[2].contains(",60,60,") || !result[3].contains(",90,90,")
                || !result[4].contains(",0,0,") || !result[5].contains(",0,0,") || !result[6].contains(",40,40,"))
            throw new AssertionError("City regime crossed a boundary or overrode another limit");
        result = csv("<osm>" + street(101, 1, 2, "Road", city) + street(102, 2, 3, "Road", "")
                + street(103, 3, 4, "Road", country) + "</osm>");
        if (!result[2].contains(",0,0,")) throw new AssertionError("Conflicting zones guessed");
    }

    private static String roads(int count) {
        StringBuilder xml = new StringBuilder("<osm>");
        for (int i = 0; i < count; i++) {
            xml.append("<way><nd lat='55.73' lon='37.57'/><nd lat='55.731' lon='37.57'/>")
                    .append("<tag k='highway' v='primary'/><tag k='maxspeed' v='50'/></way>");
        }
        return xml.append("</osm>").toString();
    }

    private static void labelsAndLocality() throws Exception {
        String polygon = "<relation id='1'><member type='way' role='outer'>"
                + "<nd lat='55.700' lon='37.56'/><nd lat='55.710' lon='37.56'/><nd lat='55.710' lon='37.58'/></member>"
                + "<member type='way' role='outer'>"
                + "<nd lat='55.700' lon='37.56'/><nd lat='55.700' lon='37.58'/><nd lat='55.710' lon='37.58'/></member>"
                + "<tag k='place' v='city'/><tag k='addr:country' v='RU'/></relation>";
        String house = "<way id='90'><center lat='55.7015' lon='37.5702'/>"
                + "<tag k='addr:street' v='ул. Сосновая'/><tag k='addr:housenumber' v='12А'/></way>";
        String input = "<osm>" + polygon + house + street(101, 1, 2, "Сосновая улица", "")
                + street(102, 3, 4, "Сосновая улица", "<tag k='maxspeed:forward' v='40'/>")
                + street(103, 11, 12, "Outside", "") + "</osm>";
        StringWriter result = new StringWriter();
        try (BufferedWriter out = new BufferedWriter(result)) {
            int count = OverpassRoadParser.parse(new KXmlParser(),
                    new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), out, true);
            if (count != 3) throw new AssertionError("An address was treated as a road");
        }
        String[] rows = result.toString().split("\n");
        if (!rows[1].contains(",60,60,") || !rows[2].contains(",40,60,") || !rows[3].contains(",0,0,"))
            throw new AssertionError("Locality zone escaped its boundary or overwrote a directional limit");
        if (!"Сосновая улица".equals(RoadLabels.decode(rows[1].split(",", -1)[18]))
                || !rows[4].equals("address,55.7015,37.5702," + RoadLabels.encode("улица:сосновая")
                    + "," + RoadLabels.encode("12А"))) throw new AssertionError("Road name or address lost");

        RoadLabels.Road road = new RoadLabels.Road("Сосновая улица", "", "residential");
        RoadMatcher.Segment segment = new RoadMatcher.Segment(55.701, 37.57, 55.702, 37.57,
                RoadRules.NONE, RoadRules.NONE, java.util.Collections.emptyList(), java.util.Collections.emptyList(),
                null, null, road);
        java.util.List<RoadMatcher.Segment> segments = java.util.Collections.singletonList(segment);
        java.util.List<RoadLabels.Address> addresses = java.util.Arrays.asList(
                new RoadLabels.Address(55.7015, 37.5702, "ул. Сосновая", "12А"),
                new RoadLabels.Address(55.7015, 37.5698, "ул. Сосновая", "13"),
                new RoadLabels.Address(55.7015, 37.5701, "Другая улица", "2"));
        SignMatcher.Fix north = new SignMatcher.Fix(55.7015, 37.57, 0, 10, 2, 0);
        SignMatcher.Fix south = new SignMatcher.Fix(55.7015, 37.57, 180, 10, 2, 0);
        if (!"12А".equals(RoadLabels.houseOnRight(RoadMatcher.match(north, segments).carriageway, north, addresses))
                || !"13".equals(RoadLabels.houseOnRight(RoadMatcher.match(south, segments).carriageway, south, addresses)))
            throw new AssertionError("A house was chosen from the wrong side of travel");
    }

    public static void main(String[] args) throws Exception {
        zoneAndCrossing();
        labelsAndLocality();
        if (parse(roads(68835)) != 68835) throw new AssertionError("Dense cell lost segments");
        try {
            parse(roads(OverpassRoadParser.MAX_ROWS + 1));
            throw new AssertionError("Oversized area accepted");
        } catch (OverpassRoadParser.AreaLimitException expected) {}
        try {
            parse("<!DOCTYPE osm [<!ENTITY abnormal SYSTEM 'file:///untrusted'>]><osm/>");
            throw new AssertionError("Document type accepted");
        } catch (IOException expected) {}
        String map = "<osm><node id='2'><tag k='traffic_sign' v='RU:2.5'/><tag k='direction' v='forward'/></node>"
                + "<way><nd ref='1' lat='55.73' lon='37.57'/><nd ref='2' lat='55.731' lon='37.57'/>"
                + "<nd ref='3' lat='55.732' lon='37.57'/><tag k='traffic_sign' v='RU:3.16;1.1'/></way></osm>";
        StringWriter csv = new StringWriter();
        try (BufferedWriter out = new BufferedWriter(csv)) {
            if (OverpassRoadParser.parse(new KXmlParser(),
                    new ByteArrayInputStream(map.getBytes(StandardCharsets.UTF_8)), out) != 2) throw new AssertionError();
        }
        String[] rows = csv.toString().split("\n");
        if (!rows[1].endsWith(",RU:3.16|RU:1.1,RU:3.16|RU:1.1,RU:2.5,,0,0,0,0")
                || !rows[2].endsWith(",RU:3.16|RU:1.1,RU:3.16|RU:1.1,,,0,0,0,0"))
            throw new AssertionError("Way codes or directional point signs missing");
        String signs = "<osm>"
                + "<node id='12' lat='55.7305' lon='37.57010'><tag k='traffic_sign' v='RU:3.27'/><tag k='direction' v='S'/></node>"
                + "<node id='13' lat='55.7307' lon='37.56990'><tag k='traffic_sign' v='RU:3.1'/><tag k='direction' v='S'/></node>"
                + "<node id='14'><tag k='traffic_sign' v='city_limit'/><tag k='city_limit' v='begin'/>"
                + "<tag k='colour:back' v='white'/><tag k='name' v='Баковка'/></node>"
                + "<way id='20'><nd ref='11' lat='55.73' lon='37.57'/><nd ref='14' lat='55.731' lon='37.57'/>"
                + "<tag k='oneway' v='yes'/><tag k='highway' v='tertiary'/><tag k='maxspeed' v='RU:urban'/></way>"
                + "</osm>";
        StringWriter detailed = new StringWriter();
        try (BufferedWriter out = new BufferedWriter(detailed)) {
            if (OverpassRoadParser.parse(new KXmlParser(),
                    new ByteArrayInputStream(signs.getBytes(StandardCharsets.UTF_8)), out) != 2) throw new AssertionError();
        }
        String[] parts = detailed.toString().split("\n");
        if (!parts[1].contains(",60,-1,") || !parts[1].endsWith(",RU:3.27,,0,0,0,0")
                || !parts[2].endsWith(",city_begin:Баковка,,0,0,0,0") || detailed.toString().contains("RU:3.1"))
            throw new AssertionError("Roadside, facing, lane side or city boundary");
        RoadsideSigns parallel = new RoadsideSigns();
        java.util.Map<String, String> facing = new java.util.HashMap<>();
        facing.put("traffic_sign", "RU:3.24_40");
        facing.put("direction", "180");
        parallel.add("1", 55.7305, 37.57015, facing);
        RoadRules[] direction = {RoadRules.NONE, RoadRules.NONE};
        parallel.offer("a", 0, 55.73, 37.57, 55.731, 37.57, direction);
        parallel.offer("b", 1, 55.73, 37.57003, 55.731, 37.57003, direction);
        if (!parallel.finish().isEmpty()) throw new AssertionError("Ambiguous parallel lanes accepted");
        java.util.List<String> values = RoadRules.pointCodes(facing);
        if (!values.contains("RU:3.24[40]")) throw new AssertionError("Encoded speed dropped");
        System.out.println("Dense cell, output cap, XML safety and roadside checks passed");
    }
}
