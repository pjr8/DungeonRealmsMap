# Terrain export

DungeonRealms Map uses north-up terrain rendered from Minecraft 26.3 world snapshots. Each export uses the approved player atlas coverage. Keep the input snapshot and verification receipts in local storage. The distributable manifest contains map names, dimensions, tile paths, and world bounds.

## Full export from a player atlas release

Use an image with Overviewer's Anvil reader, NumPy and Pillow. Set these shell variables to the local image name and absolute input paths.

| Variable | Input |
| --- | --- |
| `RENDERER_IMAGE` | Overviewer renderer image |
| `MOD` | Mod project directory |
| `WORLD` | Prepared snapshot directory with `source.json` and `world/dimensions/minecraft/overworld/region` |
| `RELEASE_RECEIPT` | Player atlas release receipt |
| `MAINLAND_RECEIPT` | Approved mainland crop receipt |
| `AVALON_RECEIPT` | Approved Avalon crop receipt |
| `AVALON_HEIGHTS` | Height raster identified by the Avalon crop receipt |
| `POLICY` | Approved player terrain policy JSON |
| `CLIENT_JAR` | Vanilla Minecraft 26.3 client JAR |

```sh
docker run --rm --network none --user "$(id -u):$(id -g)" \
  --entrypoint python -e PYTHONPATH=/opt/overviewer \
  -v "$MOD:/mod" -v "$WORLD:/input:ro" \
  -v "$RELEASE_RECEIPT:/release.json:ro" -v "$MAINLAND_RECEIPT:/mainland.json:ro" \
  -v "$AVALON_RECEIPT:/avalon.json:ro" -v "$AVALON_HEIGHTS:/heights.npz:ro" \
  -v "$POLICY:/policy.json:ro" -v "$CLIENT_JAR:/client.jar:ro" \
  "$RENDERER_IMAGE" /mod/tools/render_terrain.py \
  --regions /input/world/dimensions/minecraft/overworld/region \
  --world-source /input/source.json --atlas-release /release.json \
  --mainland-receipt /mainland.json --avalon-receipt /avalon.json \
  --avalon-heights /heights.npz --player-policy /policy.json \
  --client-jar /client.jar --output /mod/build/rendered-terrain
```

The exporter checks that the world, player release and crop receipts describe the same snapshot. It verifies the policy footprints and Avalon height raster against the crop receipts. After checking the output, replace `terrain.json` and the `terrain/` directory together in `src/main/resources/assets/dungeonrealmsmap/map`. Use a fresh output directory each time.

## Refresh Avalon on a newer production snapshot

Set `WORLD` to the prepared snapshot directory. Set `REGIONS` to its pinned region definitions and `ATLAS_SCRIPTS` to the local atlas helper directory containing `avalon_interior.py`. Keep `AVALON_RECEIPT` and `POLICY` paired with the approved public crop. The exporter recomputes the cutaway against the current snapshot and verifies that it uses the approved coverage.

```sh
docker run --rm --network none --user "$(id -u):$(id -g)" \
  --entrypoint python -e PYTHONPATH=/opt/overviewer:/atlas-tools \
  -v "$MOD:/mod" -v "$WORLD:/input:ro" -v "$REGIONS:/regions:ro" \
  -v "$ATLAS_SCRIPTS:/atlas-tools:ro" -v "$POLICY:/policy.json:ro" \
  -v "$AVALON_RECEIPT:/avalon.json:ro" -v "$CLIENT_JAR:/client.jar:ro" \
  "$RENDERER_IMAGE" /mod/tools/render_terrain.py \
  --regions /input/world/dimensions/minecraft/overworld/region \
  --world-source /input/source.json --player-policy /policy.json \
  --base-manifest /mod/src/main/resources/assets/dungeonrealmsmap/map/terrain.json \
  --avalon-regions /regions --avalon-receipt /avalon.json \
  --client-jar /client.jar --output /mod/build/rendered-avalon
```

After checking the output, apply the output `terrain.json` and replace the bundled `terrain/avalon/` tiles. Keep the bundled Andalucia tiles with their entries in the output manifest.

## Export behavior

Both modes check the prepared world directory and the Minecraft version in the client asset JAR. Keep the native snapshot stopped while exporting. Set the parallelism with `--workers`. Each worker opens the client JAR once and keeps bounded block color and palette caches.

One pixel represents one Minecraft block. Increasing X moves right and increasing Z moves down. Each tile starts at its inclusive `x1`, `z1` coordinates and ends immediately before `x2`, `z2`. Transparent pixels mark areas outside the public coverage or missing terrain.

Terrain export reads block states and biome palettes within the approved crop and height window. Shading uses nearby heights, with a northwest light direction and shared samples at tile edges. Water colors follow depth within the allowed height range. A separate player atlas importer supplies markers.
