"""Convert a compiled DungeonRealms player atlas into a Fabric map feature pack."""

import argparse
import hashlib
import json
import math
import re
import tempfile
import unicodedata
from collections import Counter
from pathlib import Path
from zipfile import BadZipFile, ZipFile


MAP_IDS = {"overworld": "mainland", "avalon": "avalon"}
ZONE_LAYERS = {"territory", "chaotic", "stronghold"}
# SHA-256 of the exact manifests served by the official map with the same X-Map-Release header.
SOURCE_RELEASE = "32fa7cc1797271c30503b2abe38d0f09373dee6089f820fcebc8410399e13e72"
SOURCE_ARCHIVE_HASH = "6f727674c37ebd001d3eee3f118d97485b8174108082f1c1656d974a267d82ef"
MANIFEST_HASHES = {
    "manifest.json": "47333b2492266262e4e73f6e914ee4e0de19ed4c1ea676d4222a7ce10affa92c",
    "areas/avalon/manifest.json": "660db29e10fb4fa380624ee6c328d991bbf602a31698bf7a028b8c18f1847bf7",
}
# Replace published sign anchors with walkable positions inside the active overworld entrance regions.
# Match the source position as well as the name so later source changes can take precedence.
DUNGEON_ENTRANCE_APPROACHES = {
    "The Bandit Trove": ((-977, 62, 742), (-977.5, 60, 740.5)),
    "The Conjurer's Chapel": ((-1076, 72, 1001.5), (-1076.5, 69, 1001.5)),
    "Varenglade": ((-817.5, 59, 1400.5), (-817.5, 56, 1400.5)),
    "The Infernal Abyss": ((-281.5, 28, -478), (-300.5, -22, -475.5)),
    "Towers of the Crystalline Void": ((938.5, 42, 1054.5), (939.5, 37, 1059.5)),
}
# Glyph, color, minimum map zoom, minimap visibility.
CATEGORY_STYLES = {
    "dungeon_entrances": ("⚔", "#F0B771", 0.045, True),
    "altar": ("✦", "#DBAFF5", 0.23, True),
    "markets": ("¤", "#FFE099", 0.28, True),
    "territory": ("◆", "#7EC5DB", 0.14, True),
    "chaotic": ("!", "#F4867D", 0.14, True),
    "stronghold": ("♜", "#DE9AE7", 0.14, True),
    "named": ("●", "#F6EDCF", 0.0, True),
    "elite": ("♦", "#F3A266", 0.30, True),
}
# Display style for named settlements on the public map.
SETTLEMENTS = {
    "mainland": {"Andleheim Pier", "Crestguard", "Crestwatch", "Cyrennica", "Gloomy Hollows",
                 "Harrison's Field", "Roughblood", "Tripoli"},
    "avalon": {"Avalon City"},
}
# Normalize older public tier-one icons to the equivalent Minecraft 26.3 materials.
COPPER_GEAR_ICONS = {
    **{f"leather_{kind}": f"copper_{kind}" for kind in ("helmet", "chestplate", "leggings", "boots")},
    **{f"wooden_{kind}": f"copper_{kind}" for kind in ("sword", "shovel", "hoe", "axe")},
}
TOOLS = Path(__file__).resolve().parent
SOURCE_ARCHIVE = TOOLS / f"player-atlas-{SOURCE_RELEASE[:8]}.zip"
DEFAULT_OUTPUT = TOOLS.parent / "src/main/resources/assets/dungeonrealmsmap/map/features.json"
PRIVATE_SOURCE_TEXT = re.compile(r"\b(?:spawners?|loot)\.[a-z0-9]+\b|Source:|Stats:", re.IGNORECASE)
GEAR_SLOTS = {"head", "chest", "legs", "feet", "hand", "offhand"}
ITEM_ID = re.compile(r"(?:(?:copper|leather|chainmail|iron|diamond|golden)_(?:helmet|chestplate|leggings|boots)"
                     r"|(?:copper|wooden|stone|iron|diamond|golden)_(?:sword|axe|hoe|shovel)|crossbow)")
ATTRIBUTE = re.compile(r"[A-Za-z. ]{1,40}")


def atlas_path(root, relative_path):
    """Resolve a manifest path and ensure it points within the compiled atlas."""
    path = (root / relative_path).resolve()
    if not path.is_relative_to(root):
        raise ValueError(f"Atlas resource escapes the input directory: {relative_path!r}")
    return path


def feature_slug(name):
    """Create a stable, mod-compatible key from a public atlas label."""
    ascii_name = unicodedata.normalize("NFKD", name).encode("ascii", "ignore").decode()
    return re.sub(r"[^a-z0-9]+", "-", ascii_name.casefold()).strip("-")[:70] or "location"


def position(values):
    """Convert the source X, Y, Z tuple without rounding fractional waypoints."""
    if len(values) != 3 or not all(type(value) in (int, float) and math.isfinite(value) for value in values):
        raise ValueError(f"Invalid atlas coordinates: {values!r}")
    return dict(zip(("x", "y", "z"), values))


def public_text(value):
    """Validate player-facing labels and descriptions at the same boundary as the website atlas."""
    if not isinstance(value, str) or PRIVATE_SOURCE_TEXT.search(value):
        raise ValueError("Private source metadata in a player layer")
    return value


def add_id(feature_id, seen_ids):
    """Keep a stable unique identity across both maps and all allowed layers."""
    if feature_id in seen_ids:
        raise ValueError(f"Duplicate player feature {feature_id!r}")
    seen_ids.add(feature_id)


def read_manifest(read_asset, path):
    """Require the pinned official catalog, even when ingesting an unpacked copy."""
    raw = read_asset(path)
    if hashlib.sha256(raw).hexdigest() != MANIFEST_HASHES[path]:
        raise ValueError(f"Expected official player atlas release {SOURCE_RELEASE[:8]} for {path}")
    return json.loads(raw)


def category_rows(read_asset, manifest, category):
    """Read one player layer and validate its published checksum and row count."""
    raw = read_asset(f"{manifest['dataPath']}/{category['file']}")
    checked_name = f"{category['id']}.{hashlib.sha256(raw).hexdigest()[:12]}.json"
    if category["file"] != checked_name:
        raise ValueError(f"Checksum mismatch in {category['file']}")
    rows = json.loads(raw)
    if not isinstance(rows, list) or len(rows) != category["count"]:
        raise ValueError(f"Marker count mismatch in {checked_name}")
    size = 9 if category["id"] == "elite" else 8
    if any(not isinstance(row, list) or len(row) != size for row in rows):
        raise ValueError(f"Unexpected public row fields in {checked_name}")
    return rows


def mainland_labels(manifest, seen_ids):
    """Use the published navigation windows as approximate anchors for geographic names."""
    for region in manifest["regions"]:
        name = public_text(region["name"])
        x, z, half_width, half_depth = (region["view"][key] for key in ("x", "z", "halfWidth", "halfDepth"))
        label_id = f"mainland.geography.{feature_slug(name)}"
        if any(type(value) not in (int, float) or not math.isfinite(value)
               for value in (x, z, half_width, half_depth)) or min(half_width, half_depth) <= 0:
            raise ValueError(f"Invalid published geographic view for {label_id!r}")
        add_id(label_id, seen_ids)
        yield dict(id=label_id, mapId="mainland", name=name, x=x, z=z, style="region",
                   halfWidth=half_width, halfDepth=half_depth)


def elite_gear(equipment):
    """Retain the public gear identity and attribute names only."""
    for item in equipment:
        name, slot, tier, icon, stats = (item[key] for key in ("name", "slot", "tier", "icon", "stats"))
        if slot not in GEAR_SLOTS or type(tier) is not int or not 1 <= tier <= 5 or not ITEM_ID.fullmatch(icon):
            raise ValueError(f"Invalid public gear item {name!r}")
        if not isinstance(stats, list) or any(not ATTRIBUTE.fullmatch(public_text(stat)) for stat in stats):
            raise ValueError(f"Unexpected public gear attributes for {name!r}")
        if tier == 1:
            icon = COPPER_GEAR_ICONS.get(icon, icon)
        yield dict(name=public_text(name), slot=slot, tier=tier, icon=icon, stats=stats)


def map_features(read_asset, manifest, output, categories, seen_ids):
    """Import only the points and boundaries that belong to the official player layers."""
    if manifest.get("profile") != "player" or manifest.get("id") not in MAP_IDS:
        raise ValueError(f"Expected a player atlas for Andalucia or Avalon: {manifest.get('id')!r}")
    map_id = MAP_IDS[manifest["id"]]
    data_path = "data" if map_id == "mainland" else "areas/avalon/data"
    if manifest["dataPath"] != data_path:
        raise ValueError(f"Unexpected public data directory for {map_id}")
    if map_id == "mainland":
        # Avalon's overview entries duplicate its existing landmarks, which have precise coordinates.
        output["labels"].extend(mainland_labels(manifest, seen_ids))
    map_categories = set()
    for category in manifest["categories"]:
        category_id = category["id"]
        if category_id not in CATEGORY_STYLES or category_id in map_categories:
            raise ValueError(f"Unexpected or duplicate public layer {category_id!r}")
        map_categories.add(category_id)
        if type(category["defaultEnabled"]) is not bool:
            raise ValueError(f"Invalid default visibility for {category_id!r}")
        glyph, color, zoom, minimap = CATEGORY_STYLES[category_id]
        settings = dict(id=category_id, name=public_text(category["name"]), icon=category_id, color=color,
                        minZoom=zoom, fullscreen=True, minimap=minimap, defaultEnabled=category["defaultEnabled"])
        if category_id not in categories:
            categories[category_id] = settings
            output["icons"].append(dict(id=category_id, glyph=glyph))
        elif categories[category_id] != settings:
            raise ValueError(f"Inconsistent settings for {category_id!r}")
        rows = category_rows(read_asset, manifest, category)
        slugs = Counter(feature_slug(row[3]) for row in rows)
        for row in rows:
            feature, layer = public_feature(row, map_id, category_id, color, slugs)
            add_id(feature["id"], seen_ids)
            # The official Throne landmark predates the relocation to Imp Quarters. Keep
            # the separate current official Impa encounter without an obsolete waypoint.
            if feature["id"] == "avalon.named.impa-s-throne" and row[:3] == [-1096.5, 109, -3489.5]:
                continue
            output[layer].append(feature)


def public_feature(row, map_id, category, color, slugs):
    """Convert an approved player point or polygon, projecting only public fields."""
    x, y, z, name, description, geometry, stroke, is_line, *loot = row
    slug = feature_slug(public_text(name))
    feature_id = f"{map_id}.{category}.{slug}"
    if slugs[slug] > 1:
        coordinates = json.dumps([x, y, z], separators=(",", ":")).encode()
        feature_id += "." + hashlib.sha256(coordinates).hexdigest()[:10]
    coords = (x, y, z)
    if map_id == "mainland" and category == "dungeon_entrances":
        approach = DUNGEON_ENTRANCE_APPROACHES.get(name)
        if approach is not None and coords == approach[0]:
            coords = approach[1]
    feature = dict(id=feature_id, name=name, category=category, mapId=map_id,
                   description=public_text(description).replace("—", "-").strip(), **position(coords))
    if is_line is not False or not isinstance(geometry, list) or bool(geometry) != (category in ZONE_LAYERS):
        raise ValueError(f"Unexpected shape in public layer: {feature_id}")
    if geometry:
        vertices = [{"x": vertex["x"], "z": vertex["z"]} for vertex in map(position, geometry)]
        if len({(v["x"], v["z"]) for v in vertices}) < 3:
            raise ValueError(f"Too few distinct vertices in {feature_id}")
        return dict(feature, vertices=vertices, action="openDetails", color=stroke or color), "regions"

    if category == "named":
        feature["labelStyle"] = "settlement" if name in SETTLEMENTS[map_id] else "landmark"
    if loot:
        feature["gear"] = list(elite_gear(loot[0]))
    return dict(feature, action="setWaypoint"), "points"


def convert_atlas(read_asset):
    """Build one feature pack from the pinned public site catalog."""
    manifest = read_manifest(read_asset, "manifest.json")
    if manifest.get("profile") != "player" or manifest.get("id") != "overworld":
        raise ValueError("Expected the compiled player atlas root")
    output = dict(categories=[], icons=[], points=[], regions=[], routes=[], labels=[],
                  publicSource=dict(url="https://www.dungeonrealms.net/map/", release=SOURCE_RELEASE))
    categories = {}
    seen_ids = set()
    maps = manifest["maps"]
    if sorted(entry["id"] for entry in maps) != sorted(MAP_IDS):
        raise ValueError("Expected both Andalucia and Avalon in the compiled player atlas")
    for entry in maps:
        area_manifest = manifest if entry["id"] == "overworld" else read_manifest(read_asset, entry["manifest"])
        if area_manifest.get("id") != entry["id"]:
            raise ValueError(f"Map manifest does not match {entry['id']!r}")
        map_features(read_asset, area_manifest, output, categories, seen_ids)
    output["categories"] = list(categories.values())
    return output


def import_atlas(atlas, target):
    """Validate the public source archive or directory before atomically replacing the output."""
    atlas = atlas.resolve()
    if atlas.is_file():
        with atlas.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != SOURCE_ARCHIVE_HASH:
                raise ValueError(f"Expected the pinned official player archive for release {SOURCE_RELEASE[:8]}")
            stream.seek(0)
            with ZipFile(stream) as archive:
                output = convert_atlas(archive.read)
    else:
        output = convert_atlas(lambda name: atlas_path(atlas, name).read_bytes())

    target.parent.mkdir(parents=True, exist_ok=True)
    temporary_path = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", newline="\n", dir=target.parent,
                                         delete=False) as stream:
            temporary_path = Path(stream.name)
            json.dump(output, stream, ensure_ascii=False, indent=2, allow_nan=False)
            stream.write("\n")
        temporary_path.replace(target)
    finally:
        if temporary_path is not None:
            temporary_path.unlink(missing_ok=True)
    print(f"Wrote {len(output['points'])} points, {len(output['regions'])} regions, "
          f"{len(output['routes'])} routes and {len(output['labels'])} geographic labels to {target}")


def main():
    """Import the verified public release offline."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("atlas", type=Path, nargs="?", default=SOURCE_ARCHIVE,
                        help="Archive or directory containing the pinned official release (default: bundled archive)")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    args = parser.parse_args()
    try:
        import_atlas(args.atlas, args.output)
    except (OSError, ValueError, KeyError, TypeError, BadZipFile) as failure:
        parser.exit(1, f"Could not import player atlas: {failure}\n")


if __name__ == "__main__":
    main()
