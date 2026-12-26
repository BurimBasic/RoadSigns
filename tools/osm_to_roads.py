"""Convert a local OpenStreetMap XML extract to a RoadSigns road-segment CSV."""

import argparse
import csv
import math
from pathlib import Path
import re
import tempfile
import xml.etree.ElementTree as ET

ROADS = {
    "motorway", "trunk", "primary", "secondary", "tertiary",
    "unclassified", "residential", "living_street", "service",
    "road", "track", "motorway_link", "trunk_link", "primary_link",
    "secondary_link", "tertiary_link",
}
HEADER = ("lat_a", "lon_a", "lat_b", "lon_b", "forward_kmh", "backward_kmh")


def kmh(value):
    match = re.fullmatch(r"([0-9]{1,3})(?: km/h)?", value.strip())
    if not match:
        return 0
    speed = int(match[1])
    return speed if 5 <= speed <= 130 and speed % 5 == 0 else 0


def directional_limits(tags):
    base = tags.get("maxspeed", "")
    forward = kmh(tags.get("maxspeed:forward", base))
    backward = kmh(tags.get("maxspeed:backward", base))
    has_extra_speed_rules = any(
        key.startswith("maxspeed:") and key not in {"maxspeed:forward", "maxspeed:backward", "maxspeed:type"}
        for key in tags
    )
    oneway = tags.get("oneway")
    if oneway is None and (tags["highway"] == "motorway" or tags.get("junction") == "roundabout"):
        oneway = "yes"
    if (has_extra_speed_rules or any(key.startswith("oneway:") for key in tags)
            or oneway not in {None, "no", "0", "false", "yes", "1", "true", "-1"}):
        return 0, 0
    if oneway in {"yes", "1", "true"}:
        backward = -1
    elif oneway == "-1":
        forward = -1
    return forward, backward


def read_elements(path):
    events = iter(ET.iterparse(path, events=("start", "end")))
    _, root = next(events)
    if root.tag != "osm":
        raise ValueError("Expected an OSM XML extract")
    depth = 1
    for event, elem in events:
        if event == "start":
            depth += 1
            continue
        if depth == 2:
            yield elem
            root.remove(elem)
        depth -= 1


def write_segments(source, writer):
    nodes = {
        e.attrib["id"]: (float(e.attrib["lat"]), float(e.attrib["lon"]))
        for e in read_elements(source) if e.tag == "node"
    }
    count = 0
    for way in read_elements(source):
        if way.tag != "way":
            continue
        tags = {tag.attrib["k"]: tag.attrib["v"] for tag in way.findall("tag")}
        if tags.get("highway") not in ROADS or tags.get("area") == "yes":
            continue
        limits = directional_limits(tags)
        refs = [nd.attrib["ref"] for nd in way.findall("nd")]
        for left, right in zip(refs, refs[1:]):
            a, b = nodes.get(left), nodes.get(right)
            if a is None or b is None or a == b or abs(a[1] - b[1]) >= 180:
                continue
            parts = max(1, math.ceil(max(abs(a[0] - b[0]), abs(a[1] - b[1])) / 0.008))
            previous = a
            for i in range(1, parts + 1):
                point = b if i == parts else tuple(x + (y - x) * i / parts for x, y in zip(a, b))
                writer.writerow((*previous, *point, *limits))
                previous = point
                count += 1
                if count > 1_000_000:
                    raise ValueError("Extract is too large; use a smaller regional extract")
    if not count:
        raise ValueError("No supported roads with complete geometry found")
    return count


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("osm", type=Path)
    parser.add_argument("csv", type=Path)
    args = parser.parse_args()
    if args.osm.resolve() == args.csv.resolve():
        parser.error("Input and output must be different files")
    temp = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", newline="",
                                         dir=args.csv.parent, delete=False) as output:
            temp = Path(output.name)
            writer = csv.writer(output, lineterminator="\n")
            writer.writerow(HEADER)
            count = write_segments(args.osm, writer)
        temp.replace(args.csv)
    except (OSError, ValueError, KeyError, ET.ParseError) as error:
        parser.exit(1, f"{error}\n")
    finally:
        if temp is not None:
            temp.unlink(missing_ok=True)
    print(f"{count} segments. © OpenStreetMap contributors · ODbL")


if __name__ == "__main__":
    main()
