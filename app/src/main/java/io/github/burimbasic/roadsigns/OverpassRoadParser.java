package io.github.burimbasic.roadsigns;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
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
        writer.write("lat_a,lon_a,lat_b,lon_b,forward_kmh,backward_kmh,forward_no_overtaking,backward_no_overtaking,forward_weight_tenths,backward_weight_tenths\n");
        List<double[]> points = new ArrayList<>();
        Map<String, String> tags = new HashMap<>();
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
                } else if ("way".equals(name) && xml.getDepth() == 2) {
                    points.clear();
                    tags.clear();
                } else if (xml.getDepth() == 3 && "nd".equals(name)) {
                    String lat = xml.getAttributeValue(null, "lat");
                    String lon = xml.getAttributeValue(null, "lon");
                    if (points.size() >= 10000) throw new AreaLimitException("road geometry too large");
                    points.add(lat == null || lon == null ? null :
                            new double[]{Double.parseDouble(lat), Double.parseDouble(lon)});
                } else if (xml.getDepth() == 3 && "tag".equals(name)) {
                    tags.put(xml.getAttributeValue(null, "k"), xml.getAttributeValue(null, "v"));
                }
            } else if (type == XmlPullParser.END_TAG && xml.getDepth() == 2 && "way".equals(name)) {
                if ("yes".equals(tags.get("area"))) continue;
                RoadRules[] rules = RoadRules.forWay(tags);
                for (int i = 1; i < points.size(); i++) {
                    double[] a = points.get(i - 1);
                    double[] b = points.get(i);
                    if (a == null || b == null) continue;
                    double dy = b[0] - a[0], dx = b[1] - a[1];
                    if ((dx == 0 && dy == 0) || Math.abs(dx) >= 180) continue;
                    int parts = (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dy)) / 0.008);
                    double y = a[0], x = a[1];
                    for (int j = 1; j <= parts; j++) {
                        if (++count > MAX_ROWS) throw new AreaLimitException("too many road segments");
                        double nextY = j == parts ? b[0] : a[0] + dy * j / parts;
                        double nextX = j == parts ? b[1] : a[1] + dx * j / parts;
                        writer.write(y + "," + x + "," + nextY + "," + nextX + ","
                                + rules[0].speed + "," + rules[1].speed + "," +
                                (rules[0].noOvertaking ? 1 : 0) + "," + (rules[1].noOvertaking ? 1 : 0) + "," +
                                rules[0].weightTenths + "," + rules[1].weightTenths + "\n");
                        y = nextY;
                        x = nextX;
                    }
                }
            }
        }
        if (!root) throw new IOException("Missing map response");
        return count;
    }

}
