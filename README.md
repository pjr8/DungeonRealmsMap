# DungeonRealms Map

DungeonRealms Map is a free, client-side atlas for Minecraft Java Edition 26.3 on Fabric. It covers
Andalucia and Avalon and works offline.

## Screenshots

[![Cyrennica with the map filters open](docs/screenshots/cyrennica.png)](docs/screenshots/cyrennica.png)

*Cyrennica with the map filters open.*

<table>
  <tr>
    <th width="50%">Named elite</th>
    <th width="50%">Equipment details</th>
  </tr>
  <tr>
    <td>
      <a href="docs/screenshots/blayshan-elite.png">
        <img src="docs/screenshots/blayshan-elite.png" alt="Blayshan, The Naga selected on the map with his equipment listed">
      </a>
    </td>
    <td>
      <a href="docs/screenshots/blayshan-equipment.png">
        <img src="docs/screenshots/blayshan-equipment.png" alt="Possible stats for Blayshan's Wicked Axe">
      </a>
    </td>
  </tr>
</table>

## Why I made this

Hi, I’m pjr8, a current developer on Dungeon Realms. After seeing malware and other problems crop up online lately, I’ve become more careful about what I download and what I ask others to install. I wanted everyone in DungeonRealms to have free access to the same public map information and the ability to verify the mod for themselves.

I’m sharing the source code and SHA-256 checksums so you can read the code, build the mod yourself, or check that your download matches the published JAR. I’ve tried to keep the code straightforward so it’s easier to see what the mod does.

## Public map data

The bundled atlas uses the official public DungeonRealms map. It excludes loot chest locations, spawner coordinates, and other private information that could give someone an advantage. The named elite panel shows the published gear and possible stat names. [Official DungeonRealms map](https://www.dungeonrealms.net/map/)

Use **Filters** to toggle any of these public layers.

| Filter | Default |
| --- | --- |
| Dungeon entrances | On |
| Altars | On |
| Markets and merchants | On |
| Banks | On |
| Repair anvils | On |
| Dungeoneers | On |
| Service NPCs | On |
| Territories | On in the atlas |
| Chaotic Zones | Off |
| Strongholds | On |
| Landmarks | On |
| Named elites | On |

The official atlas provides 85 points of interest, 98 regions, and ten geography labels. Additional service markers
show banks, repair anvils, Dungeoneers, and public NPCs such as Isaam. Search a name or service to find it and
start navigation.
When markers are close together, they spread out to leave room to click. Short lines point to their actual locations.

## Explore the atlas

You can keep moving with the atlas open in DungeonRealms. The atlas opens centered on your character and follows
your location while you move. Browsing with the map controls pauses that follow view. Press **F** or use **Locate**
to resume. Movement keys are reserved for typing while the search field or waypoint editor has focus.

The atlas remembers your view when you switch between maps during the session. Use the world selector to switch
between Andalucia, Avalon, and any installed packs. Search accepts names and coordinates and can find places on
both maps. Filters, pins, and settings open from the top controls.

| Input | Action |
| --- | --- |
| M | Open or close the atlas |
| J | Toggle the minimap |
| Ctrl+F or / in the atlas | Search for a place or coordinates |
| F in the atlas | Locate the player and resume following |
| Drag and scroll | Pan and zoom around the cursor |
| F8 in the world or F5 in the atlas | Reload local map packs |
| Backspace in the world | Clear the active waypoint |
| Click a point | Inspect it or navigate to it, depending on the feature |
| Shift-click a point | Retain existing point waypoints when navigating |
| Middle-click the map | Place a temporary waypoint or remove the one you click |
| Right-click the map | Add a pin at the clicked position or edit a pin |
| Esc | Dismiss the current search or panel, or close the atlas |

The atlas can be browsed in any loaded world. The minimap and waypoint guidance activate on a recognized DungeonRealms server, local proxy, or singleplayer world named DungeonRealms. The Settings drawer lets you toggle **Map labels**, **Minimap**, **Heading up**, and **Waypoint beacon**. You can also change the minimap’s size, corner, and zoom. The Pins drawer shows saved waypoints and the current destination. Favorites, completion, filters, waypoints, and settings persist in `config/dungeonrealmsmap/state.json`.

Search can show **All**, **Favorites**, or **Incomplete** places.
Search **bank**, **repair anvil**, or **merchant** to find the closest matching services to your player.
Copied coordinates include the selected pin's name, the map, and the territory when available.
Paste them into search to jump there, or share them in Minecraft chat.
Players with the mod can click the coordinates in chat to start temporary navigation there.

With a local dungeon atlas installed, **Worlds** lists complete dungeon maps and **Floors** switches between their
surface and cutaway views. Entering a dungeon selects its map and follows your elevation automatically. Without an
installed map for a dungeon, the atlas draws nearby terrain from chunks already loaded by Minecraft.
Live waypoints belong to the current instance and clear when you leave it.

Dungeon objective pins show where to find key items, where to hand them in, and how to start important puzzles.
Select a pin for its instructions or search for an item name to find its source and destination.
The minimap highlights eligible hand-ins while you carry their items and checks them off when the dungeon confirms use.

Click inside a territory to see its estimated average level. The estimate uses the midpoint of the level band
for the territory's published tier. A Tier 4 territory shows level 65, the midpoint of 60–70.
[Dungeon Realms Wiki tier levels](https://dungeonrealms.wiki.gg/wiki/Dungeons)

Middle-click adds one temporary waypoint per map and starts tracking it. Middle-click the marker again or press
**Backspace** to clear it and restore the previous saved target. Temporary waypoints last until disconnect and
can be saved as regular pins through the waypoint details. You can rebind the middle-click shortcut in Controls.

The atlas remembers your latest death on each DungeonRealms map. Select the skull marker or open
**Pins** and choose **Last death**, then select **Navigate** to return to the spot.

**World path** draws a walking route in the game world. It uses chunks your client has loaded, checks where you
can stand and fit, and updates as you move and more terrain loads. A distant waypoint may show only the nearby
part of the route. Route settings let you change its color, opacity, and width.

Select a named elite to see its level and browse its published equipment. Select an item to see the possible stats
listed on the public map. The minimap shows possible drops while the server's named elite area indicator is active.

Personal pins and separately installed local map packs are kept on your client. Recognized DungeonRealms worlds use the bundled public atlas for live navigation. See [Map packs](PACKS.md) for the local pack format.

## Download 1.2

Download the mod JAR and SHA-256 checksums from [GitHub Releases](https://github.com/pjr8/DungeonRealmsMap/releases/latest).
Version 1.2 requires Minecraft Java Edition 26.3, Java 25, Fabric Loader 0.19.5 or newer, and Fabric API for 26.3.
See [the changelog](CHANGELOG.md) for the complete feature list.

Confirm the downloaded JAR matches the SHA-256 listed in the release's `SHA256SUMS` file. On Windows, use:

```powershell
Get-FileHash .\dungeonrealms-map-1.2.jar -Algorithm SHA256
```

On Linux, download `SHA256SUMS` and its listed files to the same directory and run `sha256sum -c SHA256SUMS`.
On macOS, use `shasum -a 256 -c SHA256SUMS`. Place the verified JAR in your Fabric profile's mods folder.
When upgrading, replace the previous map JAR and keep the config folder to retain saved pins and settings.
[Fabric for Minecraft 26.3](https://fabricmc.net/2026/09/15/263.html)

## Build from source

Use JDK 25 to build the mod.

```powershell
.\gradlew.bat build
```

On macOS or Linux, run `./gradlew build`. The JAR is written to `build/libs/dungeonrealms-map-1.2.jar`.

See [Terrain export](tools/TERRAIN.md) to regenerate terrain. To regenerate features from the pinned public release, run `python tools/import_player_atlas.py`.

## License

The original DungeonRealms Map code is available under the MIT License. Bundled map data and other third-party
materials retain their respective terms. [MIT License](LICENSE)

## Acknowledgements

DungeonRealms Map’s design is based on and heavily inspired by the map in Wynntils. I’ve used Wynntils extensively, and I’m extremely grateful to the team for the immense work they’ve put into it.

If you play Wynncraft, you should definitely check them out. I've been both a Dungeon Realms and Wynncraft player for over a decade now, and with this project hope to give DR the love it deserves on the modding community support side  [Wynntils project](https://github.com/Wynntils/Wynntils)

The atlas and minimap are implemented independently for DungeonRealms. Wynntils distributes its code under the GNU
Lesser General Public License v3.0. [Wynntils license](https://github.com/Wynntils/Wynntils/blob/714109341f5e8238ed3279f1a4f31d43af157be9/LICENSE)
