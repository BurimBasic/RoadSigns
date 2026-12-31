import csv
from pathlib import Path
import struct
import unittest
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app" / "src" / "main" / "assets"
ATTRIBUTION = ROOT / "docs" / "pdd-artwork.tsv"


class PddArtworkTest(unittest.TestCase):
    def test_artwork_archives_cover_catalog(self):
        with ATTRIBUTION.open(encoding="utf-8") as source:
            catalog = {row["id"] for row in csv.DictReader(source, delimiter="\t")}
        packaged = set()
        for group in range(1, 9):
            with ZipFile(ASSETS / f"pdd-signs-{group}.zip") as archive:
                files = archive.infolist()
                self.assertTrue(files)
                for entry in files:
                    self.assertTrue(entry.filename.startswith(f"{group}."))
                    self.assertNotIn("/", entry.filename)
                    self.assertTrue(entry.filename.endswith(".png"))
                    sign_id = entry.filename[:-4]
                    self.assertNotIn(sign_id, packaged)
                    packaged.add(sign_id)
                    with archive.open(entry) as picture:
                        header = picture.read(24)
                    self.assertEqual(header[:8], b"\x89PNG\r\n\x1a\n")
                    width, height = struct.unpack(">II", header[16:24])
                    self.assertTrue(0 < width <= 200 and 0 < height <= 200)
        self.assertEqual(packaged, catalog)
        self.assertTrue({"1.25", "2.4", "2.5", "3.1", "3.20", "3.24", "5.19.1", "8.24"} <= packaged)
