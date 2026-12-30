package io.github.burimbasic.roadsigns;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Converts OSM turn relations into signs at one unambiguous approach to a junction. */
final class JunctionRestrictions {
    static final class Members {
        String from, to, viaNode;
        final List<String> viaWays = new ArrayList<>();
        boolean invalid;

        void add(String role, String type, String ref) {
            if (ref == null) return;
            if ("from".equals(role) && "way".equals(type)) {
                if (from != null) invalid = true;
                from = ref;
            } else if ("to".equals(role) && "way".equals(type)) {
                if (to != null) invalid = true;
                to = ref;
            } else if ("via".equals(role) && "node".equals(type)) {
                if (viaNode != null || !viaWays.isEmpty()) invalid = true;
                viaNode = ref;
            } else if ("via".equals(role) && "way".equals(type)) {
                if (viaNode != null || viaWays.size() >= 12) invalid = true;
                else viaWays.add(ref);
            }
        }

        boolean usable() {
            return !invalid && from != null && to != null && (viaNode != null || !viaWays.isEmpty());
        }
    }

    private static final class Turn {
        final Members members;
        final String sign;
        Turn(Members members, String sign) { this.members = members; this.sign = sign; }
    }

    private static final class Way {
        final List<String> nodes;
        final boolean forward, backward;

        Way(List<String> nodes, boolean forward, boolean backward) {
            this.nodes = new ArrayList<>(nodes);
            this.forward = forward;
            this.backward = backward;
        }

        int index(String node) {
            int position = nodes.indexOf(node);
            return position == nodes.lastIndexOf(node) ? position : -1;
        }

        boolean canEnter(int i) {
            return i >= 0 && (forward && i > 0 || backward && i < nodes.size() - 1);
        }

        boolean canLeave(int i) {
            return i >= 0 && (forward && i < nodes.size() - 1 || backward && i > 0);
        }

        String onlySharedNode(Way other) {
            String shared = null;
            for (String node : nodes) {
                if (node == null || !other.nodes.contains(node)) continue;
                if (shared != null && !shared.equals(node)) return null;
                shared = node;
            }
            return shared;
        }

        boolean canTraverse(String from, String to) {
            int a = index(from), b = index(to);
            return a >= 0 && b >= 0 && (a < b && forward || a > b && backward);
        }
    }

    private final Set<String> needed = new HashSet<>();
    private final Map<String, Way> ways = new HashMap<>();
    private final List<Turn> turns = new ArrayList<>();
    private final Map<String, List<String>> signs = new HashMap<>();

    void add(Members members, Map<String, String> tags) {
        if (!members.usable() || turns.size() >= 4000) return;
        String except = tags.get("except");
        if (except != null) for (String mode : except.split(";")) {
            if (isCarMode(mode.trim())) return;
        }
        for (String key : tags.keySet()) {
            if ("restriction:conditional".equals(key) || key != null && key.startsWith("restriction:")
                    && key.endsWith(":conditional")
                    && isCarMode(key.substring("restriction:".length(), key.length() - ":conditional".length()))) return;
        }
        String restriction = tags.get("restriction:motorcar");
        if (restriction == null) restriction = tags.get("restriction:motor_vehicle");
        if (restriction == null) restriction = tags.get("restriction:vehicle");
        if (restriction == null) restriction = tags.get("restriction");
        if (restriction == null) return;
        String code;
        switch (restriction) {
            case "no_right_turn": code = "RU:3.18.1"; break;
            case "no_left_turn": code = "RU:3.18.2"; break;
            case "no_u_turn": code = "RU:3.19"; break;
            case "only_straight_on": code = "RU:4.1.1"; break;
            case "only_right_turn": code = "RU:4.1.2"; break;
            case "only_left_turn": code = "RU:4.1.3"; break;
            default: return;
        }
        turns.add(new Turn(members, code));
        needed.add(members.from);
        needed.add(members.to);
        needed.addAll(members.viaWays);
    }

    private static boolean isCarMode(String mode) {
        return "motorcar".equals(mode) || "motor_vehicle".equals(mode) || "vehicle".equals(mode);
    }

    void way(String id, List<String> nodes, boolean forward, boolean backward) {
        if (needed.contains(id)) ways.put(id, new Way(nodes, forward, backward));
    }

    void resolve() {
        for (Turn turn : turns) {
            Members m = turn.members;
            Way from = ways.get(m.from), to = ways.get(m.to);
            if (from == null || to == null) continue;
            String node = m.viaNode;
            if (!m.viaWays.isEmpty()) {
                node = entryOfViaChain(m.viaWays, from, to);
                if (node == null) continue;
            } else if (!to.canLeave(to.index(node))) {
                continue;
            }
            int i = from.index(node);
            if (!from.canEnter(i)) continue;
            boolean forward = from.forward && i > 0;
            boolean backward = from.backward && i < from.nodes.size() - 1;
            if (forward == backward) continue;
            String key = key(m.from, node, forward);
            List<String> list = signs.get(key);
            if (list == null) {
                list = new ArrayList<>();
                signs.put(key, list);
            }
            if (!list.contains(turn.sign)) list.add(turn.sign);
        }
    }

    private String entryOfViaChain(List<String> ids, Way from, Way to) {
        Way current = ways.get(ids.get(0));
        if (current == null) return null;
        String entry = from.onlySharedNode(current);
        if (entry == null) return null;
        String at = entry;
        for (int i = 0; i < ids.size(); i++) {
            Way next = i + 1 == ids.size() ? to : ways.get(ids.get(i + 1));
            if (next == null) return null;
            String exit = current.onlySharedNode(next);
            if (exit == null || !current.canTraverse(at, exit)) return null;
            at = exit;
            current = next;
        }
        return to.canLeave(to.index(at)) ? entry : null;
    }

    List<String> signsAt(String way, String node, boolean forward) {
        List<String> result = node == null ? null : signs.get(key(way, node, forward));
        return result == null ? Collections.emptyList() : result;
    }

    private static String key(String way, String node, boolean forward) {
        return way + ":" + node + ":" + forward;
    }
}
