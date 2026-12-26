package io.github.burimbasic.roadsigns;

import java.util.Map;

final class RoadRules {
    static final RoadRules NONE = new RoadRules(0, false, 0);
    static final RoadRules SAMPLE = new RoadRules(50, true, 100);

    final int speed;
    final boolean noOvertaking;
    final int weightTenths;

    RoadRules(int speed, boolean noOvertaking, int weightTenths) {
        this.speed = speed;
        this.noOvertaking = noOvertaking;
        this.weightTenths = weightTenths;
    }

    boolean hasSigns() {
        return speed > 0 || noOvertaking || weightTenths > 0;
    }

    int signCount() {
        return (speed > 0 ? 1 : 0) + (noOvertaking ? 1 : 0) + (weightTenths > 0 ? 1 : 0);
    }

    static RoadRules[] forWay(Map<String, String> tags) {
        int[] limits = OsmLimits.forWay(tags);
        boolean directionCertain = true;
        boolean overtakingCertain = true;
        boolean weightCertain = true;
        for (String key : tags.keySet()) {
            if (key == null) continue;
            if (key.startsWith("oneway:")) directionCertain = false;
            if (key.startsWith("overtaking:") &&
                    !key.equals("overtaking:forward") && !key.equals("overtaking:backward")) overtakingCertain = false;
            if (key.startsWith("maxweight:") &&
                    !key.equals("maxweight:forward") && !key.equals("maxweight:backward")) weightCertain = false;
        }
        String one = tags.get("oneway");
        directionCertain &= one == null || "yes".equals(one) || "1".equals(one) || "true".equals(one)
                || "no".equals(one) || "0".equals(one) || "false".equals(one) || "-1".equals(one);
        String junction = tags.get("junction");
        boolean forwardOnly = "yes".equals(one) || "1".equals(one) || "true".equals(one)
                || (one == null && ("roundabout".equals(junction) || "circular".equals(junction)
                || "motorway".equals(tags.get("highway"))));
        boolean backwardOnly = "-1".equals(one);
        return new RoadRules[]{
                directionCertain && backwardOnly ? new RoadRules(-1, false, 0)
                        : fromTags(tags, limits[0], "forward", directionCertain, overtakingCertain, weightCertain),
                directionCertain && forwardOnly ? new RoadRules(-1, false, 0)
                        : fromTags(tags, limits[1], "backward", directionCertain, overtakingCertain, weightCertain)
        };
    }

    private static RoadRules fromTags(Map<String, String> tags, int speed, String direction,
                                     boolean directionCertain, boolean overtakingCertain, boolean weightCertain) {
        if (speed < 0 || !directionCertain) return new RoadRules(speed, false, 0);
        String passing = directional(tags, "overtaking", direction);
        int weight = weightCertain ? parseWeight(directional(tags, "maxweight", direction)) : 0;
        return new RoadRules(speed, overtakingCertain && "no".equals(passing), weight);
    }

    private static String directional(Map<String, String> tags, String key, String direction) {
        String specific = key + ":" + direction;
        return tags.containsKey(specific) ? tags.get(specific) : tags.get(key);
    }

    private static int parseWeight(String raw) {
        if (raw == null) return 0;
        String value = raw.trim();
        if (value.endsWith(" t")) value = value.substring(0, value.length() - 2);
        if (!value.matches("[0-9]{1,2}(\\.[0-9])?")) return 0;
        return (int) Math.round(Double.parseDouble(value) * 10);
    }

    static RoadRules common(RoadRules a, RoadRules b) {
        return new RoadRules(a.speed == b.speed ? a.speed : 0,
                a.noOvertaking && b.noOvertaking,
                a.weightTenths == b.weightTenths ? a.weightTenths : 0);
    }
}
