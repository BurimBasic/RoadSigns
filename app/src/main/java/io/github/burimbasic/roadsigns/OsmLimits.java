package io.github.burimbasic.roadsigns;

import java.util.Map;

final class OsmLimits {
    static int[] forWay(Map<String, String> tags) {
        String base = tags.get("maxspeed");
        int forward = speed(tags.containsKey("maxspeed:forward") ? tags.get("maxspeed:forward") : base, tags);
        int backward = speed(tags.containsKey("maxspeed:backward") ? tags.get("maxspeed:backward") : base, tags);
        for (String key : tags.keySet()) {
            if (key == null) continue;
            if (key.startsWith("oneway:") || (key.startsWith("maxspeed:") &&
                    !key.equals("maxspeed:forward") && !key.equals("maxspeed:backward") &&
                    !key.equals("maxspeed:type") && !key.equals("maxspeed:advisory"))) return new int[]{0, 0};
        }
        String one = tags.get("oneway");
        if (one == null && ("motorway".equals(tags.get("highway")) ||
                "roundabout".equals(tags.get("junction")))) one = "yes";
        if (one == null || "no".equals(one) || "0".equals(one) || "false".equals(one)) {
            return new int[]{forward, backward};
        }
        if ("yes".equals(one) || "1".equals(one) || "true".equals(one)) return new int[]{forward, -1};
        if ("-1".equals(one)) return new int[]{-1, backward};
        return new int[]{0, 0};
    }

    private static int speed(String raw, Map<String, String> tags) {
        if (raw == null) return 0;
        String value = raw.trim();
        // These explicit OSM zone tags apply to the passenger-car profile.
        if ("RU:urban".equals(value)) {
            return "living_street".equals(tags.get("highway")) || "yes".equals(tags.get("living_street")) ? 20 : 60;
        }
        if ("RU:rural".equals(value)) return "motorway".equals(tags.get("highway")) ? 110 : 90;
        if ("RU:living_street".equals(value)) return 20;
        return numericSpeed(raw);
    }

    static int numericSpeed(String raw) {
        if (raw == null) return 0;
        String value = raw.trim();
        if (value.endsWith(" km/h")) value = value.substring(0, value.length() - 5);
        if (!value.matches("[0-9]{1,3}")) return 0;
        int limit = Integer.parseInt(value);
        return limit >= 5 && limit <= 130 && limit % 5 == 0 ? limit : 0;
    }
}
