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
| Territories | Off |
| Chaotic Zones | Off |
| Strongholds | On |
| Landmarks | On |
| Named elites | On |

The atlas includes 85 points of interest, 98 regions, and 10 geography labels.

## Explore the atlas

Each time you open the atlas in DungeonRealms, it centers on your character. It remembers your view when you switch between maps during the session. Use the world selector to switch between Andalucia, Avalon, and any installed packs. Search accepts names and coordinates and can find places on both maps. Filters, pins, and settings open from the top controls.

| Input | Action |
| --- | --- |
| M | Open or close the atlas |
| J | Toggle the minimap |
| Ctrl+F or / in the atlas | Search for a place or coordinates |
| F in the atlas | Locate the player on the live map |
| Drag and scroll | Pan and zoom around the cursor |
| F8 in the world or F5 in the atlas | Reload local map packs |
| Backspace in the world | Clear the active waypoint |
| Click a point | Inspect it or navigate to it, depending on the feature |
| Shift-click a point | Retain existing point waypoints when navigating |
| Right-click the map | Add a pin at the clicked position or edit a pin |
| Esc | Dismiss the current search or panel, or close the atlas |

The atlas can be browsed in any loaded world. The minimap and waypoint guidance activate on a recognized DungeonRealms server, local proxy, or singleplayer world named DungeonRealms. The Settings drawer lets you toggle **Map labels**, **Minimap**, **Heading up**, and **Waypoint beacon**. You can also change the minimap’s size, corner, and zoom. The Pins drawer shows saved waypoints and the current destination. Favorites, completion, filters, waypoints, and settings persist in `config/dungeonrealmsmap/state.json`.

Search can show **All**, **Favorites**, or **Incomplete** places.

Select a named elite to browse its published equipment. Select an item to see the possible stats listed on the public map.

Personal pins and separately installed local map packs are kept on your client. Recognized DungeonRealms worlds use the bundled public atlas for live navigation. See [Map packs](PACKS.md) for the local pack format.

## Download 0.1

Download the mod JAR and SHA-256 checksums from [GitHub Releases](https://github.com/pjr8/DungeonRealmsMap/releases/latest). Version 0.1 uses
`0.1.0` in the JAR metadata. It requires Minecraft Java Edition 26.3, Java 25, Fabric Loader 0.19.5 or newer,
and Fabric API for 26.3.

Confirm the downloaded JAR matches the SHA-256 listed in the release's `SHA256SUMS` file. On Windows, use:

```powershell
Get-FileHash .\dungeonrealms-map-0.1.0.jar -Algorithm SHA256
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

On macOS or Linux, run `./gradlew build`. The JAR is written to `build/libs/dungeonrealms-map-0.1.0.jar`.

See [Terrain export](tools/TERRAIN.md) to regenerate terrain. To regenerate features from the pinned public release, run `python tools/import_player_atlas.py`.

## License

The original DungeonRealms Map code is available under the MIT License. Bundled map data and other third-party
materials retain their respective terms. [MIT License](LICENSE)

## Acknowledgements

DungeonRealms Map’s design is based on and heavily inspired by the map in Wynntils. I’ve used Wynntils extensively, and I’m extremely grateful to the team for the immense work they’ve put into it.

If you play Wynncraft, you should definitely check them out. I've been both a Dungeon Realms and Wynncraft player for over a decade now, and with this project hope to give DR the love it deserves on the modding community support side  [Wynntils project](https://github.com/Wynntils/Wynntils)

The atlas and minimap are implemented independently for DungeonRealms. Wynntils distributes its code under the GNU
Lesser General Public License v3.0. [Wynntils license](https://github.com/Wynntils/Wynntils/blob/714109341f5e8238ed3279f1a4f31d43af157be9/LICENSE)
