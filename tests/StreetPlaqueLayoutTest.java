package io.github.burimbasic.roadsigns;

public final class StreetPlaqueLayoutTest {
    private static void expect(boolean good, String reason) {
        if (!good) throw new AssertionError(reason);
    }

    private static StreetPlaqueLayout place(RoadLabels.Plaque plaque, boolean fromLeft, int window) {
        // Use the same measured street width for each address on this street.
        int width = StreetPlaqueLayout.width(80, 110);
        expect("Сосновая улица".equals(plaque.road.label()), "Street identity follows the road");
        return StreetPlaqueLayout.place(80, width, window, fromLeft);
    }

    public static void main(String[] args) {
        int size = 80;
        int gap = StreetPlaqueLayout.gap(size);
        expect(StreetPlaqueLayout.width(size, 110) == 2 * size + gap, "Two sign widths");
        expect(StreetPlaqueLayout.width(size, 150) == 3 * size + 2 * gap, "Three sign widths");
        expect(StreetPlaqueLayout.width(size, 240) == 4 * size + 3 * gap, "Four sign widths");
        expect(StreetPlaqueLayout.width(size, 410) > 4 * size + 3 * gap, "Long names get additional width");

        RoadLabels.Road road = new RoadLabels.Road("Сосновая улица", "", "residential");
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
        for (boolean fromLeft : new boolean[]{true, false}) {
            for (int window : new int[]{140, 166, 300}) {
                StreetPlaqueLayout expected = place(noHouse, fromLeft, window);
                expect(expected.width <= window && expected.houseCenter() > expected.streetCenter()
                        && expected.left == (fromLeft ? 0 : window - expected.width), "Plaque within the sign window");
                for (RoadLabels.Plaque plaque : new RoadLabels.Plaque[]{house12, house104, gone}) {
                    StreetPlaqueLayout actual = place(plaque, fromLeft, window);
                    expect(actual.width == expected.width && actual.streetCenter() == expected.streetCenter()
                            && actual.houseCenter() == expected.houseCenter(), "Address update moved the label");
                }
            }
        }
        System.out.println("Street plaque alignment and stable title across house number changes passed");
    }
}
