package io.github.burimbasic.roadsigns;

/** Position of the street and house number within a single plaque. */
final class StreetPlaqueLayout {
    final int left, width, streetWidth;

    private StreetPlaqueLayout(int left, int width, int streetWidth) {
        this.left = left;
        this.width = width;
        this.streetWidth = streetWidth;
    }

    static int gap(int signSize) { return Math.max(4, signSize / 12); }
    static int height(int signSize) { return Math.max(16, signSize * 32 / 100); }
    static int padding(int signSize) { return Math.max(4, height(signSize) / 5); }
    private static int houseWidth(int signSize) { return height(signSize) * 17 / 10; }

    static int width(int signSize, float streetTextWidth) {
        int needed = (int) Math.ceil(streetTextWidth) + houseWidth(signSize) + 2 * padding(signSize);
        for (int slots = 2; slots <= 4; slots++) {
            int aligned = slots * signSize + (slots - 1) * gap(signSize);
            if (needed <= aligned) return aligned;
        }
        return needed;
    }

    static StreetPlaqueLayout place(int signSize, int plaqueWidth, int windowWidth, boolean fromLeft) {
        int width = Math.min(windowWidth, plaqueWidth);
        int reserve = Math.min(width / 2, houseWidth(signSize));
        return new StreetPlaqueLayout(fromLeft ? 0 : windowWidth - width, width, width - reserve);
    }

    float streetCenter() { return left + streetWidth / 2f; }
    float houseCenter() { return left + streetWidth + (width - streetWidth) / 2f; }
}
