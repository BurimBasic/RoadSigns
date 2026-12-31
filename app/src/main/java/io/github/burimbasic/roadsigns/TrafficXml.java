package io.github.burimbasic.roadsigns;

import java.io.IOException;
import java.io.StringReader;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

final class TrafficXml {
    static final class Report {
        final int level;
        final long observed;
        Report(int level, long observed) { this.level = level; this.observed = observed; }
    }

    static Report read(XmlPullParser xml, String content, int region) throws IOException, XmlPullParserException {
        if (xml.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
            xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        }
        xml.setInput(new StringReader(content));
        String id = Integer.toString(region);
        boolean root = false, traffic = false, city = false;
        int score = LiveBadge.NO_TRAFFIC;
        long observed = 0;
        for (int event = xml.nextToken(); event != XmlPullParser.END_DOCUMENT; event = xml.nextToken()) {
            if (event == XmlPullParser.DOCDECL) throw new IOException("Unexpected DTD");
            if (event == XmlPullParser.START_TAG) {
                String name = xml.getName();
                if (xml.getDepth() == 1) {
                    root = "info".equals(name);
                    if (!root) throw new IOException("Unexpected traffic response");
                } else if (xml.getDepth() == 2) {
                    traffic = "traffic".equals(name) && id.equals(xml.getAttributeValue(null, "region"));
                } else if (xml.getDepth() == 3 && traffic) {
                    city = "region".equals(name) && id.equals(xml.getAttributeValue(null, "id"));
                } else if (xml.getDepth() == 4 && city) {
                    if ("level".equals(name)) score = Integer.parseInt(xml.nextText().trim());
                    else if ("timestamp".equals(name)) observed = Long.parseLong(xml.nextText().trim());
                }
            } else if (event == XmlPullParser.END_TAG) {
                if (xml.getDepth() == 3) city = false;
                if (xml.getDepth() == 2) traffic = false;
            }
        }
        return root && LiveBadge.validTraffic(score) && observed > 0 ? new Report(score, observed) : null;
    }

    private TrafficXml() {}
}
