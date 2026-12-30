package io.github.burimbasic.roadsigns;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class OverpassRoadParser {
    static final int MAX_ROWS = 120000;
    static final int MAX_ADDRESSES = 25000;

    static final class AreaLimitException extends IOException {
        AreaLimitException(String message) { super(message); }
    }

    static final class ResponseException extends IOException {
        ResponseException(String message) { super(message); }
    }

    private OverpassRoadParser() {}

    static int parse(XmlPullParser xml, InputStream input, BufferedWriter writer)
            throws IOException, XmlPullParserException {
        return parse(xml, input, writer, false);
    }

    static int parse(XmlPullParser xml, InputStream input, BufferedWriter writer, boolean withContext)
            throws IOException, XmlPullParserException {
        // Older KXml parsers can reject a setFeature call even when disabled.
        if (xml.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
            xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        }
        xml.setInput(input, null);
        writer.write("lat_a,lon_a,lat_b,lon_b,forward_kmh,backward_kmh,forward_no_overtaking,backward_no_overtaking,forward_weight_tenths,backward_weight_tenths,forward_signs,backward_signs,forward_points,backward_points,forward_camera,forward_camera_m,backward_camera,backward_camera_m");
        if (withContext) writer.write(",road_name,road_ref,road_type");
        writer.newLine();
        List<double[]> points = new ArrayList<>();
        Map<String, String> tags = new HashMap<>();
        Map<String, Map<String, String>> signNodes = new HashMap<>();
        List<String> refs = new ArrayList<>();
        String nodeId = null, relationId = null;
        String from = null, force = null, device = null;
        List<RoadCameras.Marker> cameras = new ArrayList<>();
        JunctionRestrictions restrictions = new JunctionRestrictions();
        JunctionRestrictions.Members turn = new JunctionRestrictions.Members();
        Map<Integer, List<RoadsideSigns.Approach>> wayHumps = new HashMap<>();
        String wayId = "";
        double nodeLat = Double.NaN, nodeLon = Double.NaN;
        Map<String, Integer> signWayCounts = new HashMap<>();
        List<Piece> pieces = new ArrayList<>();
        RoadsideSigns roadside = new RoadsideSigns();
        boolean root = false, complete = false;
        int count = 0;
        SettlementAreas settlements = new SettlementAreas();
        List<RoadLabels.Address> addresses = new ArrayList<>();
        List<List<double[]>> outer = new ArrayList<>(), inner = new ArrayList<>();
        List<double[]> member = null;
        double centerLat = Double.NaN, centerLon = Double.NaN;
        for (int type = xml.nextToken(); type != XmlPullParser.END_DOCUMENT; type = xml.nextToken()) {
            if (type == XmlPullParser.DOCDECL) throw new ResponseException("Unexpected XML doctype");
            String name = xml.getName();
            if (type == XmlPullParser.START_TAG) {
                if (xml.getDepth() == 1) {
                    if (!"osm".equals(name)) throw new ResponseException("Unexpected map response");
                    root = true;
                } else if ("remark".equals(name) && xml.getDepth() == 2) {
                    throw new ResponseException("Incomplete map response");
                } else if ("node".equals(name) && xml.getDepth() == 2) {
                    nodeId = xml.getAttributeValue(null, "id");
                    nodeLat = coordinate(xml.getAttributeValue(null, "lat"));
                    nodeLon = coordinate(xml.getAttributeValue(null, "lon"));
                    tags.clear();
                } else if ("relation".equals(name) && xml.getDepth() == 2) {
                    relationId = xml.getAttributeValue(null, "id");
                    turn = new JunctionRestrictions.Members();
                    from = force = device = null;
                    centerLat = centerLon = Double.NaN;
                    outer.clear();
                    inner.clear();
                    member = null;
                    tags.clear();
                } else if ("member".equals(name) && xml.getDepth() == 3) {
                    String typeName = xml.getAttributeValue(null, "type");
                    String ref = xml.getAttributeValue(null, "ref");
                    String role = xml.getAttributeValue(null, "role");
                    member = null;
                    if ("node".equals(typeName)) {
                        if ("from".equals(role)) from = ref;
                        if ("force".equals(role)) force = ref;
                        if ("device".equals(role)) device = ref;
                    }
                    if (withContext) {
                        turn.add(role, typeName, ref);
                        if ("way".equals(typeName) && ("outer".equals(role) || "inner".equals(role))) {
                            member = new ArrayList<>();
                            ("outer".equals(role) ? outer : inner).add(member);
                        }
                    }
                } else if (withContext && "nd".equals(name) && xml.getDepth() == 4 && member != null) {
                    if (member.size() >= 20000) throw new AreaLimitException("settlement geometry too large");
                    member.add(point(xml));
                } else if (withContext && "center".equals(name) && xml.getDepth() == 3) {
                    centerLat = coordinate(xml.getAttributeValue(null, "lat"));
                    centerLon = coordinate(xml.getAttributeValue(null, "lon"));
                } else if ("way".equals(name) && xml.getDepth() == 2) {
                    centerLat = centerLon = Double.NaN;
                    wayId = xml.getAttributeValue(null, "id");
                    if (wayId == null) wayId = Long.toString(pieces.size());
                    points.clear();
                    refs.clear();
                    tags.clear();
                } else if (xml.getDepth() == 3 && "nd".equals(name)) {
                    String lat = xml.getAttributeValue(null, "lat");
                    String lon = xml.getAttributeValue(null, "lon");
                    if (points.size() >= 10000) throw new AreaLimitException("road geometry too large");
                    refs.add(xml.getAttributeValue(null, "ref"));
                    points.add(lat == null || lon == null ? null :
                            new double[]{Double.parseDouble(lat), Double.parseDouble(lon)});
                } else if (xml.getDepth() == 3 && "tag".equals(name)) {
                    tags.put(xml.getAttributeValue(null, "k"), xml.getAttributeValue(null, "v"));
                }
            } else if (type == XmlPullParser.END_TAG && xml.getDepth() == 1 && "osm".equals(name)) {
                complete = true;
            } else if (type == XmlPullParser.END_TAG && xml.getDepth() == 2 && "node".equals(name)) {
                if (withContext) addAddress(addresses, nodeLat, nodeLon, tags);
                if (nodeId != null && !tags.isEmpty() && (!withContext || isRoadside(tags))) {
                    if (signNodes.size() >= 20000) throw new AreaLimitException("too many mapped signs");
                    signNodes.put(nodeId, new HashMap<>(tags));
                    roadside.add(nodeId, nodeLat, nodeLon, tags);
                    if ("speed_camera".equals(tags.get("highway"))) {
                        addCamera(cameras, nodeId, nodeId, null, RoadRules.directionTag(tags), false);
                    }
                }
            } else if (type == XmlPullParser.END_TAG && xml.getDepth() == 2 && "relation".equals(name)) {
                if (withContext) {
                    addAddress(addresses, centerLat, centerLon, tags);
                    if (SettlementAreas.locality(tags)) settlements.add(outer, inner);
                    if ("restriction".equals(tags.get("type"))) restrictions.add(turn, tags);
                }
                if ("enforcement".equals(tags.get("type")) && from != null) {
                    addCamera(cameras, relationId, force != null ? force : device, from, null, true);
                }
            } else if (type == XmlPullParser.END_TAG && xml.getDepth() == 2 && "way".equals(name)) {
                if (withContext) {
                    addAddress(addresses, centerLat, centerLon, tags);
                    if (SettlementAreas.locality(tags)) settlements.add(Collections.singletonList(points), Collections.emptyList());
                    if (!tags.containsKey("highway") || !Double.isNaN(centerLat)) continue;
                }
                if ("yes".equals(tags.get("area"))) continue;
                RoadLabels.Road road = withContext ? RoadLabels.Road.from(tags) : null;
                boolean localityFallback = withContext && OsmLimits.allowsLocalityFallback(tags);
                RoadRules[] rules = RoadRules.forWay(tags);
                restrictions.way(wayId, refs, rules[0].speed >= 0, rules[1].speed >= 0);
                int firstPiece = pieces.size();
                RoadRules[][] along = OsmLimits.alongWay(rules, tags, refs, signNodes);
                String corridor = tags.get("ref");
                if (corridor == null || corridor.isEmpty()) corridor = tags.get("name");
                if (corridor == null) corridor = "";
                String zoneRoad = corridor.isEmpty() ? "way:" + wayId : tags.get("highway") + ":" + corridor;
                int mappedZone = OsmLimits.mappedZone(tags);
                int urbanLimit = OsmLimits.defaultLimit(OsmLimits.URBAN, tags);
                int ruralLimit = OsmLimits.defaultLimit(OsmLimits.RURAL, tags);
                boolean fillForward = OsmLimits.allowsDefault(tags, "forward");
                boolean fillBackward = OsmLimits.allowsDefault(tags, "backward");
                for (String ref : new java.util.HashSet<>(refs)) {
                    if (signNodes.containsKey(ref)) {
                        roadside.markRoadNode(ref);
                        Integer old = signWayCounts.get(ref);
                        signWayCounts.put(ref, old == null ? 1 : old + 1);
                    }
                }
                for (int i = 1; i < points.size(); i++) {
                    RoadRules[] segmentRules = along == null ? rules : along[i - 1];
                    double[] a = points.get(i - 1), b = points.get(i);
                    if (a == null || b == null) continue;
                    double dy = b[0] - a[0], dx = b[1] - a[1];
                    if ((dx == 0 && dy == 0) || Math.abs(dx) >= 180) continue;
                    int parts = (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dy)) / 0.008);
                    String start = refs.get(i - 1), end = refs.get(i);
                    Map<String, String> startNode = signNodes.get(start), endNode = signNodes.get(end);
                    int startZone = OsmLimits.zoneAfter(startNode, "forward", rules[1].speed < 0);
                    int endZone = OsmLimits.zoneAfter(endNode, "backward", rules[0].speed < 0);
                    int zone = mappedZone != 0 ? mappedZone : startZone == 0 ? endZone
                            : endZone == 0 || startZone == endZone ? startZone : 0;
                    double y = a[0], x = a[1];
                    for (int j = 1; j <= parts; j++) {
                        if (pieces.size() >= MAX_ROWS) throw new AreaLimitException("too many road segments");
                        double nextY = j == parts ? b[0] : a[0] + dy * j / parts;
                        double nextX = j == parts ? b[1] : a[1] + dx * j / parts;
                        roadside.offer(wayId, pieces.size(), y, x, nextY, nextX, segmentRules);
                        String fromZone = j == 1
                                ? OsmLimits.cityBoundary(startNode) ? null : start : wayId + ":" + i + ":" + j;
                        String toZone = j == parts
                                ? OsmLimits.cityBoundary(endNode) ? null : end : wayId + ":" + i + ":" + (j + 1);
                        RoadZones.Edge context = new RoadZones.Edge(zoneRoad, fromZone, toZone,
                                Piece.length(y, x, nextY, nextX), zone);
                        pieces.add(new Piece(y, x, nextY, nextX, segmentRules, wayId, corridor,
                                j == parts ? end : null, j == 1 ? start : null,
                                i == points.size() - 1, i == 1, context,
                                fillForward, fillBackward, urbanLimit, ruralLimit, road, localityFallback));
                        y = nextY;
                        x = nextX;
                    }
                }
                if (withContext && RoadRules.speedHump(tags) && !points.contains(null)) {
                    addWayHump(wayHumps, pieces, firstPiece, refs, tags, signNodes);
                }
            }
        }
        if (!root) throw new ResponseException("Missing map response");
        if (!complete) throw new ResponseException("Incomplete map response");
        List<RoadZones.Edge> context = new ArrayList<>(pieces.size());
        for (Piece piece : pieces) context.add(piece.context);
        int[] zones = RoadZones.resolve(context);
        restrictions.resolve();
        if (!cameras.isEmpty()) {
            RoadCameras routes = new RoadCameras();
            for (Piece piece : pieces) routes.add(piece.cameraLeg());
            routes.resolve(cameras);
        }
        Map<String, Integer> signArrivals = new HashMap<>();
        for (Piece piece : pieces) {
            if (piece.rules[0].speed >= 0 && signNodes.containsKey(piece.end)) addArrival(signArrivals, piece.end);
            if (piece.rules[1].speed >= 0 && signNodes.containsKey(piece.start)) addArrival(signArrivals, piece.start);
        }
        Map<Integer, List<RoadsideSigns.Approach>> approaches = roadside.finish();
        for (int index = 0; index < pieces.size(); index++) {
            Piece p = pieces.get(index);
            int zone = zones[index];
            if (zone == 0 && p.localityFallback
                    && settlements.containsRoad(p.latA, p.lonA, p.latB, p.lonB)) zone = OsmLimits.URBAN;
            p.applyZone(zone);
            List<String> f = warnings(signNodes, signWayCounts, signArrivals, restrictions, p, true);
            List<String> b = warnings(signNodes, signWayCounts, signArrivals, restrictions, p, false);
            List<RoadsideSigns.Approach> cuts = approaches.get(index);
            if (wayHumps.containsKey(index)) {
                cuts = cuts == null ? new ArrayList<>() : new ArrayList<>(cuts);
                cuts.addAll(wayHumps.get(index));
            }
            count += p.write(writer, cuts, f, b);
            if (count > MAX_ROWS) throw new AreaLimitException("too many road segments");
        }
        for (RoadLabels.Address a : addresses) {
            writer.write("address," + a.lat + "," + a.lon + "," + RoadLabels.encode(a.street)
                    + "," + RoadLabels.encode(a.number));
            writer.newLine();
        }
        return count;
    }

    private static List<String> warnings(Map<String, Map<String, String>> tags,
            Map<String, Integer> counts, Map<String, Integer> arrivals,
            JunctionRestrictions restrictions, Piece piece, boolean forward) {
        RoadRules rule = piece.rules[forward ? 0 : 1], other = piece.rules[forward ? 1 : 0];
        if (rule.speed < 0) return Collections.emptyList();
        String id = forward ? piece.end : piece.start;
        String direction = forward ? "forward" : "backward";
        List<String> mapped = pointSigns(tags, counts, arrivals, id,
                forward ? piece.last : piece.first, direction, rule, other);
        List<String> physical = RoadRules.physicalWarnings(tags.get(id), direction);
        List<String> turns = restrictions.signsAt(piece.way, id, forward);
        if (physical.isEmpty() && turns.isEmpty()) return RoadRules.preferCrosswalk(mapped);
        List<String> signs = new ArrayList<>(mapped);
        for (String code : physical) {
            if (RoadRules.UNKNOWN_RAILWAY_CROSSING.equals(code)
                    && (signs.contains("RU:1.1") || signs.contains("RU:1.2"))) continue;
            if (!signs.contains(code)) signs.add(code);
        }
        for (String code : turns) {
            if (!signs.contains(code)) signs.add(code);
        }
        return RoadRules.preferCrosswalk(signs);
    }

    private static void addWayHump(Map<Integer, List<RoadsideSigns.Approach>> cuts, List<Piece> pieces,
            int first, List<String> refs, Map<String, String> tags, Map<String, Map<String, String>> nodes) {
        for (String ref : refs) if (nodes.containsKey(ref) && RoadRules.speedHump(nodes.get(ref))) return;
        double length = 0;
        for (int i = first; i < pieces.size(); i++) length += pieces.get(i).length();
        if (length <= 0 || length > 35) return;
        double distance = length / 2;
        for (int i = first; i < pieces.size(); i++) {
            Piece p = pieces.get(i);
            double part = p.length();
            if (distance > part) {
                distance -= part;
                continue;
            }
            // Keep the marker inside the short raised section and avoid zero-length road rows.
            double fraction = Math.max(.002, Math.min(.998, distance / part));
            List<RoadsideSigns.Approach> signs = new ArrayList<>(2);
            if (p.rules[0].speed >= 0 && !"backward".equals(tags.get("direction"))) {
                signs.add(new RoadsideSigns.Approach(fraction, true, Collections.singletonList("RU:1.17")));
            }
            if (p.rules[1].speed >= 0 && !"forward".equals(tags.get("direction"))) {
                signs.add(new RoadsideSigns.Approach(fraction, false, Collections.singletonList("RU:1.17")));
            }
            if (!signs.isEmpty()) cuts.put(i, signs);
            return;
        }
    }

    private static double[] point(XmlPullParser xml) {
        double lat = coordinate(xml.getAttributeValue(null, "lat"));
        double lon = coordinate(xml.getAttributeValue(null, "lon"));
        return Math.abs(lat) <= 90 && Math.abs(lon) <= 180 ? new double[]{lat, lon} : null;
    }

    private static boolean isRoadside(Map<String, String> tags) {
        String highway = tags.get("highway");
        return tags.containsKey("traffic_sign") || tags.containsKey("traffic_sign:forward")
                || tags.containsKey("traffic_sign:backward")
                || "speed_camera".equals(highway) || "stop".equals(highway)
                || "give_way".equals(highway) || "crossing".equals(highway)
                || "level_crossing".equals(tags.get("railway")) || RoadRules.speedHump(tags);
    }

    private static void addAddress(List<RoadLabels.Address> addresses, double lat, double lon,
            Map<String, String> tags) throws AreaLimitException {
        if (!tags.containsKey("addr:street") || !tags.containsKey("addr:housenumber")) return;
        RoadLabels.Address address = new RoadLabels.Address(lat, lon, tags.get("addr:street"), tags.get("addr:housenumber"));
        if (!address.usable()) return;
        if (addresses.size() >= MAX_ADDRESSES) throw new AreaLimitException("too many mapped addresses");
        addresses.add(address);
    }

    private static void addCamera(List<RoadCameras.Marker> cameras, String id,
            String at, String from, String direction, boolean relation) {
        if (id == null || at == null || at.equals(from) || cameras.size() >= 5000) return;
        try {
            long osmId = Long.parseLong(id);
            if (osmId > 0) cameras.add(new RoadCameras.Marker(relation ? -osmId : osmId, at, from, direction));
        } catch (NumberFormatException ignored) {
            // A malformed feature ID must not replace a valid map cell.
        }
    }

    private static double coordinate(String value) {
        return value == null ? Double.NaN : Double.parseDouble(value);
    }

    private static void addArrival(Map<String, Integer> arrivals, String id) {
        Integer old = arrivals.get(id);
        arrivals.put(id, old == null ? 1 : old + 1);
    }

    private static List<String> pointSigns(Map<String, Map<String, String>> tags,
            Map<String, Integer> counts, Map<String, Integer> arrivals, String id, boolean endpoint, String direction,
            RoadRules rule, RoadRules other) {
        Map<String, String> node = tags.get(id);
        if (rule.speed < 0 || node == null) return Collections.emptyList();
        boolean sharedEndpoint = endpoint && !Integer.valueOf(1).equals(counts.get(id));
        if (!sharedEndpoint || (other.speed < 0 && Integer.valueOf(1).equals(arrivals.get(id)))) {
            return RoadRules.pointSigns(node, direction, other.speed < 0);
        }
        // Crossing nodes belong to every road geometry that actually runs through the crossing.
        if ("crossing".equals(node.get("highway")) && RoadRules.directionTag(node) == null
                && RoadRules.pointCodes(node).contains("RU:5.19.1")) return Collections.singletonList("RU:5.19.1");
        return Collections.emptyList();
    }

    private static final class Piece {
        final double latA, lonA, latB, lonB;
        RoadRules[] rules;
        final RoadZones.Edge context;
        final boolean fillForward, fillBackward;
        final int urbanLimit, ruralLimit;
        final String way, corridor, end, start;
        final boolean last, first, localityFallback;
        final RoadLabels.Road road;
        RoadCameras.Leg cameraLeg;

        Piece(double latA, double lonA, double latB, double lonB, RoadRules[] rules,
              String way, String corridor, String end, String start, boolean last, boolean first,
              RoadZones.Edge context, boolean fillForward, boolean fillBackward, int urbanLimit, int ruralLimit,
              RoadLabels.Road road, boolean localityFallback) {
            this.latA = latA; this.lonA = lonA; this.latB = latB; this.lonB = lonB;
            this.rules = rules; this.way = way; this.corridor = corridor; this.end = end; this.start = start; this.last = last; this.first = first;
            this.context = context;
            this.road = road;
            this.localityFallback = localityFallback;
            this.fillForward = fillForward;
            this.fillBackward = fillBackward;
            this.urbanLimit = urbanLimit;
            this.ruralLimit = ruralLimit;
        }

        void applyZone(int zone) {
            if (zone == 0) return;
            int limit = zone == OsmLimits.URBAN ? urbanLimit : ruralLimit;
            RoadRules f = fillForward ? withDefault(rules[0], limit) : rules[0];
            RoadRules b = fillBackward ? withDefault(rules[1], limit) : rules[1];
            if (f != rules[0] || b != rules[1]) rules = new RoadRules[]{f, b};
        }

        private static RoadRules withDefault(RoadRules rule, int limit) {
            return rule.speed == 0
                    ? new RoadRules(limit, rule.noOvertaking, rule.weightTenths, rule.mapped) : rule;
        }

        RoadCameras.Leg cameraLeg() {
            cameraLeg = new RoadCameras.Leg(way, corridor, start, end, latA, lonA, latB, lonB,
                    rules[0].speed >= 0, rules[1].speed >= 0);
            return cameraLeg;
        }

        int write(BufferedWriter writer, List<RoadsideSigns.Approach> approaches, List<String> f, List<String> b)
                throws IOException {
            if (approaches == null) {
                row(writer, latA, lonA, latB, lonB, f, b);
                return 1;
            }
            // Merge co-located signs and insert the marker into the matching geometry.
            java.util.TreeMap<Double, List<RoadsideSigns.Approach>> cuts = new java.util.TreeMap<>();
            for (RoadsideSigns.Approach approach : approaches) {
                double position = Math.round(approach.fraction * 10000) / 10000.0;
                List<RoadsideSigns.Approach> group = cuts.get(position);
                if (group == null) {
                    group = new ArrayList<>();
                    cuts.put(position, group);
                }
                group.add(approach);
            }
            double a = latA, x = lonA;
            for (Map.Entry<Double, List<RoadsideSigns.Approach>> cut : cuts.entrySet()) {
                double z = latA + (latB - latA) * cut.getKey();
                double y = lonA + (lonB - lonA) * cut.getKey();
                List<String> entering = new ArrayList<>(), returning = new ArrayList<>();
                for (RoadsideSigns.Approach sign : cut.getValue()) {
                    (sign.forward ? entering : returning).addAll(sign.codes);
                }
                row(writer, a, x, z, y, RoadRules.preferCrosswalk(entering), RoadRules.preferCrosswalk(b));
                a = z; x = y; b = returning;
            }
            row(writer, a, x, latB, lonB, f, RoadRules.preferCrosswalk(b));
            return cuts.size() + 1;
        }

        void row(BufferedWriter out, double a, double b, double c, double d, List<String> f, List<String> r)
                throws IOException {
            out.write(a + "," + b + "," + c + "," + d + "," + rules[0].speed + "," + rules[1].speed + ","
                    + (rules[0].noOvertaking ? 1 : 0) + "," + (rules[1].noOvertaking ? 1 : 0) + ","
                    + rules[0].weightTenths + "," + rules[1].weightTenths + ","
                    + RoadRules.encoded(rules[0].mapped) + "," + RoadRules.encoded(rules[1].mapped) + ","
                    + RoadRules.encoded(f) + "," + RoadRules.encoded(r)
                    + cameraFields(cameraLeg == null ? null : cameraLeg.forwardCamera, length(c, d, latB, lonB))
                    + cameraFields(cameraLeg == null ? null : cameraLeg.backwardCamera, length(a, b, latA, lonA))
                    + (road == null ? "" : "," + RoadLabels.encode(road.name) + ","
                            + RoadLabels.encode(road.ref) + "," + RoadLabels.encode(road.type))
                    + "\n");
        }
        private static String cameraFields(CameraApproach camera, double more) {
            return camera == null ? ",0,0" : "," + camera.id + "," + (camera.distance + more);
        }

        double length() { return length(latA, lonA, latB, lonB); }

        private static double length(double a, double b, double c, double d) {
            return RoadMatcher.METERS_PER_DEGREE
                    * Math.hypot(c - a, (d - b) * Math.cos(Math.toRadians((a + c) / 2)));
        }
    }
}
