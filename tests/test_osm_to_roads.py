import csv
from io import StringIO
from pathlib import Path
import tempfile
import unittest

from tools.osm_to_roads import HEADER, write_segments


class OsmConverterTest(unittest.TestCase):
    def test_fragment_directions_and_unknown_competitors(self):
        xml = """<osm>
        <node id="1" lat="60" lon="24"/>
        <node id="2" lat="60.001" lon="24"/>
        <node id="3" lat="60.002" lon="24"/>
        <way id="1"><nd ref="1"/><nd ref="2"/>
          <tag k="highway" v="primary"/><tag k="maxspeed" v="80"/>
          <tag k="maxspeed:forward" v="60"/><tag k="oneway" v="-1"/></way>
        <way id="2"><nd ref="2"/><nd ref="3"/>
          <tag k="highway" v="residential"/><tag k="maxspeed" v="40"/>
          <tag k="maxspeed:conditional" v="30 @ (wet)"/></way>
        <way id="3"><nd ref="1"/><nd ref="999"/><nd ref="3"/>
          <tag k="highway" v="service"/></way>
        <way id="4"><nd ref="1"/><nd ref="2"/>
          <tag k="highway" v="residential"/></way>
        </osm>"""
        with tempfile.TemporaryDirectory() as work:
            source = Path(work) / "sample.osm"
            source.write_text(xml, encoding="utf-8")
            output = StringIO()
            writer = csv.writer(output)
            writer.writerow(HEADER)
            self.assertEqual(write_segments(source, writer), 3)
        rows = list(csv.reader(StringIO(output.getvalue())))
        self.assertEqual([row[-2:] for row in rows[1:]], [["-1", "80"], ["0", "0"], ["0", "0"]])
