package io.github.burimbasic.roadsigns;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.kxml2.io.KXmlParser;

public final class TrafficCityTest {
    private static void expect(boolean good, String reason) {
        if (!good) throw new AssertionError(reason);
    }

    private static TrafficXml.Report parse(String xml, int city) throws Exception {
        return TrafficXml.read(new KXmlParser(), xml, city);
    }

    public static void main(String[] args) throws Exception {
        TrafficCities cities;
        try (FileInputStream input = new FileInputStream(args[0])) {
            cities = TrafficCities.read(input);
        }
        expect(cities.regionAt(55.7558, 37.6176) == 213, "Central Moscow");
        expect(cities.regionAt(55.7182, 37.4314) == 213, "West Moscow within the city");
        expect(cities.regionAt(59.9343, 30.3351) == 2, "Central Saint Petersburg");
        expect(cities.regionAt(55.7961, 49.1064) == 43, "Central Kazan");
        expect(cities.regionAt(55.6791, 37.2636) == 0, "Odintsovo must not borrow the Moscow score");
        expect(cities.regionAt(55.6690077, 37.3106949) == 0, "The tested Minsk Highway point is outside Moscow");
        expect(cities.regionAt(Double.NaN, 30) == 0, "Unknown position");
        TrafficCities test = TrafficCities.read(new ByteArrayInputStream(
                "8\t0,0 0,4 4,4 4,0\t1,1 1,3 3,3 3,1\n".getBytes(StandardCharsets.UTF_8)));
        expect(test.regionAt(.5, .5) == 8 && test.regionAt(2, 2) == 0, "Exclude polygon holes");

        String moscow = "<info><region id='213'/><traffic region='213'><region id='213'>"
                + "<url>https://yandex.ru/maps/213/moscow/probki</url>"
                + "<level>0</level><timestamp>1798443300</timestamp></region></traffic></info>";
        TrafficXml.Report report = parse(moscow, 213);
        expect(report != null && report.level == 0 && report.observed == 1798443300L, "Fresh zero is a valid score");
        expect(parse(moscow, 10743) == null, "Reject another city's data");
        expect(parse("<info><region id='10743'/><traffic/></info>", 10743) == null, "No score means no indicator");
        expect(parse(moscow.replace("<level>0", "<level>11"), 213) == null, "Reject invalid scale");
        expect(parse(moscow.replace("<timestamp>1798443300</timestamp>", ""), 213) == null, "Time required");
        expect(parse(moscow.replace("<region id='213'><url>", "<region id='2'><url>"), 213) == null,
                "Both response region IDs must agree");
        try {
            parse("<!DOCTYPE info [<!ENTITY x SYSTEM 'file:///untrusted'>]>" + moscow, 213);
            throw new AssertionError("Traffic XML accepted a DTD");
        } catch (IOException expected) {}
        System.out.println("Traffic geography, unavailable regions, freshness fields and XML safety passed");
    }
}
