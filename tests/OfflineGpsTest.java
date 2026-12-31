package io.github.burimbasic.roadsigns;

public final class OfflineGpsTest {
    private static void usable(boolean expected, boolean fix, long age, boolean accuracy, float meters) {
        if ((OfflineGps.waitingReason(fix, age, accuracy, meters) == null) != expected) {
            throw new AssertionError("Unexpected decision for age=" + age + ", accuracy=" + meters);
        }
    }

    public static void main(String[] args) {
        usable(true, true, 1000, true, 45);
        usable(true, true, 15000, true, 100);
        usable(false, true, 20001, true, 15);
        usable(false, true, -1, true, 15);
        usable(false, true, 1000, true, 101);
        usable(false, true, 1000, false, 15);
        usable(false, false, 1000, true, 15);
        usable(false, true, 1000, true, Float.NaN);
        System.out.println("Offline GPS acceptance and status checks passed");
    }
}
