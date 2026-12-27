package io.github.burimbasic.roadsigns;

import java.util.List;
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
        if (raw != null) {
            String value = raw.trim();
            int number = numericSpeed(value);
            return number > 0 ? number : zoneLimit(value, tags);
        }
        int limit = 0;
        for (String key : new String[]{"source:maxspeed", "maxspeed:type", "zone:traffic", "zone:maxspeed"}) {
            String zone = tags.get(key);
            int next = zoneLimit(zone, tags);
            if (next == 0 && "zone:maxspeed".equals(key)) next = numericSpeed(zone);
            if (next <= 0) continue;
            if (limit != 0 && limit != next) return 0;
            limit = next;
        }
        if (limit != 0) return limit;
        if ("RU".equals(tags.get("addr:country")) || "RU".equals(tags.get("is_in:country_code"))) {
            if (residentialZone(tags)) return 20;
        }
        return 0;
    }

    private static int zoneLimit(String value, Map<String, String> tags) {
        if (value == null) return 0;
        // Russian passenger-car profile. Generic road classes alone do not identify a country.
        switch (value) {
            case "RU:urban": return residentialZone(tags) ? 20 : 60;
            case "RU:rural": return "motorway".equals(tags.get("highway")) ? 110 : 90;
            case "RU:living_street": return 20;
            case "RU:motorway": return 110;
            default: return 0;
        }
    }

    private static boolean residentialZone(Map<String, String> tags) {
        return "living_street".equals(tags.get("highway")) || "yes".equals(tags.get("living_street"));
    }

    static RoadRules[][] alongWay(RoadRules[] base, Map<String, String> tags, List<String> nodes,
            Map<String, Map<String, String>> mappedNodes) {
        boolean hasMarker = false;
        for (String id : nodes) {
            Map<String, String> node = mappedNodes.get(id);
            if (node != null && node.containsKey("traffic_sign")) { hasMarker = true; break; }
        }
        if (!hasMarker || nodes.size() < 2) return null;
        RoadRules[][] result = new RoadRules[nodes.size() - 1][2];
        for (int dir = 0; dir < 2; dir++) {
            boolean forward = dir == 0;
            String direction = forward ? "forward" : "backward";
            String specific = "maxspeed:" + direction;
            String declared = tags.containsKey(specific) ? tags.get(specific) : tags.get("maxspeed");
            boolean infer = base[dir].speed >= 0 && (declared == null || zoneLimit(declared, tags) > 0);
            for (String key : tags.keySet()) {
                if (key == null) continue;
                if (key.startsWith("oneway:") || key.startsWith("maxspeed:") && !key.equals("maxspeed:forward")
                        && !key.equals("maxspeed:backward") && !key.equals("maxspeed:type")
                        && !key.equals("maxspeed:advisory")) infer = false;
            }
            int currentZone = 0;
            for (int step = 0; step < result.length; step++) {
                int segment = forward ? step : result.length - step - 1;
                Map<String, String> at = mappedNodes.get(nodes.get(forward ? segment : segment + 1));
                int signLimit = 0;
                if (infer && at != null) {
                    String applies = RoadRules.directionTag(at);
                    boolean matches = direction.equals(applies) || "both".equals(applies)
                            || (applies == null && base[1 - dir].speed < 0);
                    if (matches && "city_limit".equals(at.get("traffic_sign")) && "white".equals(at.get("colour:back"))) {
                        if ("begin".equals(at.get("city_limit"))) currentZone = zoneLimit("RU:urban", tags);
                        if ("end".equals(at.get("city_limit"))) currentZone = zoneLimit("RU:rural", tags);
                    }
                    // A point speed sign is used only after its node, through the next mapped node.
                    for (String code : RoadRules.pointSigns(at, direction, base[1 - dir].speed < 0)) {
                        if (code.startsWith("RU:3.24[") && code.endsWith("]"))
                            signLimit = numericSpeed(code.substring(8, code.length() - 1));
                    }
                }
                int limit = signLimit > 0 ? signLimit : currentZone > 0 ? currentZone : base[dir].speed;
                result[segment][dir] = limit == base[dir].speed ? base[dir] : new RoadRules(
                        limit, base[dir].noOvertaking, base[dir].weightTenths, base[dir].mapped);
            }
        }
        return result;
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
