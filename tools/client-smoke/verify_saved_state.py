"""Check the saved fixture after a successful client run and orderly shutdown."""

import json
import sys
from pathlib import Path
from zipfile import ZipFile


def require(condition, message):
    if not condition:
        raise ValueError(message)


def verify(state, original, points):
    mainland = state["layers"]["dungeonrealms/mainland"]
    dungeon = "mainland.dungeon_entrances.the-bandit-trove"
    require(dungeon in mainland["favorites"], "POI favorite is absent on disk")
    require(dungeon in mainland["completed"], "POI completion is absent on disk")
    require(list(mainland["waypoints"]) == [f"poi:{dungeon}"], "Deleted custom pin remains on disk")
    require(not mainland.get("active"), "Cleared active waypoint remains on disk")
    print("Verified: favorites, completion and waypoint deletion survived client shutdown")

    previous = original["layers"]["dungeonrealms/avalon"]
    avalon = state["layers"]["dungeonrealms/avalon"]
    active = previous["active"]
    require(avalon["active"] == active, "Migrated Impa waypoint lost active selection")
    impa = next(point for point in points if point["id"] == "avalon.elite.impa-the-impaler")
    expected = previous["waypoints"].copy()
    coords = {axis: impa[axis] for axis in ("x", "y", "z")}
    for waypoint in (active, "poi:avalon.named.impa-s-throne"):
        expected[waypoint] = {**expected[waypoint], **coords}
    require(avalon["waypoints"] == expected, "Waypoint migration changed more than the two generated coordinates")
    print("Verified: migrated Impa waypoints and untouched custom pin survived client shutdown")


def main():
    try:
        state_file, fixture, jar = (Path(name) for name in sys.argv[1:])
        state = json.loads(state_file.read_bytes())
        original = json.loads(fixture.read_bytes())
        with ZipFile(jar) as archive:
            points = json.loads(archive.read("assets/dungeonrealmsmap/map/features.json"))["points"]
        verify(state, original, points)
    except (KeyError, OSError, ValueError, StopIteration) as failure:
        sys.exit(f"Saved client state verification failed: {failure}")


if __name__ == "__main__":
    main()
