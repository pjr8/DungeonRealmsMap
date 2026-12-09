#!/usr/bin/env python3
"""Build a machine-local, north-up map pack from audited dungeon worlds.

Run inside the Overviewer renderer image. The release source and the ordinary
atlas are independent of this output. Only manifest JSON and rendered PNGs go
into the local pack.
"""

import argparse
from concurrent.futures import ProcessPoolExecutor
from dataclasses import dataclass
from functools import lru_cache
import json
from pathlib import Path
import re
import shutil
import tempfile
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile, ZipInfo

import numpy as np
from overviewer_core import nbt
from PIL import Image, ImageDraw, ImageFilter

import render_terrain as terrain


@dataclass(frozen=True)
class Dungeon:
    id: str
    name: str
    dimension: str
    cuts: tuple[int, ...]
    default_cut: int | None = None
    reference_y: int | None = None
    archived: bool = False


@dataclass(frozen=True)
class View:
    id: str
    label: str
    default: bool
    floor: int
    cap: int
    target: int | None
    min_y: int | None
    max_y: int | None


CASING = {"bedrock", "stone", "deepslate", "netherrack", "end_stone"}
ROOM_DEPTH = 30
EMPTY_COLUMN = np.iinfo(np.int16).min
LOWEST_VIEW_Y = -2032
HIGHEST_VIEW_Y = 2032
MAP_PADDING = 12


def load_presets(path):
    """Read a local preset list with validated names, dimension keys and cut heights."""
    rows = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(rows, list) or not rows:
        raise ValueError("Dungeon presets must be a nonempty JSON array")

    dungeons = []
    seen_ids = set()
    fields = {"id", "name", "dimension", "cuts", "default_cut", "reference_y", "archived"}
    for index, row in enumerate(rows, 1):
        if not isinstance(row, dict) or set(row) - fields:
            raise ValueError(f"Invalid fields in dungeon preset {index}")
        dungeon_id, name, dimension, cuts = (row.get(key) for key in ("id", "name", "dimension", "cuts"))
        if not isinstance(dungeon_id, str) or not re.fullmatch(r"[a-z0-9][a-z0-9_-]*", dungeon_id):
            raise ValueError(f"Invalid dungeon ID in preset {index}")
        normalized_id = dungeon_id.replace("_", "-")
        if normalized_id in seen_ids:
            raise ValueError(f"Duplicate dungeon ID in preset {index}")
        if not isinstance(name, str) or not name.strip():
            raise ValueError(f"Invalid dungeon name in preset {index}")
        if not isinstance(dimension, str) or not re.fullmatch(r"[a-z0-9][a-z0-9_-]*", dimension):
            raise ValueError(f"Invalid native dimension in dungeon preset {index}")
        if (not isinstance(cuts, list)
                or any(type(cut) is not int or not LOWEST_VIEW_Y <= cut < HIGHEST_VIEW_Y - 1 for cut in cuts)
                or cuts != sorted(set(cuts))):
            raise ValueError(f"Expected increasing, unique cut heights in dungeon preset {index}")

        default_cut, reference_y = row.get("default_cut"), row.get("reference_y")
        if default_cut is None:
            if reference_y is not None:
                raise ValueError(f"Reference Y requires a default cut in dungeon preset {index}")
        elif (type(default_cut) is not int or default_cut not in cuts or type(reference_y) is not int
              or not LOWEST_VIEW_Y <= reference_y <= default_cut):
            raise ValueError(f"Invalid default cut or reference Y in dungeon preset {index}")
        archived = row.get("archived", False)
        if type(archived) is not bool:
            raise ValueError(f"Archived must be a boolean in dungeon preset {index}")

        seen_ids.add(normalized_id)
        dungeons.append(Dungeon(dungeon_id, name, dimension, tuple(cuts), default_cut, reference_y, archived))
    return tuple(dungeons)


def views_for(dungeon, bottom, top):
    """Apply the supplied cut heights and keep the selectors in Y order."""
    views = []
    previous = LOWEST_VIEW_Y
    for cap in dungeon.cuts:
        target = dungeon.reference_y if dungeon.default_cut == cap else cap - 8
        floor = max(bottom, min(cap - ROOM_DEPTH, target - ROOM_DEPTH))
        views.append(View(f"cutaway-{cap}", f"Cutaway Y {cap}", dungeon.default_cut == cap,
                          floor, cap, target, previous, cap + 1))
        previous = cap + 1
    views.append(View("surface", "Full structures", dungeon.default_cut is None, bottom, top, None, previous,
                      HIGHEST_VIEW_Y))
    return tuple(views)


def prepare_jobs(dungeons, worlds, audit, raster_root):
    """Bind every input to its existing successful native chunk audit."""
    if not audit.get("passed"):
        raise ValueError("A passing native dungeon chunk audit is required")
    jobs, maps = [], []
    for dungeon in dungeons:
        world = worlds / dungeon.id
        source = json.loads((world / "source.json").read_text(encoding="utf-8"))
        checked = audit["dungeons"][dungeon.id]
        if (not checked["passed"] or checked.get("chunks", 0) <= 0
                or checked.get("levelDataVersion") != terrain.WORLD_DATA_VERSION
                or source["worldSha256"] != checked.get("worldSha256")
                or source["dimension"] != dungeon.dimension):
            raise ValueError(f"Audit does not match the native wrapper for {dungeon.name}")
        x1, bottom, z1, east, top, south = checked["occupiedSectionEnvelope"]
        coverage = {"areas": [{"minX": x1, "minZ": z1, "maxX": east, "maxZ": south}]}
        bounds, regions = terrain.coordinates(coverage)
        views = views_for(dungeon, bottom, top)
        maps.append((dungeon, bounds, views))
        records = []
        for view in views:
            stage = raster_root / dungeon.id / view.id
            stage.mkdir(parents=True)
            records.append((view, stage))
        native_regions = world / "world" / "dimensions" / "minecraft" / dungeon.dimension / "region"
        existing = [(rx, rz, native_regions / f"r.{rx}.{rz}.mca") for rx, rz in regions]
        existing = [(rx, rz, path) for rx, rz, path in existing if path.is_file()]
        if not existing:
            raise ValueError(f"No native region files for {dungeon.name}")
        for rx, rz, path in existing:
            jobs.append((dungeon.id, path, rx, rz, bottom, top, coverage["areas"], records))
    return jobs, maps


@lru_cache(maxsize=2048)
def palette_kinds(names):
    kinds = []
    for name in names:
        name = name.removeprefix("minecraft:")
        if (name in terrain.EMPTY or name == "redstone_wire"
                or name.endswith(("_torch", "_sign", "_banner", "_button"))):
            kinds.append(0)
        else:
            kinds.append(1 if name in CASING else 2)
    return np.array(kinds, dtype=np.uint8)


def column_materials(chunk, bottom, top):
    """Decode significant blocks once for all cutaways in one native chunk."""
    blocks = np.zeros((top - bottom + 3, terrain.CHUNK_SIDE, terrain.CHUNK_SIDE), dtype=np.uint8)
    for section in chunk.get("sections", ()):
        levels = int(section["Y"]) * terrain.CHUNK_SIDE
        start, end = max(levels, bottom), min(levels + terrain.CHUNK_SIDE, top + 3)
        states = section.get("block_states", {})
        palette = states.get("palette", ())
        if start >= end or not palette:
            continue
        names = tuple(terrain.state_name(state) for state in palette)
        kinds = palette_kinds(names)
        target = blocks[start - bottom:end - bottom]
        if len(kinds) == 1:
            target[:] = kinds[0]
        else:
            bits = max(4, (len(kinds) - 1).bit_length())
            indices = terrain.unpack_indices(states["data"], bits, terrain.CHUNK_SIDE ** 3).reshape(terrain.CHUNK_CELLS)
            target[:] = kinds[indices[start - levels:end - levels]]
    return blocks


def room_floors(blocks, bottom, view):
    """Expose the nearest traversable interior under this cut instead of the solid ceiling."""
    levels = bottom + np.arange(len(blocks) - 2, dtype=np.int16)
    present = blocks[:-2] > 0
    open_above = (blocks[1:-1] == 0) & (blocks[2:] == 0)
    in_view = (levels >= view.floor) & (levels <= view.cap)
    candidates = present & open_above & in_view[:, None, None]
    score = np.abs(levels - view.target + 1)[:, None, None] * 2 + (blocks[:-2] == 1) * 5
    winner = np.where(candidates, score, 32767).argmin(axis=0)
    visible = candidates.any(axis=0)
    return np.where(visible, bottom + winner, EMPTY_COLUMN).astype(np.int16)


def wall_rim(floors):
    """Retain a one-block section of surrounding walls for room and corridor outlines."""
    padded = np.pad(floors, 1, constant_values=EMPTY_COLUMN)
    width = terrain.SIDE
    nearest = np.maximum.reduce((padded[1:-1, :width], padded[1:-1, 2:],
                                 padded[:width, 1:-1], padded[2:, 1:-1]))
    room = floors != EMPTY_COLUMN
    rim = ~room & (nearest != EMPTY_COLUMN)
    return np.where(room, floors, nearest), room, rim


def trim_flat_background(surface, height, depth):
    """Remove exposed flat-template grass while retaining enclosed gardens and natural terrain."""
    drawn = surface[..., 3] != 0
    turf = drawn & (surface[..., 4] == terrain.TURF)
    if np.count_nonzero(turf) < 512:
        return
    elevations, counts = np.unique(height[turf], return_counts=True)
    dominant = int(counts.argmax())
    if counts[dominant] < 512:
        return
    flat = turf & (height == elevations[dominant])
    backdrop = Image.fromarray(np.pad((~drawn | flat).astype(np.uint8), 1, constant_values=1)).copy()
    ImageDraw.floodfill(backdrop, (0, 0), 2)
    connected = np.asarray(backdrop)[1:-1, 1:-1] == 2
    borders = Image.fromarray(((drawn & ~flat) * 255).astype(np.uint8))
    nearby = np.asarray(borders.filter(ImageFilter.MaxFilter(17))) != 0
    removed = flat & connected & ~nearby
    surface[removed] = 0
    depth[removed] = 0


def draw_region(job):
    """Generate cut windows and render one whole region for every requested view."""
    slug, path, rx, rz, bottom, top, areas, records = job
    keep = terrain.covered_columns(rx * terrain.SIDE, rz * terrain.SIDE, areas)
    chunk_side = terrain.CHUNK_SIDE
    grid_side = terrain.SIDE // chunk_side
    has_columns = keep.reshape(grid_side, chunk_side, grid_side, chunk_side).any(axis=(1, 3))
    room_maps = {view.id: np.full(keep.shape, EMPTY_COLUMN, dtype=np.int16)
                 for view, _ in records if view.target is not None}
    region = nbt.load_region(str(path))
    chunks = []
    try:
        for cx, cz in region.get_chunks():
            if not has_columns[cz, cx]:
                continue
            window = np.s_[cz * chunk_side:(cz + 1) * chunk_side, cx * chunk_side:(cx + 1) * chunk_side]
            chunk = region.load_chunk(cx, cz)[1]
            materials = column_materials(chunk, bottom, top)
            for view, _ in records:
                if view.target is not None:
                    room_maps[view.id][window] = room_floors(materials, bottom, view)
            chunks.append((window, chunk))
        retained = []
        for view, stage in records:
            shape = keep.shape
            if view.target is None:
                lower = np.full(shape, view.floor, dtype=np.int16)
                upper = np.full(shape, view.cap, dtype=np.int16)
                mask = keep
            else:
                floors, room, rim = wall_rim(room_maps[view.id])
                mask = keep & (room | rim)
                lower = np.maximum(floors, view.floor)
                upper = np.minimum(np.where(rim, floors.astype(np.int32) + 2, floors), view.cap)
            surface = np.zeros((*shape, 5), dtype=np.uint8)
            height = np.zeros(shape, dtype=np.int16)
            depth = np.zeros(shape, dtype=np.uint8)
            for window, chunk in chunks:
                if mask[window].any():
                    surface[window], height[window], depth[window] = terrain.draw_chunk(
                        chunk, terrain.worker_colors, lower[window], upper[window], mask[window])
            trim_flat_background(surface, height, depth)
            if surface[..., 3].any():
                np.savez(stage / f"{rx}_{rz}.npz", surface=surface, height=height, depth=depth)
                retained.append(view.id)
        return slug, rx, rz, retained
    finally:
        region.close()


def raster_windows(bounds, rx, rz):
    side = terrain.SIDE
    x, z = rx * side, rz * side
    west, east = max(x, bounds["x1"]), min(x + side, bounds["x2"])
    north, south = max(z, bounds["z1"]), min(z + side, bounds["z2"])
    source = np.s_[north - z:south - z, west - x:east - x]
    target = np.s_[north - bounds["z1"]:south - bounds["z1"], west - bounds["x1"]:east - bounds["x1"]]
    return source, target


def incidental_water_strips(visible, land):
    """Identify disconnected, mostly water bands left along a template's outer edge."""
    removable = np.zeros_like(visible)
    for pixels, land_pixels, marked in ((visible, land, removable), (visible.T, land.T, removable.T)):
        occupied = pixels & ~marked
        solid = land_pixels & occupied
        rows = np.flatnonzero(occupied.any(axis=1))
        bands = np.split(rows, np.flatnonzero(np.diff(rows) > 1) + 1)
        if len(bands) < 2:
            continue
        for band, neighbor in ((bands[0], bands[1]), (bands[-1], bands[-2])):
            strip = slice(band[0], band[-1] + 1)
            span = np.flatnonzero(occupied[strip].any(axis=0))
            width = span[-1] - span[0] + 1
            distance = max(neighbor[0] - band[-1], band[0] - neighbor[-1])
            count = np.count_nonzero(occupied[strip])
            dry_ratio = np.count_nonzero(solid[strip]) / count
            shape_ratio = width / len(band)
            rectangular = count >= 0.85 * width * len(band)
            narrow_water = shape_ratio >= 6 and dry_ratio <= 0.15
            rectangle_with_shore = rectangular and shape_ratio >= 8 and dry_ratio <= 0.25
            water_rectangle = rectangular and shape_ratio >= 3 and dry_ratio == 0 and distance >= 3
            if len(band) <= 48 and (water_rectangle or (distance >= 4 and (narrow_water or rectangle_with_shore))):
                marked[strip] = True
    return removable


def fit_dungeon(raster_root, dungeon, bounds, views, locations):
    """Find one padded visible envelope shared by every height of this dungeon."""
    shape = (bounds["z2"] - bounds["z1"], bounds["x2"] - bounds["x1"])
    visible = np.zeros(shape, dtype=bool)
    land = np.zeros(shape, dtype=bool)
    rasters = []
    for view in views:
        retained = locations.get((dungeon.id, view.id), set())
        for rx, rz in retained:
            path = raster_root / dungeon.id / view.id / f"{rx}_{rz}.npz"
            source, target = raster_windows(bounds, rx, rz)
            with np.load(path) as raster:
                surface = raster["surface"][source]
                drawn = surface[..., 3] != 0
                visible[target] |= drawn
                land[target] |= drawn & (surface[..., 4] != terrain.WATER)
            rasters.append((path, retained, (rx, rz), source, target))

    stray = incidental_water_strips(visible, land)
    if stray.any():
        for path, retained, coordinate, source, target in rasters:
            if not stray[target].any():
                continue
            with np.load(path) as raster:
                surface, height, depth = raster["surface"], raster["height"], raster["depth"]
            surface[source][stray[target]] = 0
            if surface[..., 3].any():
                np.savez(path, surface=surface, height=height, depth=depth)
            else:
                retained.remove(coordinate)
    visible &= ~stray
    occupied_z, occupied_x = np.nonzero(visible)
    if not occupied_x.size:
        raise ValueError(f"No visible terrain to fit for {dungeon.name}")
    x, z = bounds["x1"], bounds["z1"]
    return {"x1": x + max(0, int(occupied_x.min()) - MAP_PADDING),
            "z1": z + max(0, int(occupied_z.min()) - MAP_PADDING),
            "x2": x + min(shape[1], int(occupied_x.max()) + 1 + MAP_PADDING),
            "z2": z + min(shape[0], int(occupied_z.max()) + 1 + MAP_PADDING)}


def make_layer(root, raster_root, dungeon, bounds, view, locations):
    id = f"{dungeon.id.replace('_', '-')}-{view.id}"
    folder = root / "terrain" / id
    folder.mkdir(parents=True)
    tiles = list(terrain.save_tiles(raster_root / dungeon.id / view.id, folder, locations, bounds))
    if not tiles:
        raise ValueError(f"No visible terrain in {dungeon.name} / {view.label}")
    metadata = {"id": dungeon.id, "view": view.id, "label": view.label,
                "default": view.default, "archived": dungeon.archived}
    if view.min_y is not None:
        metadata["minY"] = view.min_y
    if view.max_y is not None:
        metadata["maxY"] = view.max_y
    return {"id": id, "name": dungeon.name, "dimension": f"minecraft:{dungeon.dimension}",
            "bounds": bounds, "tiles": tiles, "dungeon": metadata}


def review_maps(dungeons, root, maps, review):
    """Validate native placement and terrain pixels, then produce local preview sheets."""
    review.mkdir(parents=True, exist_ok=True)
    for dungeon in dungeons:
        layers = [layer for layer in maps if layer["dungeon"]["id"] == dungeon.id]
        assert sum(layer["dungeon"]["default"] for layer in layers) == 1
        assert all(layer["bounds"] == layers[0]["bounds"] for layer in layers)
        sheet = Image.new("RGB", (360 * len(layers), 388), "#111e26")
        caption = ImageDraw.Draw(sheet)
        seen = set()
        for i, layer in enumerate(layers):
            bounds = layer["bounds"]
            canvas = Image.new("RGBA", (bounds["x2"] - bounds["x1"], bounds["z2"] - bounds["z1"]))
            counted = 0
            for tile in layer["tiles"]:
                assert tile["path"] not in seen
                seen.add(tile["path"])
                assert tile["width"] == tile["x2"] - tile["x1"] and tile["height"] == tile["z2"] - tile["z1"]
                assert bounds["x1"] <= tile["x1"] < tile["x2"] <= bounds["x2"]
                assert bounds["z1"] <= tile["z1"] < tile["z2"] <= bounds["z2"]
                with Image.open(root / tile["path"]) as image:
                    image.load()
                    assert image.mode == "RGBA" and image.size == (tile["width"], tile["height"])
                    rgba = np.asarray(image)
                    transparent = rgba[..., 3] == 0
                    assert not rgba[transparent].any()
                    counted += int(np.count_nonzero(~transparent))
                    canvas.paste(image, (tile["x1"] - bounds["x1"], tile["z1"] - bounds["z1"]))
            if counted < 100:
                raise ValueError(f"Insufficient terrain in {dungeon.name} / {layer['dungeon']['label']}")
            canvas.thumbnail((344, 340), Image.Resampling.LANCZOS)
            sheet.paste(canvas, (i * 360 + (360 - canvas.width) // 2, 30 + (340 - canvas.height) // 2), canvas)
            caption.text((i * 360 + 10, 8), layer["dungeon"]["label"], fill="#f1e9d4")
            print(f"{dungeon.name} / {layer['dungeon']['label']}: {len(layer['tiles'])} tiles, "
                  f"{counted:,} visible blocks", flush=True)
        sheet.save(review / f"{dungeon.id}.png")


def create_pack(output, root, maps):
    """Write only the flat pack manifest and checked image files."""
    manifests = {
        "pack.json": {"schemaVersion": 1, "id": "dungeon-atlas", "name": "Dungeons"},
        "terrain.json": {"maps": maps},
        "features.json": {},
    }
    paths = {tile["path"] for layer in maps for tile in layer["tiles"]}
    with ZipFile(output, "w") as archive:
        for name, contents in manifests.items():
            archive.writestr(ZipInfo(name), json.dumps(contents, indent=2, ensure_ascii=False) + "\n", ZIP_DEFLATED)
        for path in sorted(paths):
            archive.writestr(ZipInfo(path), (root / path).read_bytes(), ZIP_STORED)
    with ZipFile(output) as archive:
        assert len(archive.namelist()) == len(paths) + len(manifests)
        assert set(archive.namelist()) == set(manifests) | paths and archive.testzip() is None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--worlds", type=Path, required=True, help="Native dungeon wrappers parent")
    parser.add_argument("--audit", type=Path, required=True, help="Verified native chunk audit")
    parser.add_argument("--presets", type=Path, required=True, help="Local dungeon render presets JSON")
    parser.add_argument("--client-jar", type=Path, required=True, help="Minecraft 26.3 client assets")
    parser.add_argument("--output", type=Path, required=True, help="Destination local map pack ZIP")
    parser.add_argument("--review", type=Path, required=True, help="Destination for local preview sheets")
    parser.add_argument("--workers", type=int, default=8)
    args = parser.parse_args()
    if args.workers < 1 or args.output.suffix.lower() != ".zip":
        parser.error("Use at least one worker and a .zip destination")
    try:
        dungeons = load_presets(args.presets)
    except (OSError, ValueError) as error:
        parser.error(f"Cannot read dungeon presets: {error}")
    with ZipFile(args.client_jar) as client:
        version = json.loads(client.read("version.json"))
        if version.get("id") != terrain.MINECRAFT_VERSION or version.get("world_version") != terrain.WORLD_DATA_VERSION:
            parser.error("Expected the same Minecraft 26.3 client assets used for the overworld atlas")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="dungeon-atlas-") as temporary:
        scratch = Path(temporary)
        raster = scratch / "rasters"
        jobs, plans = prepare_jobs(dungeons, args.worlds, json.loads(args.audit.read_text(encoding="utf-8")), raster)
        print(f"Rendering {len(jobs)} native regions into {sum(len(views) for _, _, views in plans)} views", flush=True)
        locations = {}
        with ProcessPoolExecutor(max_workers=min(args.workers, len(jobs)), initializer=terrain.initialize_worker,
                                 initargs=(args.client_jar, None)) as pool:
            for slug, rx, rz, retained in pool.map(draw_region, jobs):
                for view in retained:
                    locations.setdefault((slug, view), set()).add((rx, rz))
        pngs = scratch / "images"
        maps = []
        for dungeon, bounds, views in plans:
            fitted = fit_dungeon(raster, dungeon, bounds, views, locations)
            for view in views:
                maps.append(make_layer(pngs, raster, dungeon, fitted, view, locations.get((dungeon.id, view.id), set())))
        review_maps(dungeons, pngs, maps, args.review)
        packaged = scratch / args.output.name
        create_pack(packaged, pngs, maps)
        with tempfile.TemporaryDirectory(prefix=".dungeon-pack-", dir=args.output.parent) as destination:
            pending = Path(destination) / args.output.name
            shutil.copyfile(packaged, pending)
            pending.replace(args.output)
    print(f"Verified {len(maps)} maps in the local dungeon pack", flush=True)


if __name__ == "__main__":
    main()
