# Fabric client smoke check

The check launches Minecraft 26.3 in an isolated test instance with the assembled mod JAR. It creates a synthetic single-player world and leaves the installed launcher profile untouched.

Run on Linux or WSL with Java 25, Python 3, `xvfb-run`, and a Vulkan-capable driver such as Mesa's lavapipe. Build the mod first, then pass the exact JAR to the runner.

```bash
bash tools/client-smoke/run.sh build/libs/dungeonrealms-map-0.1.1.jar
```

The log, screenshots, SHA-256 of the tested JAR, and latest run status go to `build/verification`. Pass a second argument to use another directory. Add `baseline` after that directory to capture the starting atlas and minimap from an older build.

The full check exercises published elite gear, synthetic custom-pack loot, waypoint navigation, and caption rendering after repeated pan, zoom, and GUI scale changes. It also verifies that switching to a custom preview preserves the live DungeonRealms map. For a compatibility run, set `DRMAP_SMOKE_EXTRA_MOD` to the path of an additional Fabric JAR. The runner copies it into the isolated instance and records its SHA-256. Set `SDL_VIDEO_FORCE_EGL=1` and `LIBGL_ALWAYS_SOFTWARE=1` when testing the OpenGL backend with Mesa under Xvfb.

## Public release gate

Set `DRMAP_SMOKE_PLAYER_POLICY` to the server project's `tools/world-map/player-map.json` to verify the packaged map before launch. This check needs Python's Pillow library. It reimports the bundled official player-atlas ZIP, compares the feature JSON, and checks every terrain tile for visible pixels outside the approved rectangles or RGB values hidden under zero alpha. It also checks the JAR for raw world data and scans both the source and JAR for private source references.

To run the gate without launching Minecraft, use `python3 tools/client-smoke/verify_public_pack.py` with the JAR, `--player-policy` pointing to that file, and `--source .`.
