package io.github.burimbasic.roadsigns;

public final class StreetPlaqueLayoutTest {
    private static void expect(boolean good, String reason) {
        if (!good) throw new AssertionError(reason);
    }

    private static StreetPlaqueLayout place(RoadLabels.Plaque plaque, int horizontal, int screen) {
        int width = StreetPlaqueLayout.width(80, 110);
        expect("Сосновая улица".equals(plaque.road.label()), "Street identity follows the road");
        return StreetPlaqueLayout.place(80, StreetPlaqueLayout.window(screen, 140, width, horizontal));
    }

    private static void fixedSignPositions() {
        int size = 80, signWidth = 3 * size + 2 * StreetPlaqueLayout.gap(size);
        for (int screen : new int[]{350, 1024}) {
            for (int horizontal : new int[]{0, 10, 25, 50, 75, 90, 100}) {
                StreetPlaqueLayout.Window empty = StreetPlaqueLayout.window(screen, signWidth, 0, horizontal);
                for (int wanted : new int[]{166, 335, 590, screen * 2}) {
                    StreetPlaqueLayout.Window named = StreetPlaqueLayout.window(screen, signWidth, wanted, horizontal);
                    for (int sign = 0; sign < 3; sign++) {
                        float center = size / 2f + sign * (size + StreetPlaqueLayout.gap(size));
                        expect(named.left + named.signX(center) == empty.left + empty.signX(center),
                                "Street disappearance moved a sign at screen position " + horizontal);
                    }
                    expect(named.left >= 0 && named.left + named.width <= screen
                            && named.plaqueLeft >= 0 && named.plaqueLeft + named.plaqueWidth <= named.width,
                            "Signs and plaque must both fit the screen");
                }
            }
        }
        expect(StreetPlaqueLayout.windowHeight(size, 34) == 34 + size + 6 + 25,
                "Keep a dedicated street row below the signs");
    }

    private static void streetGracePeriod(RoadLabels.Road road) {
        RoadLabels.Tracker tracker = new RoadLabels.Tracker();
        tracker.accept(road, "12", 1_000);
        tracker.accept(road, "12", 2_000);
        tracker.accept(null, "", 3_000);
        tracker.accept(null, "", 6_999);
        expect(road.same(tracker.current(6_999).road) && tracker.current(6_999).number.isEmpty(),
                "The old street remains visible during the gap without a house number");
        expect(tracker.nextChange(6_999) == 7_000 && tracker.current(7_000) == null,
                "The street expires at exactly five seconds from its last confirmation");

        RoadLabels.Road next = new RoadLabels.Road("Центральная улица", "", "residential");
        tracker.accept(road, "14", 8_000);
        tracker.accept(road, "14", 9_000);
        tracker.accept(next, "3", 10_000);
        expect(road.same(tracker.current(10_000).road) && tracker.current(10_000).number.isEmpty(),
                "Until confirmation, hold the old street without carrying over the new house number");
        tracker.accept(next, "3", 11_000);
        expect(next.same(tracker.current(11_000).road) && "3".equals(tracker.current(11_000).number),
                "A confirmed new street immediately replaces the old label");
        expect(tracker.nextChange(11_000) == 13_200, "The house number has its own shorter deadline");
    }

    public static void main(String[] args) {
        int size = 80;
        int gap = StreetPlaqueLayout.gap(size);
        expect(StreetPlaqueLayout.width(size, 110) == 2 * size + gap, "Two sign widths");
        expect(StreetPlaqueLayout.width(size, 150) == 3 * size + 2 * gap, "Three sign widths");
        expect(StreetPlaqueLayout.width(size, 240) == 4 * size + 3 * gap, "Four sign widths");
        expect(StreetPlaqueLayout.width(size, 410) > 4 * size + 3 * gap, "Long names get additional width");

        fixedSignPositions();
        RoadLabels.Road road = new RoadLabels.Road("Сосновая улица", "", "residential");
        streetGracePeriod(road);
        RoadLabels.Tracker tracker = new RoadLabels.Tracker();
        tracker.accept(road, "", 1_000);
        tracker.accept(road, "", 2_000);
        RoadLabels.Plaque noHouse = tracker.current(2_000);
        tracker.accept(road, "12", 3_000);
        RoadLabels.Plaque house12 = tracker.current(3_000);
        tracker.accept(road, "104А/2", 4_000);
        RoadLabels.Plaque house104 = tracker.current(4_000);
        tracker.accept(road, "", 5_000);
        RoadLabels.Plaque gone = tracker.current(5_000);
        expect(noHouse.number.isEmpty() && "12".equals(house12.number) && "104А/2".equals(house104.number)
                && gone.number.isEmpty(), "Exercise appearance, change and disappearance of the house number");
        for (int horizontal : new int[]{0, 25, 75, 100}) {
            for (int screen : new int[]{140, 166, 300}) {
                StreetPlaqueLayout expected = place(noHouse, horizontal, screen);
                expect(expected.width <= screen && expected.houseCenter() > expected.streetCenter(),
                        "Plaque within the sign window");
                for (RoadLabels.Plaque plaque : new RoadLabels.Plaque[]{house12, house104, gone}) {
                    StreetPlaqueLayout actual = place(plaque, horizontal, screen);
                    expect(actual.width == expected.width && actual.streetCenter() == expected.streetCenter()
                            && actual.houseCenter() == expected.houseCenter(), "Address update moved the label");
                }
            }
        }
        System.out.println("Street grace period, fixed sign positions and stable street label across house numbers passed");
    }
}
