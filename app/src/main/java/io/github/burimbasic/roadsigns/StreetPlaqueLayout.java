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

    static int windowHeight(int signSize, int badgeHeight) {
        return badgeHeight + signSize + gap(signSize) + height(signSize);
    }

    static final class Window {
        final boolean fromLeft;
        final int left, width, signEdge, signWidth, plaqueLeft, plaqueWidth;

        private Window(boolean fromLeft, int left, int width, int signEdge, int signWidth,
                       int plaqueLeft, int plaqueWidth) {
            this.fromLeft = fromLeft;
            this.left = left;
            this.width = width;
            this.signEdge = signEdge;
            this.signWidth = signWidth;
            this.plaqueLeft = plaqueLeft;
            this.plaqueWidth = plaqueWidth;
        }

        float signX(float fromEdge) { return signEdge + (fromLeft ? fromEdge : -fromEdge); }
    }

    static Window window(int screenWidth, int signWidth, int plaqueWidth, int horizontal) {
        signWidth = Math.min(screenWidth, signWidth);
        plaqueWidth = Math.min(screenWidth, plaqueWidth);
        boolean fromLeft = horizontal < 50;
        int signsLeft = (screenWidth - signWidth) * horizontal / 100;
        int edge = fromLeft ? signsLeft : signsLeft + signWidth;
        // Size the window around both rows while anchoring the signs independently of the plaque.
        int wanted = fromLeft ? edge : edge - plaqueWidth;
        int plaqueLeft = Math.max(0, Math.min(screenWidth - plaqueWidth, wanted));
        int left = Math.min(signsLeft, plaqueLeft);
        int right = Math.max(signsLeft + signWidth, plaqueLeft + plaqueWidth);
        return new Window(fromLeft, left, right - left, edge - left, signWidth,
                plaqueLeft - left, plaqueWidth);
    }

    static StreetPlaqueLayout place(int signSize, Window window) {
        int reserve = Math.min(window.plaqueWidth / 2, houseWidth(signSize));
        return new StreetPlaqueLayout(window.plaqueLeft, window.plaqueWidth, window.plaqueWidth - reserve);
    }

    float streetCenter() { return left + streetWidth / 2f; }
    float houseCenter() { return left + streetWidth + (width - streetWidth) / 2f; }
}
