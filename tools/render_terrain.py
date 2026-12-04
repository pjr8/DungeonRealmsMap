#!/usr/bin/env python3
"""Render the public DungeonRealms world into north-up Minecraft-aligned map tiles.

Run in the DungeonRealms Overviewer image for its Anvil reader, NumPy and Pillow.
Inputs are the stopped native world and source receipt, the public atlas coverage
policy and crop receipts, its Avalon height raster, and the vanilla client jar.
"""

import argparse
from concurrent.futures import ProcessPoolExecutor
from functools import lru_cache
import hashlib
import io
import json
from pathlib import Path
import tempfile
from zipfile import ZipFile

import numpy as np
from overviewer_core import nbt
from PIL import Image


SIDE = 512
MINECRAFT_VERSION = "26.3"
WORLD_DATA_VERSION = 5023
CHUNK_SIDE = 16
CHUNK_CELLS = (CHUNK_SIDE,) * 3
CHUNK_Z, CHUNK_X = np.indices(CHUNK_CELLS[1:])
BIOME_Z, BIOME_X = CHUNK_Z // 4, CHUNK_X // 4
SECTION_Y = np.arange(CHUNK_SIDE)[:, None, None]
RELIEF_RADIUS = 12
MAX_WATER_DEPTH = 36
GROUND, WATER, TURF, ROAD, CANOPY, SNOW, ICE, LAVA = range(8)
PLAINS_GRASS = (91, 138, 66)
EMPTY = frozenset({
    "air", "cave_air", "void_air", "barrier", "structure_void", "structure_block", "light", "jigsaw",
    "tripwire", "tripwire_hook", "vine", "fire", "soul_fire", "end_rod", "cobweb", "ladder", "moving_piston",
    "short_grass", "tall_grass", "fern", "large_fern", "dead_bush", "hanging_roots", "glow_lichen", "sculk_vein",
    "kelp", "kelp_plant", "seagrass", "tall_seagrass", "bubble_column", "lily_pad",
})
BLOCK_PALETTE = {
    "water": (28, 80, 130, WATER), "lava": (229, 102, 41, LAVA),
    "grass_block": (*PLAINS_GRASS, TURF), "moss_block": (86, 121, 52, GROUND),
    "moss_carpet": (88, 126, 55, GROUND), "podzol": (121, 104, 63, ROAD),
    "dirt": (156, 113, 72, ROAD), "coarse_dirt": (158, 115, 73, ROAD),
    "dirt_path": (181, 139, 82, ROAD), "rooted_dirt": (163, 126, 89, ROAD),
    "gravel": (164, 143, 123, ROAD), "packed_mud": (158, 116, 77, ROAD),
    "mud": (104, 81, 66, GROUND), "farmland": (126, 81, 50, GROUND),
    "sand": (215, 188, 135, GROUND), "red_sand": (189, 120, 66, GROUND),
    "stone": (104, 109, 118, GROUND), "andesite": (120, 124, 126, GROUND),
    "cobblestone": (121, 115, 108, GROUND), "smooth_stone": (165, 160, 151, ROAD),
    "stone_bricks": (132, 128, 121, ROAD), "mossy_stone_bricks": (110, 114, 94, ROAD),
    "tuff": (100, 107, 100, GROUND), "deepslate": (79, 83, 96, GROUND),
    "snow": (224, 233, 240, SNOW), "snow_block": (219, 233, 242, SNOW),
    "powder_snow": (207, 225, 238, SNOW), "ice": (94, 158, 200, ICE),
    "packed_ice": (120, 174, 211, ICE), "blue_ice": (101, 160, 216, ICE),
    "oak_leaves": (61, 109, 50, CANOPY), "birch_leaves": (99, 135, 56, CANOPY),
    "dark_oak_leaves": (43, 88, 44, CANOPY), "spruce_leaves": (38, 91, 70, CANOPY),
    "jungle_leaves": (52, 117, 43, CANOPY), "acacia_leaves": (100, 122, 44, CANOPY),
    "mangrove_leaves": (40, 101, 64, CANOPY), "cherry_leaves": (214, 133, 158, CANOPY),
    "pale_oak_leaves": (127, 141, 128, CANOPY), "azalea_leaves": (74, 113, 51, CANOPY),
    "flowering_azalea_leaves": (107, 129, 65, CANOPY),
}
GRASS_BIOMES = {
    "badlands": (124, 132, 67), "beach": (107, 140, 75), "birch_forest": (101, 143, 67),
    "dark_forest": (67, 120, 60), "desert": (130, 136, 68), "forest": (79, 135, 64),
    "jungle": (81, 139, 56), "river": (78, 137, 72), "swamp": (85, 119, 53),
    "taiga": (75, 123, 82), "windswept_hills": (81, 130, 83),
}
ASSETS = "assets/minecraft/"


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def sha256_file(path):
    with path.open("rb") as handle:
        return hashlib.file_digest(handle, "sha256").hexdigest()


def policy_hash(policy):
    return hashlib.sha256(json.dumps(policy, sort_keys=True).encode()).hexdigest()


class BlockColors:
    """Get representative top-face colors from the vanilla client models and textures."""

    def __init__(self, client_jar):
        self.jar = ZipFile(client_jar)
        self.files = set(self.jar.namelist())

    def asset_json(self, path):
        if path in self.files:
            with self.jar.open(path) as handle:
                return json.load(handle)
        return {}

    @lru_cache(maxsize=2048)
    def model_textures(self, model):
        data = self.asset_json(ASSETS + "models/" + model.removeprefix("minecraft:") + ".json")
        parent = data.get("parent")
        base = self.model_textures(parent) if parent else {}
        textures = {key: value.get("sprite", "") if isinstance(value, dict) else value
                    for key, value in data.get("textures", {}).items()}
        return {**base, **textures}

    @lru_cache(maxsize=2048)
    def texture_color(self, texture):
        path = ASSETS + "textures/" + texture.removeprefix("minecraft:") + ".png"
        if path not in self.files:
            return None
        with Image.open(io.BytesIO(self.jar.read(path))) as image:
            rgba = np.asarray(image.convert("RGBA"))
        if rgba.shape[0] > rgba.shape[1]:
            rgba = rgba[:rgba.shape[1]]
        rgb = rgba[:, :, :3][rgba[:, :, 3] >= 128]
        if not len(rgb):
            return None
        return rgb.mean(axis=0).round().astype(np.uint16)

    @lru_cache(maxsize=2048)
    def block_color(self, identifier):
        block = identifier.removeprefix("minecraft:")
        if (block in EMPTY or block == "redstone_wire"
                or block.endswith(("_torch", "_wall_sign", "_sign", "_banner", "_button"))):
            return 0, 0, 0, 0, GROUND
        if block in BLOCK_PALETTE:
            red, green, blue, material = BLOCK_PALETTE[block]
            return red, green, blue, 255, material
        state = self.asset_json(ASSETS + "blockstates/" + block + ".json")
        variants = state.get("variants", {})
        selected = next(iter(variants.values()), {"model": "block/" + block})
        if isinstance(selected, list):
            selected = selected[0]
        textures = self.model_textures(selected["model"])
        color = None
        for name in ("top", "end", "up", "all", "texture", "side", "cross", "particle"):
            texture = textures.get(name, "")
            aliases = set()
            while texture.startswith("#") and texture not in aliases:
                aliases.add(texture)
                texture = textures.get(texture[1:], "")
            if texture and not texture.startswith("#") and (color := self.texture_color(texture)) is not None:
                break
        if color is None:
            color = self.texture_color("block/" + block)
        if color is None:
            color = self.texture_color("block/" + block.removesuffix("_stairs").removesuffix("_slab"))
        if color is None:
            return 139, 132, 121, 255, GROUND
        if block.endswith(("_glass", "_glass_pane")) or block in {"glass", "glass_pane"}:
            color = (color + np.array([89, 112, 124])) // 2
        luminance = np.dot(color, (0.30, 0.59, 0.11))
        graded = (color - luminance) * 1.12 + 0.95 * luminance + np.array([5, 3, 3])
        red, green, blue = np.clip(graded, 0, 255).round().astype(np.uint8)
        return red, green, blue, 255, GROUND

    @lru_cache(maxsize=1024)
    def palette(self, names):
        return np.array([self.block_color(name) for name in names], dtype=np.uint8)


def state_name(entry):
    """Read compound, string and wrapped-string palettes from native Anvil saves."""
    if isinstance(entry, str):
        return entry
    return entry.get("id", entry.get("Name", entry.get("")))


def unpack_indices(words, bits, count):
    """Decode the padded storage shared by block states and biomes in native 26.3 saves."""
    per_word = 64 // bits
    values = np.asarray(words, dtype=np.int64).view(np.uint64)
    shifts = np.arange(0, per_word * bits, bits, dtype=np.uint64)
    if len(values) * per_word < count:
        raise ValueError("Invalid padded Anvil palette data")
    return (values[:, None] >> shifts).ravel()[:count] & ((1 << bits) - 1)


def colorize_section(states, colors):
    """Resolve RGBA and material class for each block in a chunk section."""
    palette = states.get("palette", ())
    if not palette:
        return None
    names = tuple(state_name(entry) for entry in palette)
    if not all(isinstance(name, str) for name in names):
        raise ValueError("Invalid Anvil palette")
    swatches = (colors.palette(names) if len(names) <= 256
                else np.array([colors.block_color(name) for name in names], dtype=np.uint8))
    if not swatches[:, 3].any():
        return None
    if len(palette) == 1:
        return np.broadcast_to(swatches[0], (*CHUNK_CELLS, 5))
    bits = max(4, (len(palette) - 1).bit_length())
    indices = unpack_indices(states["data"], bits, CHUNK_SIDE ** 3).reshape(CHUNK_CELLS)
    return swatches[indices]


def tint_grass(swatches, top, biomes, visible):
    """Tint grass using the biome at the chosen block, leaving authored surfaces intact."""
    grass = visible & (swatches[..., 4] == TURF)
    palette = biomes.get("palette", ())
    if not grass.any() or not palette:
        return
    colors = np.array([GRASS_BIOMES.get(state_name(entry).removeprefix("minecraft:"), PLAINS_GRASS)
                       for entry in palette], dtype=np.uint8)
    if len(palette) == 1:
        swatches[grass, :3] = colors[0]
        return
    cells = unpack_indices(biomes["data"], (len(palette) - 1).bit_length(), 64).reshape(4, 4, 4)
    swatches[grass, :3] = colors[cells[top // 4, BIOME_Z, BIOME_X][grass]]


def draw_chunk(chunk, colors, lower, upper, keep):
    """Resolve the visible block and sample underwater ground within the same height windows."""
    surface = np.zeros((*keep.shape, 5), dtype=np.uint8)
    height = np.zeros(keep.shape, dtype=np.int16)
    depth = np.zeros(keep.shape, dtype=np.uint8)
    wet = np.zeros_like(keep)
    unresolved = keep.copy()
    for section in sorted(chunk.get("sections", ()), key=lambda item: -item["Y"]):
        bottom_y = section["Y"] * CHUNK_SIDE
        top_y = bottom_y + CHUNK_SIDE - 1
        if not ((unresolved | wet) & (bottom_y <= upper) & (top_y >= lower)).any():
            continue
        blocks = colorize_section(section.get("block_states", {}), colors)
        if blocks is None:
            continue
        y = bottom_y + SECTION_Y
        valid_levels = (blocks[..., 3] > 0) & (y >= lower) & (y <= upper)
        if unresolved.any():
            valid = valid_levels & unresolved
            visible = valid.any(axis=0)
            if visible.any():
                top = CHUNK_SIDE - 1 - valid[::-1].argmax(axis=0)
                selected = blocks[top, CHUNK_Z, CHUNK_X]
                tint_grass(selected, top, section.get("biomes", {}), visible)
                surface[visible] = selected[visible]
                height[visible] = (top + bottom_y)[visible]
                unresolved &= ~visible
                wet |= visible & (selected[..., 4] == WATER)
        if wet.any():
            bed = valid_levels & wet & (y < height) & (blocks[..., 4] != WATER)
            found = bed.any(axis=0)
            if found.any():
                floor = top_y - bed[::-1].argmax(axis=0)
                depth[found] = np.minimum(MAX_WATER_DEPTH, height[found] - floor[found])
            wet &= ~found & (height - bottom_y < MAX_WATER_DEPTH)
        if not (unresolved | wet).any():
            break
    depth[(surface[..., 4] == WATER) & (depth == 0)] = MAX_WATER_DEPTH
    return surface, height, depth


def coordinates(coverage):
    areas = coverage["areas"]
    blocks = {"x1": min(area["minX"] for area in areas), "x2": max(area["maxX"] for area in areas) + 1,
              "z1": min(area["minZ"] for area in areas), "z2": max(area["maxZ"] for area in areas) + 1}
    regions = {(rx, rz) for area in areas for rx in range(area["minX"] // SIDE, area["maxX"] // SIDE + 1)
               for rz in range(area["minZ"] // SIDE, area["maxZ"] // SIDE + 1)}
    return blocks, sorted(regions)


def covered_columns(x, z, areas):
    keep = np.zeros((SIDE, SIDE), dtype=bool)
    for area in areas:
        west, east = max(x, area["minX"]), min(x + SIDE, area["maxX"] + 1)
        north, south = max(z, area["minZ"]), min(z + SIDE, area["maxZ"] + 1)
        if west < east and north < south:
            keep[north - z:south - z, west - x:east - x] = True
    return keep


def load_cutaway(cutaway):
    with np.load(cutaway) as data:
        x0, z0 = int(data["x0"]), int(data["z0"])
        floor, roof = data["lower"], data["upper"]
    if floor.shape != roof.shape or floor.ndim != 2:
        raise ValueError("Invalid Avalon floor and ceiling rasters")
    return x0, z0, floor, roof


def cutaway_limits(x, z, lower, upper, keep, cutaway):
    x0, z0, floor, roof = cutaway
    x1, z1 = x0 + floor.shape[1], z0 + floor.shape[0]
    left, right, north, south = max(x, x0), min(x + SIDE, x1), max(z, z0), min(z + SIDE, z1)
    if left >= right or north >= south:
        raise ValueError("The Avalon height raster does not cover the complete policy area")
    view = np.s_[north - z:south - z, left - x:right - x]
    heights = np.s_[north - z0:south - z0, left - x0:right - x0]
    if keep.sum() != keep[view].sum():
        raise ValueError("The Avalon height raster does not cover the complete policy area")
    lower[view] = np.maximum(lower[view], floor[heights])
    upper[view] = np.minimum(upper[view], roof[heights])


def initialize_worker(client, cutaway):
    """Open read-only inputs once in each tile worker."""
    global worker_colors, worker_cutaway
    worker_colors = BlockColors(client)
    worker_cutaway = cutaway


def draw_region(job):
    region_path, stage, coverage, rx, rz = job
    x, z = rx * SIDE, rz * SIDE
    surface = np.zeros((SIDE, SIDE, 5), dtype=np.uint8)
    height = np.zeros((SIDE, SIDE), dtype=np.int16)
    depth = np.zeros((SIDE, SIDE), dtype=np.uint8)
    keep = covered_columns(x, z, coverage["areas"])
    lower = np.full((SIDE, SIDE), coverage["minY"], dtype=np.int16)
    upper = np.full((SIDE, SIDE), coverage["maxY"], dtype=np.int16)
    if worker_cutaway is not None:
        cutaway_limits(x, z, lower, upper, keep, worker_cutaway)
        keep &= lower <= upper
    chunk_count = SIDE // CHUNK_SIDE
    has_terrain = keep.reshape(chunk_count, CHUNK_SIDE, chunk_count, CHUNK_SIDE).any(axis=(1, 3))
    region = nbt.load_region(str(region_path))
    try:
        for cx, cz in region.get_chunks():
            if not has_terrain[cz, cx]:
                continue
            view = np.s_[cz * CHUNK_SIDE:(cz + 1) * CHUNK_SIDE, cx * CHUNK_SIDE:(cx + 1) * CHUNK_SIDE]
            try:
                chunk = region.load_chunk(cx, cz)[1]
                surface[view], height[view], depth[view] = draw_chunk(
                    chunk, worker_colors, lower[view], upper[view], keep[view])
            except Exception as error:
                raise ValueError(f"Invalid chunk ({rx * 32 + cx}, {rz * 32 + cz}) in {region_path.name}") from error
    finally:
        region.close()
    if not surface[..., 3].any():
        return None
    np.savez(stage / f"{rx}_{rz}.npz", surface=surface, height=height, depth=depth)
    return rx, rz


def relief_context(rx, rz, raster):
    """Fill a halo with the same sample pixels used by the adjacent output tiles."""
    radius = RELIEF_RADIUS
    padded_shape = (SIDE + 2 * radius, SIDE + 2 * radius)
    elevation = np.zeros(padded_shape, dtype=np.float32)
    material = np.full(padded_shape, 255, dtype=np.uint8)
    spans = ((slice(-radius, None), slice(0, radius)), (slice(None), slice(radius, radius + SIDE)),
             (slice(0, radius), slice(radius + SIDE, None)))
    # Centered slopes and banks use the four edges. Northwest light also uses that corner.
    for dx, dz in ((0, 0), (-1, 0), (1, 0), (0, -1), (0, 1), (-1, -1)):
        tile = raster(rx + dx, rz + dz)
        if tile is None:
            continue
        source_x, target_x = spans[dx + 1]
        source_z, target_z = spans[dz + 1]
        surface, heights, _ = tile
        source = np.s_[source_z, source_x]
        target = np.s_[target_z, target_x]
        elevation[target] = heights[source]
        material[target] = np.where(surface[source][..., 3] > 0, surface[source][..., 4], 255)
    return elevation, material


def illuminate(surface, depth, elevation, material):
    """Draw blue-green bathymetry and hillshade from the actual bed and surface elevations."""
    radius = RELIEF_RADIUS

    def sample(field, dx=0, dz=0):
        return field[radius + dz:radius + dz + SIDE, radius + dx:radius + dx + SIDE]

    height = sample(elevation)
    kind = surface[..., 4]
    water = (kind == WATER) & (surface[..., 3] > 0)

    def adjacent_height(dx, dz):
        return np.where(sample(material, dx, dz) != 255, sample(elevation, dx, dz), height)

    def sunlight(distance):
        dx = (adjacent_height(distance, 0) - adjacent_height(-distance, 0)) / (2 * distance)
        dz = (adjacent_height(0, distance) - adjacent_height(0, -distance)) / (2 * distance)
        inverse_normal = 1 / np.sqrt(1 + dx * dx + dz * dz)
        return (0.35 * dx + 0.47 * dz) * inverse_normal - 0.14 * (1 - inverse_normal)

    # The broader slope keeps mountain faces readable when a few hundred blocks share a viewport.
    relief = 0.52 * sunlight(1) + 0.44 * sunlight(4)
    shadow = np.zeros_like(height)
    for step in (2, 4, 8, RELIEF_RADIUS):
        northwest = np.maximum(adjacent_height(-step, -step), adjacent_height(-step // 2, -step))
        rise_above_light = northwest - height - step * 0.86
        shadow = np.maximum(shadow, np.clip(rise_above_light / (step + 3), 0, 1))
    relief = relief - 0.21 * shadow
    relief *= np.where(kind == ROAD, 0.70, 1.0)
    relief *= np.where(kind == LAVA, 0.28, 1.0)
    shade = 1 + np.clip(relief, -0.44, 0.28)
    rgb = surface[..., :3].astype(np.float32) * shade[..., None]
    rgb += np.clip(-relief, 0, 0.44)[..., None] * np.array([-4.0, 1.0, 25.0], dtype=np.float32)
    rgb += np.clip(relief, 0, 0.28)[..., None] * np.array([17.0, 8.0, -3.0], dtype=np.float32)

    if water.any():
        # Bathymetry is limited to the publicly exposed column. Ridge slopes do not shade flat water.
        water_depth = depth[water]
        bathymetry = [(73, 158, 166), (52, 130, 162), (36, 98, 154), (26, 75, 139), (24, 62, 113)]
        blue = np.column_stack([np.interp(water_depth, (1, 4, 9, 18, MAX_WATER_DEPTH), channel)
                                for channel in zip(*bathymetry)])
        bank = np.zeros_like(water)
        for dx, dz in ((0, -1), (-1, 0), (0, 1), (1, 0)):
            adjacent = sample(material, dx, dz)
            bank |= (adjacent != WATER) & (adjacent != 255)
        bank_color = np.array([115, 185, 172])
        shore = bank[water]
        blue[shore] = blue[shore] * 0.80 + bank_color * 0.20
        rgb[water] = blue

    shaded = surface[..., :4].copy()
    shaded[..., :3] = np.where(surface[..., 3, None] > 0, np.clip(rgb, 0, 255), 0).round().astype(np.uint8)
    return shaded


def save_tiles(stage, map_root, retained, bounds):
    """Shade relief with seam-free shared edges, and write coordinate-aligned PNGs."""
    @lru_cache(maxsize=16)
    def raster(rx, rz):
        if (rx, rz) in retained:
            with np.load(stage / f"{rx}_{rz}.npz") as data:
                return data["surface"], data["height"], data["depth"]
        return None

    for rx, rz in sorted(retained):
        surface, _, depth = raster(rx, rz)
        final = illuminate(surface, depth, *relief_context(rx, rz, raster))
        filename = f"{rx}_{rz}.png"
        x, z = rx * SIDE, rz * SIDE
        west, east = max(x, bounds["x1"]), min(x + SIDE, bounds["x2"])
        north, south = max(z, bounds["z1"]), min(z + SIDE, bounds["z2"])
        window = final[north - z:south - z, west - x:east - x]
        Image.fromarray(window, "RGBA").save(map_root / filename, compress_level=6)
        yield {"path": f"terrain/{map_root.name}/{filename}", "x1": west, "z1": north,
               "x2": east, "z2": south, "width": east - west, "height": south - north}


def render_map(map_id, name, cover, cutaway, regions, client, root, workers):
    map_root = root / "terrain" / map_id
    map_root.mkdir(parents=True)
    bounds, locations = coordinates(cover)
    with tempfile.TemporaryDirectory(prefix=f"{map_id}-") as temporary:
        stage = Path(temporary)
        jobs = []
        for rx, rz in locations:
            file = regions / f"r.{rx}.{rz}.mca"
            if file.is_file():
                jobs.append((file, stage, cover, rx, rz))
        if not jobs:
            raise ValueError(f"No Anvil region files in the public coverage for {name}")
        height_raster = load_cutaway(cutaway) if cutaway is not None else None
        with ProcessPoolExecutor(max_workers=min(workers, len(jobs)), initializer=initialize_worker,
                                 initargs=(client, height_raster)) as pool:
            retained = {location for location in pool.map(draw_region, jobs) if location is not None}
        if not retained:
            raise ValueError(f"No visible terrain in the public coverage for {name}")
        tiles = list(save_tiles(stage, map_root, retained, bounds))
    print(f"{name}: {len(tiles)} terrain tiles", flush=True)
    return {"id": map_id, "name": name, "dimension": "minecraft:overworld", "bounds": bounds, "tiles": tiles}


def validate_snapshot(args, source):
    """Check that the native region directory and client assets match the declared snapshot."""
    world = args.world_source.resolve().parent / "world"
    regions = (world / "dimensions/minecraft/overworld/region").resolve()
    if args.regions.resolve() != regions or not regions.is_dir():
        raise ValueError("The region directory must belong to the prepared world in --world-source")
    info = source["worldInfo"]
    if info["version"]["Name"] != MINECRAFT_VERSION or info["dataVersion"] != WORLD_DATA_VERSION:
        raise ValueError(f"Expected a prepared native Minecraft {MINECRAFT_VERSION} snapshot")
    with ZipFile(args.client_jar) as client, client.open("version.json") as receipt:
        version = json.load(receipt)
    if version.get("id") != MINECRAFT_VERSION or version.get("world_version") != WORLD_DATA_VERSION:
        raise ValueError(f"Expected vanilla Minecraft {MINECRAFT_VERSION} client assets")
    return world


def validate_player_crop(receipt, coverage):
    if receipt.get("playerCrop") is not True or receipt.get("terrainPolicySha256") != policy_hash(coverage):
        raise ValueError("Coverage must match the validated player Overviewer atlas crop")


def public_layer(layer):
    """Keep the fields that the renderer reads from a previously generated terrain manifest."""
    tile_fields = ("path", "x1", "z1", "x2", "z2", "width", "height")
    return {
        "id": layer["id"], "name": layer["name"], "dimension": layer["dimension"],
        "bounds": {key: layer["bounds"][key] for key in ("x1", "x2", "z1", "z2")},
        "tiles": [{key: tile[key] for key in tile_fields} for tile in layer["tiles"]],
    }


def refresh_avalon(args, policy, world):
    """Rerender Avalon from a verified native snapshot within the bundled public coverage."""
    from avalon_interior import prepare

    coverage = policy["avalon"]["terrain"]
    validate_player_crop(read_json(args.avalon_receipt), coverage)
    manifest = read_json(args.base_manifest)
    mainland = public_layer(next(layer for layer in manifest["maps"] if layer["id"] == "mainland"))

    output = args.output.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    if output.exists():
        raise ValueError("Use a fresh terrain output directory")
    with tempfile.TemporaryDirectory(prefix=".avalon-refresh-", dir=output.parent) as temporary:
        scratch = Path(temporary)
        stage = scratch / "complete"
        heights = scratch / "avalon-heights.npz"
        prepare(world, args.avalon_regions, args.player_policy, heights, args.workers)
        avalon = render_map("avalon", "Avalon", coverage, heights, args.regions, args.client_jar, stage, args.workers)
        (stage / "terrain.json").write_text(json.dumps({"maps": [mainland, avalon]}, indent=2) + "\n",
                                            encoding="utf-8")
        stage.rename(output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--regions", required=True, type=Path)
    parser.add_argument("--world-source", required=True, type=Path)
    parser.add_argument("--atlas-release", type=Path)
    parser.add_argument("--mainland-receipt", type=Path)
    parser.add_argument("--avalon-receipt", required=True, type=Path, help="Local receipt for the approved Avalon crop")
    parser.add_argument("--avalon-heights", type=Path)
    parser.add_argument("--base-manifest", type=Path, help="Bundled terrain.json for an Avalon-only refresh")
    parser.add_argument("--avalon-regions", type=Path, help="DR-Plugins regions pinned to the verified Avalon world")
    parser.add_argument("--player-policy", required=True, type=Path)
    parser.add_argument("--client-jar", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path, help="New directory for terrain.json and terrain PNGs")
    parser.add_argument("--workers", type=int, default=6)
    args = parser.parse_args()

    if args.workers < 1:
        parser.error("--workers must be positive")
    avalon_only = args.base_manifest is not None or args.avalon_regions is not None
    release_inputs = (args.atlas_release, args.mainland_receipt, args.avalon_heights)
    if avalon_only:
        if not args.base_manifest or not args.avalon_regions:
            parser.error("Avalon-only refresh requires both --base-manifest and --avalon-regions")
        if any(release_inputs):
            parser.error("Use either the full release inputs or the Avalon-only inputs")
    elif not all(release_inputs):
        parser.error("Full export requires --atlas-release, --mainland-receipt and --avalon-heights")
    source, policy = read_json(args.world_source), read_json(args.player_policy)
    world = validate_snapshot(args, source)
    if avalon_only:
        refresh_avalon(args, policy, world)
        return
    release = read_json(args.atlas_release)
    mainland, avalon = read_json(args.mainland_receipt), read_json(args.avalon_receipt)
    if any(source["worldSha256"] != record["worldSha256"] for record in (release, mainland, avalon)):
        raise ValueError("The source world and public Overviewer atlas refer to different snapshots")
    validate_player_crop(mainland, policy["terrain"])
    validate_player_crop(avalon, policy["avalon"]["terrain"])
    avalon_hash = sha256_file(args.avalon_heights)
    if avalon.get("avalonHeightsSha256") != avalon_hash:
        raise ValueError("Avalon cutaway heights must match the player Overviewer atlas")

    output = args.output.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    if output.exists():
        raise ValueError("Use a fresh terrain output directory")
    with tempfile.TemporaryDirectory(prefix=".map-render-", dir=output.parent) as temporary:
        stage = Path(temporary) / "complete"
        maps = [render_map(map_id, name, coverage, cutaway, args.regions, args.client_jar, stage, args.workers)
                for map_id, name, coverage, cutaway in (
                    ("mainland", "Andalucia", policy["terrain"], None),
                    ("avalon", "Avalon", policy["avalon"]["terrain"], args.avalon_heights))]
        (stage / "terrain.json").write_text(json.dumps({"maps": maps}, indent=2) + "\n", encoding="utf-8")
        stage.rename(output)


if __name__ == "__main__":
    main()
