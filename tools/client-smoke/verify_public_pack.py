"""Verify the release JAR against the public DungeonRealms atlas inputs."""

import argparse
import io
import json
import math
import re
import subprocess
import sys
import tempfile
from pathlib import Path, PurePosixPath
from zipfile import BadZipFile, ZipFile

from PIL import Image, ImageChops, ImageDraw


ROOT = "assets/dungeonrealmsmap/map/"
MANIFESTS = {"pack.json", "features.json", "terrain.json", "services.json"}
SERVICE_CATEGORIES = {"banks": "bank", "dungeoneers": "dungeoneer", "npcs": "npc", "anvils": "anvil"}
RAW_WORLD_SUFFIXES = {".mca", ".mcr", ".nbt", ".dat", ".npz", ".zst", ".tar", ".log", ".zip"}
COORDINATES = ("x1", "z1", "x2", "z2")
TEXT_SUFFIXES = {".java", ".py", ".json", ".md", ".gradle", ".properties", ".sh", ".bat", ".kts"}
GENERATED_DIRECTORIES = {".gradle", "build", "run", "logs", "__pycache__"}
PRIVATE_SOURCE = re.compile(
    rb"(?:\b[a-z]:[\\/]Users[\\/]|/(?:mnt/[a-z]/Users|home|Users)/[^/\s]+/|"
    rb"\b(?:r2|s3|gs)://|\bmain-\d{4}-\d{2}-\d{2}-\d{4}\.(?:tar|zip))",
    re.IGNORECASE,
)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def load_json(archive, name):
    return json.loads(archive.read(ROOT + name))


def verify_features(features, categories, public_maps):
    bundled = features["categories"]
    require(len(bundled) == len(categories) and {row["id"] for row in bundled} == categories.keys(),
            "Bundle contains an unapproved or missing feature category")
    for row in bundled:
        source = categories[row["id"]]
        require(row["name"] == source["name"] and row["defaultEnabled"] == source["defaultEnabled"],
                f"Category name or default differs from player policy: {row['id']}")

    for kind in ("points", "regions", "routes"):
        for feature in features[kind]:
            map_id, category = feature["mapId"], feature["category"]
            require(map_id in public_maps and category in categories,
                    f"Feature is outside the public layers: {feature['id']}")
            require(feature["id"].startswith(f"{map_id}.{category}."),
                    f"Feature ID does not match the public map and category: {feature['id']}")
    for label in features["labels"]:
        map_id = label["mapId"]
        require(map_id in public_maps and label["id"].startswith(f"{map_id}.geography."),
                f"Geographic caption is outside the public maps: {label['id']}")

    for point in features["points"]:
        require(not point.get("otherLoot"), f"Non-public reward details on bundled feature: {point['id']}")
        for drop in point.get("gear", []):
            for label in drop.get("stats", []):
                require(not any(character.isdecimal() for character in label),
                        f"Non-public numeric stat data on bundled feature: {point['id']}")


def verify_services(services, features, public_maps):
    require(set(services) == {"categories", "bankMarkers", "retiredPoints", "points"},
            "Service manifest contains fields outside public map metadata")
    categories = services["categories"]
    require({row["id"]: row["icon"] for row in categories} == SERVICE_CATEGORIES
            and len(categories) == len(SERVICE_CATEGORIES), "Unexpected service categories or icons")
    for category in categories:
        require(set(category) == {"id", "name", "icon", "color", "minZoom", "fullscreen", "minimap", "defaultEnabled"},
                f"Unexpected metadata on service category: {category['id']}")

    banks = services["bankMarkers"]
    atlas_banks = {point["id"] for point in features["points"]
                   if point["category"] == "markets" and point["name"].endswith(" Bank · Merchant")}
    require(len(banks) == len(atlas_banks) and set(banks) == atlas_banks,
            "Bank reclassification must reference the published bank markers")

    retired = services["retiredPoints"]
    markets = {point["id"] for point in features["points"] if point["category"] == "markets"} - atlas_banks
    require(len(retired) == len(set(retired)) and set(retired) <= markets,
            "Retired markers must reference distinct public market points outside the banks")

    identifiers = {point["id"] for point in features["points"]}
    for point in services["points"]:
        require(set(point) == {"id", "mapId", "name", "category", "x", "y", "z", "description", "action"},
                "Service point contains fields other than a public location and label")
        point_id, map_id, category = point["id"], point["mapId"], point["category"]
        require(map_id in public_maps and category in SERVICE_CATEGORIES and point_id not in identifiers
                and point_id.startswith(f"{map_id}.{category}."), f"Unexpected service point: {point_id}")
        identifiers.add(point_id)
        require(point["action"] == "openDetails", f"Unexpected service action: {point_id}")
        require(all(type(point[key]) in (int, float) and math.isfinite(point[key]) for key in ("x", "y", "z")),
                f"Invalid service coordinates: {point_id}")
        require(any(area["minX"] <= point["x"] < area["maxX"] + 1
                    and area["minZ"] <= point["z"] < area["maxZ"] + 1
                    for area in public_maps[map_id]["areas"]), f"Service point outside public map coverage: {point_id}")


def coverage_bounds(areas):
    return (
        min(area["minX"] for area in areas),
        min(area["minZ"] for area in areas),
        max(area["maxX"] for area in areas) + 1,
        max(area["maxZ"] for area in areas) + 1,
    )


def verify_tile(archive, tile, map_id, areas):
    path = tile["path"]
    parts = PurePosixPath(path).parts
    require(len(parts) >= 3 and parts[:2] == ("terrain", map_id)
            and ".." not in parts and path.endswith(".png"),
            f"Tile does not belong to its public layer: {path}")

    x1, z1, x2, z2 = (tile[key] for key in COORDINATES)
    with Image.open(io.BytesIO(archive.read(ROOT + path))) as image:
        require(image.format == "PNG" and image.size == (tile["width"], tile["height"]) == (x2 - x1, z2 - z1),
                f"Bundled tile is not calibrated at one pixel per block: {path}")
        red, green, blue, alpha = image.convert("RGBA").split()

    mask = Image.new("L", alpha.size)
    draw = ImageDraw.Draw(mask)
    for area in areas:
        left, top = max(x1, area["minX"]), max(z1, area["minZ"])
        right, bottom = min(x2 - 1, area["maxX"]), min(z2 - 1, area["maxZ"])
        if left <= right and top <= bottom:
            draw.rectangle((left - x1, top - z1, right - x1, bottom - z1), fill=255)
    outside = ImageChops.subtract(alpha, mask).getbbox()
    require(outside is None, f"Tile has nontransparent pixels outside player coverage: {path} at {outside}")
    visible = alpha.point(lambda value: 255 if value else 0)
    require(not any(ImageChops.subtract(channel, visible).getbbox() for channel in (red, green, blue)),
            f"Tile retains hidden RGB values under zero alpha: {path}")
    return path


def verify_terrain(archive, terrain, public_maps):
    require(set(terrain) == {"maps"}, "Terrain manifest contains fields outside rendering metadata")
    layers = terrain["maps"]
    require(len(layers) == len(public_maps) and {layer["id"] for layer in layers} == public_maps.keys(),
            "Bundle contains an unapproved or missing terrain layer")

    paths = set()
    for layer in layers:
        map_id = layer["id"]
        require(set(layer) <= {"id", "name", "dimension", "dimensions", "bounds", "tiles"},
                f"Terrain layer contains fields outside rendering metadata: {map_id}")
        areas = public_maps[map_id]["areas"]
        require(tuple(layer["bounds"][key] for key in COORDINATES) == coverage_bounds(areas),
                f"Bundled map bounds differ from player policy: {map_id}")
        for tile in layer["tiles"]:
            path = verify_tile(archive, tile, map_id, areas)
            require(path not in paths, f"Terrain manifest lists the tile twice: {path}")
            paths.add(path)
    return paths


def verify_atlas_parity(atlas, features):
    importer = Path(__file__).resolve().parents[1] / "import_player_atlas.py"
    with tempfile.TemporaryDirectory(prefix="dr-map-public-") as temp:
        output = Path(temp) / "features.json"
        subprocess.run([sys.executable, str(importer), str(atlas), "--output", str(output)], check=True)
        expected = json.loads(output.read_bytes())
    require(features == expected, "Bundled features differ from a fresh import of the public atlas")


def verify_source_metadata(project):
    source_files = list(project.glob("*.*"))
    source_files.append(project / "gradlew")
    for folder in ("src", "tools"):
        source_files.extend((project / folder).rglob("*"))
    for path in source_files:
        relative = path.relative_to(project)
        if (path.is_file() and (path.name == "gradlew" or path.suffix.casefold() in TEXT_SUFFIXES)
                and not GENERATED_DIRECTORIES.intersection(relative.parts[:-1])):
            require(not PRIVATE_SOURCE.search(path.read_bytes()),
                    f"Private source location or snapshot metadata in {relative}")
    print("Verified: no private source location or snapshot metadata in release source files")


def verify_bundle(jar, policy_path, atlas):
    policy = json.loads(policy_path.read_bytes())
    categories = {category: rules for category, rules in policy["layers"].items() if rules["include"]}
    public_maps = {"mainland": policy["terrain"], "avalon": policy["avalon"]["terrain"]}

    with ZipFile(jar) as archive:
        entries = [entry.filename for entry in archive.infolist() if not entry.is_dir()]
        require(len(entries) == len(set(entries)), "JAR includes duplicate file entries")
        require(not any(PurePosixPath(name).suffix.casefold() in RAW_WORLD_SUFFIXES for name in entries),
                "JAR contains raw world or height data")
        require(not any(PRIVATE_SOURCE.search(archive.read(name)) for name in entries),
                "JAR contains private source location or snapshot metadata")
        require(load_json(archive, "pack.json")["id"] == "dungeonrealms", "Unexpected bundled map pack")
        features = load_json(archive, "features.json")
        verify_features(features, categories, public_maps)
        services = load_json(archive, "services.json")
        verify_services(services, features, public_maps)
        paths = verify_terrain(archive, load_json(archive, "terrain.json"), public_maps)
        contents = {name[len(ROOT):] for name in entries if name.startswith(ROOT)}
        icons = {icon["path"] for icon in features["icons"] if icon.get("path")}
        expected = MANIFESTS | paths | icons
        extra = contents - expected
        missing = expected - contents
        require(not extra and not missing, f"Map archive inventory mismatch. Extra={sorted(extra)}, missing={sorted(missing)}")

    if atlas is not None:
        verify_atlas_parity(atlas, features)
    print(f"Verified: public player policy, {len(paths)} masked terrain tiles and declared map archive inventory"
          + (" match the canonical atlas import" if atlas is not None else ""))
    print(f"Verified: {len(services['bankMarkers'])} published bank markers and "
          f"{len(services['points'])} additional service points follow the supplement schema and public map bounds")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    parser.add_argument("--player-policy", required=True, type=Path, help="DungeonRealms tools/world-map/player-map.json")
    default_atlas = Path(__file__).resolve().parents[1] / "player-atlas-32fa7cc1.zip"
    parser.add_argument("--atlas", type=Path, default=default_atlas,
                        help="Official compiled player release captured locally")
    parser.add_argument("--source", type=Path, help="Also check release source files for private metadata")
    args = parser.parse_args()
    try:
        verify_bundle(args.jar, args.player_policy, args.atlas)
        if args.source is not None:
            verify_source_metadata(args.source)
    except (BadZipFile, KeyError, OSError, ValueError, subprocess.CalledProcessError) as failure:
        parser.exit(1, f"Public map verification failed: {failure}\n")


if __name__ == "__main__":
    main()
