# Changelog

## 1.2

### Atlas and search

- Keep moving with the fullscreen atlas open. The map follows your character while you move. Pan or browse to pause following, then press **F** or use **Locate player** to resume. Search and waypoint editing reserve movement keys for typing.
- Nearby map icons spread apart so each stays clickable. Short connectors lead back to the exact locations. Marker and label rendering stays readable while panning, zooming, and changing GUI scale.
- Added dedicated markers for banks, repair anvils, Dungeoneers, and service NPCs. Searches for banks, repair anvils, and merchants put the closest relevant services first in your current world.
- Verified the service pins against the current world and corrected the bank and anvil approaches in Tripoli.
- Territory details now show the estimated average monster level for the tier.

### Navigation and sharing

- **World path** draws a route through loaded terrain and updates as you travel. It accounts for player and mount clearance, can guide toward destinations beyond loaded chunks, and offers color, opacity, and width controls.
- Middle-click the map to track a temporary waypoint. Middle-click it again or press **Backspace** to return to the previous saved destination. You can save a temporary pin as a regular waypoint.
- The **Last death** waypoint records your most recent death location. Track it from **Pins** or select it on the map.
- Copied coordinates include the point name, map, and territory when available. Paste them into atlas search to reopen the location. Click supported coordinate text in Minecraft chat to start temporary navigation.

### Named elites

- Elite details show the encounter level and published equipment previews. Selected gear shows its item icon and possible attributes. Tracking an elite keeps its details and drops available.
- The minimap shows possible drops in the current elite area and reflects spawn progress when DungeonRealms supplies a kill counter. The minimap layout leaves room for the server’s objective display.
- Refreshed the published locations of Azemar, Old Wheat Farmer, and The Forgotten Librarian.

### Dungeons

- The atlas and minimap switch to the active dungeon instance. Nearby loaded chunks reveal explored terrain, and each run has its own live waypoint state.
- Compatible optional local atlas packs add complete dungeon previews, underground cutaways, a manual floor picker, and automatic floor selection based on elevation. Authored objective pins can explain where to find an item and where to use it.
- When a local pack provides hand-in metadata, matching keys in your inventory highlight their destinations. The minimap checks off a hand-in when the dungeon confirms it.
- Corrected all five entrance waypoints, including the underground Infernal Abyss approach. Saved waypoints at known old positions move to their corrected destinations while retaining their name, style, favorite status, completion, and active navigation. Player-edited coordinates stay in place.

### Install or upgrade

- Requires Minecraft Java Edition **26.3**, Java **25**, Fabric Loader **0.19.5 or newer**, and Fabric API for **26.3**.
- Replace the previous JAR and keep your config directory to retain saved pins and settings. Verify the JAR and source archive using `SHA256SUMS`.
- The release includes the public Andalucia and Avalon atlas. Complete dungeon interiors and authored hand-in data use a separate local map pack.

## 0.1.1

- Opening the atlas centers it on your character and keeps your useful zoom level.
- Switching between Andalucia and Avalon restores the last view of each map.
- Added atlas screenshots and updated installation instructions.

## 0.1.0

- First public release of the Fabric atlas and minimap for DungeonRealms, with Andalucia and Avalon terrain, searchable markers, filters, and waypoints.
- Published the source, SHA-256 checksums, and the MIT license for the mod code.
