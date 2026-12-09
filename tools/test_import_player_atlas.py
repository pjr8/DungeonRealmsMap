"""Regression checks for the bundled atlas's public-data boundary."""

import json
import tempfile
import unittest
from collections import Counter
from pathlib import Path
from zipfile import ZipFile

import import_player_atlas as importer


class PublicAtlasImportTest(unittest.TestCase):
    def test_bundled_features_reproduce_the_public_release(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "features.json"
            importer.import_atlas(importer.SOURCE_ARCHIVE, output)
            self.assertEqual(output.read_bytes(), importer.DEFAULT_OUTPUT.read_bytes())

        with ZipFile(importer.SOURCE_ARCHIVE) as archive:
            expected_points = Counter()
            expected_areas = Counter()
            expected_gear = Counter()
            for path in importer.MANIFEST_HASHES:
                manifest = json.loads(archive.read(path))
                map_id = importer.MAP_IDS[manifest["id"]]
                for category in manifest["categories"]:
                    layer = category["id"]
                    rows = json.loads(archive.read(f"{manifest['dataPath']}/{category['file']}"))
                    for x, y, z, name, _, geometry, _, _, *equipment in rows:
                        if map_id == "mainland" and layer == "dungeon_entrances":
                            source, approach = importer.DUNGEON_ENTRANCE_APPROACHES[name]
                            self.assertEqual((x, y, z), source)
                            x, y, z = approach
                        key = (map_id, layer, name, x, y, z)
                        if geometry:
                            expected_areas[key + (tuple((vx, vz) for vx, _, vz in geometry),)] += 1
                        elif key != ("avalon", "named", "Impa's Throne", -1096.5, 109, -3489.5):
                            expected_points[key] += 1
                        for item in equipment[0] if equipment else ():
                            icon = item["icon"]
                            if item["tier"] == 1:
                                icon = importer.COPPER_GEAR_ICONS.get(icon, icon)
                            expected_gear[(name, item["name"], item["slot"], item["tier"],
                                           icon, tuple(item["stats"]))] += 1

        features = json.loads(importer.DEFAULT_OUTPUT.read_bytes())

        def point_key(feature):
            return tuple(feature[k] for k in ("mapId", "category", "name", "x", "y", "z"))

        self.assertEqual(expected_points, Counter(map(point_key, features["points"])))
        self.assertEqual(expected_areas, Counter(point_key(a) + (tuple((v["x"], v["z"]) for v in a["vertices"]),)
                                                 for a in features["regions"]))
        self.assertEqual(expected_gear, Counter((poi["name"], item["name"], item["slot"], item["tier"],
                                                 item["icon"], tuple(item["stats"]))
                                                for poi in features["points"] for item in poi.get("gear", [])))
        self.assertEqual(features["routes"], [])
        self.assertTrue(all("otherLoot" not in poi for poi in features["points"]))

    def test_unpinned_catalog_and_corrupt_layer_are_rejected(self):
        with ZipFile(importer.SOURCE_ARCHIVE) as archive:
            def unpinned_catalog(path):
                raw = archive.read(path)
                return raw.replace(b'"profile":"player"', b'"profile":"staff"') if path == "manifest.json" else raw

            def corrupt_layer(path):
                raw = archive.read(path)
                return raw + b" " if path.startswith("data/elite.") else raw

            with self.assertRaisesRegex(ValueError, "Expected official player atlas release"):
                importer.convert_atlas(unpinned_catalog)
            with self.assertRaisesRegex(ValueError, "Checksum mismatch"):
                importer.convert_atlas(corrupt_layer)

    def test_a_route_cannot_be_disguised_as_a_public_point(self):
        row = [1, 2, 3, "Landmark", "Public place", [[1, 2, 3], [4, 5, 6]], "", True]
        with self.assertRaisesRegex(ValueError, "Unexpected shape in public layer"):
            importer.public_feature(row, "mainland", "named", "#FFFFFF", Counter({"landmark": 1}))

    def test_gear_rejects_numbers_and_source_metadata(self):
        gear = dict(name="Armor", slot="feet", tier=3, icon="iron_boots", stats=["HP: +637–686"])
        with self.assertRaisesRegex(ValueError, "Unexpected public gear attributes"):
            list(importer.elite_gear([gear]))
        with self.assertRaisesRegex(ValueError, "Private source metadata"):
            importer.public_text("Source: loot.txt")


if __name__ == "__main__":
    unittest.main()
