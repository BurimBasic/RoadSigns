package io.github.burimbasic.roadsigns;

import org.kxml2.io.KXmlParser;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.Writer;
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

    private static String roads(int count) {
        StringBuilder xml = new StringBuilder("<osm>");
        for (int i = 0; i < count; i++) {
            xml.append("<way><nd lat='55.73' lon='37.57'/><nd lat='55.731' lon='37.57'/>")
                    .append("<tag k='highway' v='primary'/><tag k='maxspeed' v='50'/></way>");
        }
        return xml.append("</osm>").toString();
    }

    public static void main(String[] args) throws Exception {
        if (parse(roads(68835)) != 68835) throw new AssertionError("Dense cell lost segments");
        try {
            parse(roads(OverpassRoadParser.MAX_ROWS + 1));
            throw new AssertionError("Oversized area accepted");
        } catch (OverpassRoadParser.AreaLimitException expected) {}
        try {
            parse("<!DOCTYPE osm [<!ENTITY abnormal SYSTEM 'file:///untrusted'>]><osm/>");
            throw new AssertionError("Document type accepted");
        } catch (IOException expected) {}
        System.out.println("Dense cell, output cap and XML DOCTYPE checks passed");
    }
}
