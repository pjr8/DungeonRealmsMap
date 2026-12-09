#!/usr/bin/env python3
"""Add local, floor-specific objective pins to an existing dungeon atlas ZIP."""

import argparse
import json
import math
import re
import struct
import tempfile
import zlib
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


OBJECTIVES = {
    "use": ("Hand-in points", "#F3C46D", ("..###....", ".#***#...", "#**.**#..", "#**.**#..", ".#***#...",
                                           "..#####..", "....##+#.", "....#.##.", ".......#.")),
    "find": ("Item sources", "#88DDD5", ("...####..", "..#****#.", "..#*##*#.", "..#****#.", ".#######.",
                                        ".#*****#.", ".#*#+#*#.", ".#*****#.", ".#######.")),
    "puzzle": ("Puzzle objectives", "#D5ADEE", ("...###...", "..#***#..", ".#*****#.", "#**###**#", "#**#.#**#",
                                               "#**###**#", ".#*****#.", "..#***#..", "...###...")),
}
PIN_ID = re.compile(r"[a-z0-9][a-z0-9_.-]{0,119}\Z")


def objective_png(color, pixels):
    """Encode a small atlas-style RGBA silhouette without image dependencies."""
    rgb = tuple(bytes.fromhex(color[1:]))
    palette = {
        ".": b"\0\0\0\0", "#": b"\x10\x19\x22\xff", "+": bytes((*rgb, 255)),
        "*": bytes((*(channel + (255 - channel) // 3 for channel in rgb), 255)),
    }
    image = b"".join(b"\0" + b"".join(palette[pixel] for pixel in line) for line in pixels)

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    header = struct.pack(">IIBBBBB", len(pixels[0]), len(pixels), 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(image)) + chunk(b"IEND", b"")


def make_features(maps, objectives, previous=None):
    """Build a distinct searchable pin on the one view matching its elevation."""
    layers = {}
    for layer in maps:
        dungeon = layer["dungeon"]
        if not dungeon.get("archived", False):
            layers.setdefault(dungeon["id"], []).append(layer)

    features = dict(previous or {})
    reserved = {f"dungeon-objective-{key}" for key in OBJECTIVES}
    for field in ("categories", "icons", "points"):
        key = "category" if field == "points" else "id"
        features[field] = [item for item in features.get(field, []) if item[key] not in reserved]

    icons = {}
    used = set()
    existing = {(point.get("mapId", maps[0]["id"]), point["id"]) for point in features["points"]}
    seen = set()
    if not isinstance(objectives, dict):
        raise ValueError("Expected dungeon IDs with lists of objective pins")
    for dungeon_id, markers in objectives.items():
        if dungeon_id not in layers or not isinstance(markers, list):
            raise ValueError(f"Invalid active dungeon objective group {dungeon_id}")
        for marker in markers:
            name, description = marker["name"].strip(), marker["description"].strip()
            point_id = f"{dungeon_id}.{marker['id']}"
            kind = marker["kind"]
            if (not PIN_ID.fullmatch(point_id) or not 0 < len(name) <= 150
                    or not 0 < len(description) <= 4096 or kind not in OBJECTIVES):
                raise ValueError(f"Invalid objective {point_id}")
            x, y, z = marker["position"]
            if not all(type(value) in (int, float) and math.isfinite(value) for value in (x, y, z)):
                raise ValueError(f"Invalid position for {point_id}")
            floor = [layer for layer in layers[dungeon_id]
                     if layer["dungeon"].get("minY", math.inf) <= y < layer["dungeon"].get("maxY", -math.inf)]
            if len(floor) != 1:
                raise ValueError(f"Expected one matching floor for {point_id}")
            layer = floor[0]
            bounds = layer["bounds"]
            key = (layer["id"], point_id)
            if (point_id in seen or key in existing
                    or not (bounds["x1"] <= x < bounds["x2"] and bounds["z1"] <= z < bounds["z2"])):
                raise ValueError(f"Duplicate or out-of-bounds objective {point_id}")
            seen.add(point_id)
            used.add(kind)
            point = {"mapId": key[0], "id": point_id, "name": name,
                     "category": f"dungeon-objective-{kind}", "x": x, "y": y, "z": z,
                     "description": description, "action": "setWaypoint", "labelStyle": "landmark"}
            hand_in = marker.get("handIn")
            if hand_in is not None:
                items = hand_in["items"]
                trigger = hand_in["trigger"]
                if (kind != "use" or trigger not in {"hopper", "pedestal"} or y != math.floor(y)
                        or not isinstance(items, list) or not 1 <= len(items) <= 12
                        or not all(isinstance(item, str) and PIN_ID.fullmatch(item) for item in items)
                        or len(items) != len(set(items))):
                    raise ValueError(f"Invalid hand-in metadata for {point_id}")
                point["handIn"] = {"items": items, "trigger": trigger}
            features["points"].append(point)

    for kind, (name, color, rows) in OBJECTIVES.items():
        if kind not in used:
            continue
        icon_id = f"dungeon-objective-{kind}"
        path = f"icons/{icon_id}.png"
        features["categories"].append({"id": icon_id, "name": name, "icon": icon_id, "color": color})
        features["icons"].append({"id": icon_id, "path": path, "width": 13, "height": 13})
        icons[path] = objective_png(color, rows)
    return features, icons


def update_atlas(source, objectives, output):
    """Preserve terrain bytes and replace only objective markers and their icons."""
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".objective-pack-", dir=output.parent) as temporary:
        pending = Path(temporary) / output.name
        with ZipFile(source) as original, ZipFile(pending, "w") as updated:
            manifest = json.loads(original.read("pack.json"))
            if manifest.get("id") != "dungeon-atlas":
                raise ValueError("Expected a local dungeon atlas")
            maps = json.loads(original.read("terrain.json"))["maps"]
            features, icons = make_features(maps, objectives, json.loads(original.read("features.json")))
            replace = {"features.json"} | {f"icons/dungeon-objective-{key}.png" for key in OBJECTIVES}
            for entry in original.infolist():
                if entry.filename not in replace:
                    updated.writestr(entry, original.read(entry))
            updated.writestr(ZipInfo("features.json"), json.dumps(features, ensure_ascii=False, indent=2) + "\n",
                             ZIP_DEFLATED)
            for path, data in icons.items():
                updated.writestr(ZipInfo(path), data)
        with ZipFile(pending) as final:
            if final.testzip() is not None or len(final.namelist()) != len(set(final.namelist())):
                raise ValueError("Invalid dungeon atlas output")
        pending.replace(output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--atlas", type=Path, required=True)
    parser.add_argument("--objectives", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    update_atlas(args.atlas, json.loads(args.objectives.read_text(encoding="utf-8-sig")), args.output)


if __name__ == "__main__":
    main()
