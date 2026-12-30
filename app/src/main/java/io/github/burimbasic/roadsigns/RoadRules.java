package io.github.burimbasic.roadsigns;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

final class RoadRules {
    static final RoadRules NONE = new RoadRules(0, false, 0);
    static final RoadRules SAMPLE = new RoadRules(50, true, 100, mappedSigns("stop;give_way;RU:1.25;RU:3.1;RU:5.19.1"));

    final int speed;
    final boolean noOvertaking;
    final int weightTenths;
    final List<String> mapped;
    private static final String LANES = "carriageway_lanes_";
    private static final String TOLL = "toll_road";
    static final String UNKNOWN_RAILWAY_CROSSING = "railway_crossing";
    private static final String BUMP = "RU:1.17";

    RoadRules(int speed, boolean noOvertaking, int weightTenths) {
        this(speed, noOvertaking, weightTenths, Collections.emptyList());
    }

    RoadRules(int speed, boolean noOvertaking, int weightTenths, List<String> mapped) {
        this.speed = speed;
        this.noOvertaking = noOvertaking;
        this.weightTenths = weightTenths;
        this.mapped = mapped;
    }

    boolean hasSigns() {
        return signCount() > 0;
    }

    int signCount() {
        int count = (speed > 0 ? 1 : 0) + (noOvertaking ? 1 : 0) + (weightTenths > 0 ? 1 : 0);
        for (String code : mapped) if (!internal(code)) count++;
        return count;
    }

    List<String> displayed(int maximum) {
        List<String> signs = ranked();
        return signs.subList(0, Math.min(maximum, signs.size()));
    }

    List<String> ranked() {
        List<String> signs = new ArrayList<>();
        for (String code : mapped) if (!internal(code)) signs.add(code);
        if (speed > 0) {
            for (int i = signs.size() - 1; i >= 0; i--) {
                if (signs.get(i).startsWith("RU:3.24[")) signs.remove(i);
            }
            signs.add("speed=" + speed);
        }
        if (noOvertaking && !signs.contains("RU:3.20")) signs.add("overtaking=");
        if (weightTenths > 0) signs.add("weight=" + weightTenths);
        signs = preferCrosswalk(signs);
        Collections.sort(signs, (a, b) -> Integer.compare(priority(a), priority(b)));
        return signs;
    }

    static int priority(String code) {
        if (isStop(code)) return 0;
        if (isYield(code)) return 1;
        if (code.startsWith("city_")) return 2;
        if (code.equals("RU:3.1") || code.equals("no_entry")) return 2;
        if (code.startsWith("speed=") || code.startsWith("RU:3.24[")) return 3;
        if (isCrosswalk(code) || UNKNOWN_RAILWAY_CROSSING.equals(code)) return 5;
        if (isParking(code)) return 6;
        if (code.startsWith("RU:3.") || code.startsWith("RU:4.") || code.startsWith("weight=") || code.startsWith("overtaking=")) return 4;
        if (code.startsWith("RU:1.") || code.contains("ahead") || code.equals("hazard")) return 5;
        return 6;
    }

    private static boolean internal(String code) { return TOLL.equals(code) || code.startsWith(LANES); }

    boolean tollRoad() { return mapped.contains(TOLL); }

    static boolean isBump(String code) { return BUMP.equals(code) || "RU:5.20".equals(code); }

    static boolean isCrosswalk(String code) {
        return "RU:5.19.1".equals(code) || "RU:5.19.2".equals(code);
    }

    static List<String> preferCrosswalk(List<String> codes) {
        boolean crosswalk = false, bump = false;
        for (String code : codes) {
            crosswalk |= isCrosswalk(code);
            bump |= isBump(code);
        }
        if (!crosswalk || !bump) return codes;
        List<String> visible = new ArrayList<>();
        for (String code : codes) if (!isBump(code)) visible.add(code);
        return visible;
    }

    static final String PAID_PARKING = "paid_parking";

    static boolean isParking(String code) {
        return "RU:3.27".equals(code) || "RU:3.28".equals(code) || "RU:3.29".equals(code)
                || "RU:3.30".equals(code) || "RU:8.8".equals(code)
                || PAID_PARKING.equals(code);
    }

    static boolean isStop(String code) {
        return "stop".equals(code) || "RU:2.5".equals(code) || "FI:B6".equals(code) || "DE:206".equals(code);
    }

    static boolean isYield(String code) {
        return "give_way".equals(code) || "yield".equals(code) || "RU:2.4".equals(code)
                || "FI:B5".equals(code) || "DE:205".equals(code);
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
        List<String> signs = waySigns(tags, direction);
        String one = tags.get("oneway");
        String lanes = tags.get("lanes:" + direction);
        if (lanes == null && ("yes".equals(one) || "1".equals(one) || "true".equals(one)
                || "-1".equals(one) || (one == null && "motorway".equals(tags.get("highway"))))) {
            lanes = tags.get("lanes");
        }
        // Persist this geometry hint alongside rules so existing SQLite cells stay readable.
        if (lanes != null && lanes.matches("[4-9]")) signs.add(0, LANES + lanes);
        if (tollForCar(tags, direction)) signs.add(0, TOLL);
        return new RoadRules(speed, overtakingCertain && "no".equals(passing), weight, signs);
    }

    private static boolean tollForCar(Map<String, String> tags, String direction) {
        for (String mode : new String[]{"motorcar", "motor_vehicle", "vehicle", ""}) {
            String key = mode.isEmpty() ? "toll" : "toll:" + mode;
            if (tags.containsKey(key + ":conditional")
                    || tags.containsKey(key + ":" + direction + ":conditional")) return false;
            String value = directional(tags, key, direction);
            if (value != null) return "yes".equals(value);
        }
        return false;
    }

    double carriagewayRadius() {
        for (String code : mapped) {
            if (code.startsWith(LANES) && code.length() == LANES.length() + 1) {
                int lanes = code.charAt(LANES.length()) - '0';
                if (lanes >= 4 && lanes <= 9) return Math.min(19, lanes * 1.9 + 6);
            }
        }
        return 12;
    }

    private static List<String> waySigns(Map<String, String> tags, String direction) {
        List<String> signs = new ArrayList<>(signsWithValues(directional(tags, "traffic_sign", direction), tags));
        for (String[] mapping : new String[][]{{"maxaxleload", "3.12"}, {"maxheight", "3.13"},
                {"maxwidth", "3.14"}, {"maxlength", "3.15"}}) {
            String key = mapping[0];
            boolean conditional = false;
            for (String field : tags.keySet()) {
                if (field != null && field.startsWith(key + ":") && field.endsWith(":conditional")) conditional = true;
            }
            String raw = directional(tags, key, direction);
            if (!conditional && raw != null && raw.trim().matches("[0-9]{1,2}(?:[.,][0-9]{1,2})?(?: [mt])?")) {
                String value = raw.trim().replace(',', '.').split(" ")[0];
                if (Double.parseDouble(value) > 0) signs.add("RU:" + mapping[1] + "[" + value + "]");
            }
        }
        // A right-hand-traffic driver sees the right curb in the travel direction,
        // which is OSM's left curb when travelling backwards along the way.
        String curb = "parking:" + ("forward".equals(direction) ? "right" : "left");
        String both = "parking:both";
        String restriction = curb + ":restriction";
        if (!tags.containsKey(restriction + ":conditional") && !tags.containsKey(both + ":restriction:conditional")) {
            String parking = tags.containsKey(restriction) ? tags.get(restriction) : tags.get(both + ":restriction");
            if (parking == null && !tags.containsKey(curb) && !tags.containsKey(both)) {
                String relative = "forward".equals(direction) ? "right" : "left";
                String legacy = "parking:condition:" + relative;
                if (!tags.containsKey(legacy + ":conditional") && !tags.containsKey("parking:condition:both:conditional")) {
                    parking = tags.containsKey(legacy) ? tags.get(legacy) : tags.get("parking:condition:both");
                }
            }
            if ("no_stopping".equals(parking)) signs.add("RU:3.27");
            if ("no_parking".equals(parking)) signs.add("RU:3.28");
        }
        String provision = tags.containsKey(curb) ? tags.get(curb) : tags.get(both);
        String fee = tags.containsKey(curb + ":fee") ? tags.get(curb + ":fee") : tags.get(both + ":fee");
        if (("lane".equals(provision) || "street_side".equals(provision) || "on_kerb".equals(provision))
                && "yes".equals(fee) && !tags.containsKey(curb + ":fee:conditional")
                && !tags.containsKey(both + ":fee:conditional")) signs.add(PAID_PARKING);
        return signs;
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

    static List<String> mappedSigns(String raw) {
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        List<String> signs = new ArrayList<>();
        String country = "";
        for (String part : raw.split("[;,|](?![^\\[]*\\])")) {
            String id = part.trim().replace(',', '.');
            if (!id.matches("[A-Za-zА-Яа-яЁё0-9_:.+\\[\\]-]{1,48}") || "yes".equals(id) || "no".equals(id)) continue;
            if (id.matches("[A-Za-z]{2}:.+")) country = id.substring(0, 3);
            else if (!country.isEmpty() && Character.isDigit(id.charAt(0))) id = country + id;
            if (!signs.contains(id)) signs.add(id);
            if (signs.size() >= 16) break;
        }
        return Collections.unmodifiableList(signs);
    }

    static String encoded(List<String> codes) {
        StringBuilder text = new StringBuilder();
        for (String code : codes) {
            if (text.length() > 0) text.append('|');
            text.append(code);
        }
        return text.toString();
    }

    static List<String> pointSigns(Map<String, String> tags, String direction, boolean oneWay) {
        if (tags == null) return Collections.emptyList();
        String key = "traffic_sign:" + direction;
        if (tags.containsKey(key)) return signsWithValues(tags.get(key), tags);
        String applies = directionTag(tags);
        boolean crossing = "crossing".equals(tags.get("highway")) && applies == null;
        if (!(direction.equals(applies) || "both".equals(applies) || (applies == null && oneWay) || crossing)) {
            return Collections.emptyList();
        }
        return pointCodes(tags);
    }

    static List<String> physicalWarnings(Map<String, String> tags, String direction) {
        if (tags == null) return Collections.emptyList();
        String applies = tags.get("direction");
        if (("forward".equals(applies) || "backward".equals(applies)) && !direction.equals(applies)) {
            return Collections.emptyList();
        }
        List<String> signs = new ArrayList<>(2);
        if (speedHump(tags)) signs.add(BUMP);
        if ("level_crossing".equals(tags.get("railway"))) {
            String barrier = tags.get("crossing:barrier");
            if ("no".equals(barrier) || "uncontrolled".equals(tags.get("level_crossing"))) signs.add("RU:1.2");
            else if ("yes".equals(barrier) || "full".equals(barrier) || "half".equals(barrier)
                    || "double_half".equals(barrier) || "automatic_barrier".equals(tags.get("level_crossing"))) signs.add("RU:1.1");
            else signs.add(UNKNOWN_RAILWAY_CROSSING);
        }
        return signs;
    }

    static boolean speedHump(Map<String, String> tags) {
        String types = tags.get("traffic_calming");
        if (types == null) return false;
        for (String value : types.split(";")) {
            if ("bump".equals(value) || "hump".equals(value) || "table".equals(value) || "cushion".equals(value)) return true;
        }
        return false;
    }

    static String directionTag(Map<String, String> tags) {
        return tags.containsKey("traffic_sign:direction") ? tags.get("traffic_sign:direction") : tags.get("direction");
    }

    static List<String> pointCodes(Map<String, String> tags) {
        String raw = tags.get("traffic_sign");
        String highway = tags.get("highway");
        if (raw == null && ("stop".equals(highway) || "give_way".equals(highway))) raw = highway;
        if (raw == null && "crossing".equals(highway) && !"no".equals(tags.get("crossing"))
                && !"no".equals(tags.get("crossing:markings"))) raw = "RU:5.19.1";
        return signsWithValues(raw, tags);
    }

    private static List<String> signsWithValues(String raw, Map<String, String> tags) {
        List<String> source = mappedSigns(raw);
        // The parking sign and its fee plate have a joint rendering.
        if (source.size() == 2 && source.contains("RU:6.4") && source.contains("RU:8.8")) {
            return Collections.singletonList(PAID_PARKING);
        }
        // Keep other qualified signs out until the plate can travel with them.
        for (String code : source) if (code.startsWith("RU:8.")) return Collections.emptyList();
        List<String> signs = new ArrayList<>();
        int speed = tags.containsKey("maxspeed:conditional") ? 0 : OsmLimits.numericSpeed(tags.get("maxspeed"));
        for (String sign : source) {
            if ("city_limit".equals(sign)) {
                String name = tags.get("name");
                String boundary = tags.get("city_limit");
                String color = tags.get("colour:back");
                if (!"white".equals(color) || !("begin".equals(boundary) || "end".equals(boundary))) continue;
                if (name != null && name.matches("[А-Яа-яЁёA-Za-z0-9 -]{1,32}")) {
                    signs.add("city_" + boundary + ":" + name.replace(' ', '_'));
                } else if ("yes".equals(tags.get("noname"))) {
                    signs.add("city_" + boundary + "_outline");
                }
            } else if ("maxspeed".equals(sign) || "RU:3.24".equals(sign) || sign.startsWith("RU:3.24_")) {
                int value = sign.startsWith("RU:3.24_") ? OsmLimits.numericSpeed(sign.substring(8)) : speed;
                if (value > 0 && !tags.containsKey("maxspeed:conditional")) signs.add("RU:3.24[" + value + "]");
            } else if (!sign.startsWith("RU:3.24[") || !tags.containsKey("maxspeed:conditional")) {
                signs.add(sign);
            }
        }
        return signs;
    }

    RoadRules withPoints(List<String> points) {
        if (points.isEmpty()) return this;
        List<String> combined = new ArrayList<>(points);
        for (String sign : mapped) if (!combined.contains(sign)) combined.add(sign);
        return new RoadRules(speed, noOvertaking, weightTenths, combined);
    }

    static RoadRules common(RoadRules a, RoadRules b) {
        List<String> agreed = new ArrayList<>(a.mapped);
        agreed.retainAll(b.mapped);
        return new RoadRules(a.speed == b.speed ? a.speed : 0,
                a.noOvertaking && b.noOvertaking,
                a.weightTenths == b.weightTenths ? a.weightTenths : 0, agreed);
    }
}
