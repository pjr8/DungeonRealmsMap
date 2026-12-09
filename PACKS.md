# Map packs

DungeonRealms Map ships with a public mainland and Avalon pack. Install a custom pack by placing a folder or ZIP in
the client's `config/dungeonrealmsmap/packs/` directory. For a ZIP, put `pack.json` and the other files directly at its
root. Use Reload map packs in the atlas settings or press F8 in game to reload packs. Each pack ID must be unique. Keep IDs when updating
terrain or feature locations so favorites, completion, filters, and waypoints stay attached.

A pack supplies three JSON files and PNG assets.

### `pack.json`

```json
{
  "schemaVersion": 1,
  "id": "harbor",
  "name": "Harbor",
  "servers": ["play.example.com", "*.harbor.example.com", "localhost:25577"],
  "saves": ["Harbor Adventure"]
}
```

Add a server address or singleplayer level name to enable live player position and navigation in that world. A server
entry without a port matches any port and a leading wildcard matches subdomains. Singleplayer level names match
without regard to case. Recognized DungeonRealms worlds use the built-in map for live navigation. Other worlds use the first matching local
pack by filename. All loaded packs can be browsed in the atlas.

Optional terrain and features fields give alternative paths for `terrain.json` and `features.json`, respectively.

### `terrain.json`

```json
{
  "maps": [
    {
      "id": "harbor",
      "name": "Harbor Mainland",
      "dimension": "minecraft:overworld",
      "bounds": {"x1": -256, "z1": 0, "x2": 256, "z2": 512},
      "tiles": [
        {
          "path": "terrain/harbor.png",
          "x1": -256, "z1": 0, "x2": 256, "z2": 512,
          "width": 512, "height": 512
        }
      ]
    }
  ]
}
```

North is up, positive X points right, and positive Z points down. All bounds use an inclusive minimum and exclusive
maximum. Each tile gives its world rectangle and actual PNG size in pixels. The pixel size can differ from its world
size. Terrain PNGs can be up to 2048 × 2048 pixels. A layer can add a dimensions array of alias keys and several layers
can share a dimension. Empty tile arrays are useful for feature-only layers.

The local dungeon atlas uses the pack ID `dungeon-atlas`. Add a `dungeon` object to each terrain layer with the
template `id`, a distinct `view` ID, and a display `label`. Set `default` on exactly one view per template. All views
of a template share its name, dimension, and X/Z bounds. Optional `minY` and `maxY` select that view automatically
for player elevations in the inclusive-minimum, exclusive-maximum range. Specify both limits and keep the ranges
disjoint. An `archived` template appears in the picker and is available for browsing. See [Terrain export](tools/TERRAIN.md).

### `features.json`

```json
{
  "categories": [
    {"id": "town", "name": "Towns", "icon": "town", "color": "#F0B771"},
    {"id": "trail", "name": "Trails", "minZoom": 0.2, "minimap": false}
  ],
  "icons": [
    {"id": "town", "glyph": "T", "path": "icons/town.png", "width": 14, "height": 14,
     "anchorX": 0.5, "anchorY": 1}
  ],
  "points": [
    {"mapId": "harbor", "id": "west-port", "name": "West Port", "category": "town",
     "x": 42, "y": 68, "z": 150, "description": "Harbor market", "action": "setWaypoint",
     "labelStyle": "settlement"}
  ],
  "regions": [
    {"mapId": "harbor", "id": "port-district", "name": "Port District", "category": "town",
     "vertices": [{"x": 30, "z": 130}, {"x": 70, "z": 130}, {"x": 70, "z": 180}],
     "action": "openDetails"}
  ],
  "routes": [
    {"mapId": "harbor", "id": "port-trail", "name": "Port Trail", "category": "trail",
     "vertices": [{"x": 0, "z": 48}, {"x": 42, "z": 150}], "action": "highlightRoute"}
  ],
  "labels": [
    {"mapId": "harbor", "id": "salt-coast", "name": "Salt Coast", "x": 112, "z": 120,
     "style": "region"}
  ]
}
```

Categories can set fullscreen, minimap, and `defaultEnabled`. They default to true. `minZoom` is measured in GUI pixels per
world block and defaults to zero. Colors can use #RRGGBB or #AARRGGBB. Features inherit their category's icon, and
regions and routes inherit the category color unless they supply their own.

An icon may use a glyph, a PNG, or both. PNGs can be up to 512 × 512 pixels. The display width and height default to 14
GUI pixels, and the anchor defaults to the icon's center. Anchor values range from zero at the left or top to one at
the right or bottom. Omit path for a glyph-only icon.

A feature's `mapId` defaults to the first terrain layer. Feature IDs must be unique within each layer. Regions require
three distinct vertices and routes require two. Regions can include x, y and z as an optional navigation anchor.
Actions include setWaypoint, openDetails, toggleCompleted, toggleFavorite, and highlightRoute. Points default to
setWaypoint, regions to openDetails, and routes to highlightRoute.

Points may include `gear` and `otherLoot` arrays for the loot inspector. Each gear entry contains `name`, `slot`,
`tier`, `icon`, and `stats`. Use `head`, `chest`, `legs`, `feet`, `hand`, or `offhand` for the slot and a tier from 1 to 5.
The icon is a registered item ID such as `minecraft:copper_leggings`. Stat lines are displayed in order. Use `Label: value`
for an individual stat. `otherLoot` is a list of display names for the remaining drops. Packs without these fields keep
their existing descriptions.

Points can use labelStyle settlement for a gold place name or landmark for a light place name. Optional labels supply
geographic captions at world X and Z. They appear at wider atlas zooms. Style defaults to region, which uses uppercase
text.

Asset paths are relative to the pack root and use forward slashes. Pack, map, feature, category, and icon IDs use
lowercase letters, digits, underscores, periods, or hyphens and start with a letter or digit.
