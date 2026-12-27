package io.github.burimbasic.roadsigns;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class OverpassRoadParser {
    static final int MAX_ROWS = 120000;

    static final class AreaLimitException extends IOException {
        AreaLimitException(String message) { super(message); }
    }

    private OverpassRoadParser() {}

    static int parse(XmlPullParser xml, InputStream input, BufferedWriter writer)
            throws IOException, XmlPullParserException {
        // Older KXml parsers can reject a setFeature call even when disabled.
        if (xml.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
            xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        }
        xml.setInput(input, null);
        writer.write("lat_a,lon_a,lat_b,lon_b,forward_kmh,backward_kmh,forward_no_overtaking,backward_no_overtaking,forward_weight_tenths,backward_weight_tenths,forward_signs,backward_signs,forward_points,backward_points\n");
        List<double[]> points = new ArrayList<>();
        Map<String, String> tags = new HashMap<>();
        Map<String, Map<String, String>> signNodes = new HashMap<>();
        List<String> refs = new ArrayList<>();
        String nodeId = null;
        String wayId = "";
        double nodeLat = Double.NaN, nodeLon = Double.NaN;
        Map<String, Integer> signWayCounts = new HashMap<>();
        List<Piece> pieces = new ArrayList<>();
        RoadsideSigns roadside = new RoadsideSigns();
        boolean root = false;
        int count = 0;
        for (int type = xml.nextToken(); type != XmlPullParser.END_DOCUMENT; type = xml.nextToken()) {
            if (type == XmlPullParser.DOCDECL) throw new IOException("Unexpected XML doctype");
            String name = xml.getName();
            if (type == XmlPullParser.START_TAG) {
                if (xml.getDepth() == 1) {
                    if (!"osm".equals(name)) throw new IOException("Unexpected map response");
                    root = true;
                } else if ("remark".equals(name) && xml.getDepth() == 2) {
                    throw new IOException("Incomplete map response");
                } else if ("node".equals(name) && xml.getDepth() == 2) {
                    nodeId = xml.getAttributeValue(null, "id");
                    nodeLat = coordinate(xml.getAttributeValue(null, "lat"));
                    nodeLon = coordinate(xml.getAttributeValue(null, "lon"));
                    tags.clear();
                } else if ("way".equals(name) && xml.getDepth() == 2) {
                    wayId = xml.getAttributeValue(null, "id");
                    if (wayId == null) wayId = Long.toString(pieces.size());
                    points.clear();
                    refs.clear();
                    tags.clear();
                } else if (xml.getDepth() == 3 && "nd".equals(name)) {
                    String lat = xml.getAttributeValue(null, "lat");
                    String lon = xml.getAttributeValue(null, "lon");
                    if (points.size() >= 10000) throw new AreaLimitException("road geometry too large");
                    refs.add(xml.getAttributeValue(null, "ref"));
                    points.add(lat == null || lon == null ? null :
                            new double[]{Double.parseDouble(lat), Double.parseDouble(lon)});
                } else if (xml.getDepth() == 3 && "tag".equals(name)) {
                    tags.put(xml.getAttributeValue(null, "k"), xml.getAttributeValue(null, "v"));
                }
            } else if (type == XmlPullParser.END_TAG && xml.getDepth() == 2 && "node".equals(name)) {
                if (nodeId != null && !tags.isEmpty()) {
                    if (signNodes.size() >= 20000) throw new AreaLimitException("too many mapped signs");
                    signNodes.put(nodeId, new HashMap<>(tags));
                    roadside.add(nodeId, nodeLat, nodeLon, tags);
                }
            } else if (type == XmlPullParser.END_TAG && xml.getDepth() == 2 && "way".equals(name)) {
                if ("yes".equals(tags.get("area"))) continue;
                RoadRules[] rules = RoadRules.forWay(tags);
                for (String ref : new java.util.HashSet<>(refs)) {
                    if (signNodes.containsKey(ref)) {
                        roadside.markRoadNode(ref);
                        Integer old = signWayCounts.get(ref);
                        signWayCounts.put(ref, old == null ? 1 : old + 1);
                    }
                }
                for (int i = 1; i < points.size(); i++) {
                    double[] a = points.get(i - 1), b = points.get(i);
                    if (a == null || b == null) continue;
                    double dy = b[0] - a[0], dx = b[1] - a[1];
                    if ((dx == 0 && dy == 0) || Math.abs(dx) >= 180) continue;
                    int parts = (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dy)) / 0.008);
                    double y = a[0], x = a[1];
                    for (int j = 1; j <= parts; j++) {
                        if (pieces.size() >= MAX_ROWS) throw new AreaLimitException("too many road segments");
                        double nextY = j == parts ? b[0] : a[0] + dy * j / parts;
                        double nextX = j == parts ? b[1] : a[1] + dx * j / parts;
                        roadside.offer(wayId, pieces.size(), y, x, nextY, nextX, rules);
                        pieces.add(new Piece(y, x, nextY, nextX, rules,
                                j == parts ? refs.get(i) : null, j == 1 ? refs.get(i - 1) : null,
                                i == points.size() - 1, i == 1));
                        y = nextY;
                        x = nextX;
                    }
                }
            }
        }
        if (!root) throw new IOException("Missing map response");
        Map<Integer, List<RoadsideSigns.Approach>> approaches = roadside.finish();
        for (int index = 0; index < pieces.size(); index++) {
            Piece p = pieces.get(index);
            List<String> f = pointSigns(signNodes, signWayCounts, p.end, p.last, "forward", p.rules[0], p.rules[1]);
            List<String> b = pointSigns(signNodes, signWayCounts, p.start, p.first, "backward", p.rules[1], p.rules[0]);
            count += p.write(writer, approaches.get(index), f, b);
            if (count > MAX_ROWS) throw new AreaLimitException("too many road segments");
        }
        return count;
    }

    private static double coordinate(String value) {
        return value == null ? Double.NaN : Double.parseDouble(value);
    }

    private static List<String> pointSigns(Map<String, Map<String, String>> tags,
            Map<String, Integer> counts, String id, boolean endpoint, String direction,
            RoadRules rule, RoadRules other) {
        if (id == null || rule.speed < 0 || !tags.containsKey(id)
                || (endpoint && counts.get(id) != 1)) return Collections.emptyList();
        return RoadRules.pointSigns(tags.get(id), direction, other.speed < 0);
    }

    private static final class Piece {
        final double latA, lonA, latB, lonB;
        final RoadRules[] rules;
        final String end, start;
        final boolean last, first;

        Piece(double latA, double lonA, double latB, double lonB, RoadRules[] rules,
              String end, String start, boolean last, boolean first) {
            this.latA = latA; this.lonA = lonA; this.latB = latB; this.lonB = lonB;
            this.rules = rules; this.end = end; this.start = start; this.last = last; this.first = first;
        }

        int write(BufferedWriter writer, List<RoadsideSigns.Approach> approaches, List<String> f, List<String> b)
                throws IOException {
            if (approaches == null) {
                row(writer, latA, lonA, latB, lonB, f, b);
                return 1;
            }
            // Merge co-located signs and insert the marker into the matching geometry.
            java.util.TreeMap<Double, List<RoadsideSigns.Approach>> cuts = new java.util.TreeMap<>();
            for (RoadsideSigns.Approach approach : approaches) {
                double position = Math.round(approach.fraction * 10000) / 10000.0;
                List<RoadsideSigns.Approach> group = cuts.get(position);
                if (group == null) {
                    group = new ArrayList<>();
                    cuts.put(position, group);
                }
                group.add(approach);
            }
            double a = latA, x = lonA;
            for (Map.Entry<Double, List<RoadsideSigns.Approach>> cut : cuts.entrySet()) {
                double z = latA + (latB - latA) * cut.getKey();
                double y = lonA + (lonB - lonA) * cut.getKey();
                List<String> entering = new ArrayList<>(), returning = new ArrayList<>();
                for (RoadsideSigns.Approach sign : cut.getValue()) {
                    (sign.forward ? entering : returning).addAll(sign.codes);
                }
                row(writer, a, x, z, y, entering, b);
                a = z; x = y; b = returning;
            }
            row(writer, a, x, latB, lonB, f, b);
            return cuts.size() + 1;
        }

        void row(BufferedWriter out, double a, double b, double c, double d, List<String> f, List<String> r)
                throws IOException {
            out.write(a + "," + b + "," + c + "," + d + "," + rules[0].speed + "," + rules[1].speed + ","
                    + (rules[0].noOvertaking ? 1 : 0) + "," + (rules[1].noOvertaking ? 1 : 0) + ","
                    + rules[0].weightTenths + "," + rules[1].weightTenths + ","
                    + RoadRules.encoded(rules[0].mapped) + "," + RoadRules.encoded(rules[1].mapped) + ","
                    + RoadRules.encoded(f) + "," + RoadRules.encoded(r) + "\n");
        }
    }
}
