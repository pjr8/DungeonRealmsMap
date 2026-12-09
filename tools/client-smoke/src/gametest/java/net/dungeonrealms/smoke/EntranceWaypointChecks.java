package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.list;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/** Checks migration in a separate preferences file so the live fixture keeps its route. */
final class EntranceWaypointChecks {
    private static final String INFERNAL = "mainland.dungeon_entrances.the-infernal-abyss";
    private static final String BANDIT = "mainland.dungeon_entrances.the-bandit-trove";
    private static final String AZEMAR = "mainland.elite.azemar-the-great-knight";
    private static final String LOOSE_PIN = "saved-custom-entrance";

    private EntranceWaypointChecks() {}

    static void verify(Object controller, Object mainland) throws Exception {
        Object destination = call(mainland, "point", INFERNAL);
        var constructor = call(controller, "state").getClass().getDeclaredConstructor(Path.class);
        constructor.setAccessible(true);
        Path fixture = Files.createTempFile("drmap-entrance-waypoints-", ".json");
        try {
            Files.writeString(fixture, """
                    {"layers":{"dungeonrealms/mainland":{"visibility":{},"favorites":["%s"],"completed":["%s"],
                    "active":"poi:%s","waypoints":{
                      "poi:%s":{"id":"poi:%s","name":"Abyss run","x":-281.5,"y":28,"z":-478,
                                "icon":"waypoint","color":-33152},
                      "poi:%s":{"id":"poi:%s","name":"Edited Bandit approach","x":-976,"y":65,"z":741,
                                "icon":"waypoint","color":-22222},
                      "poi:%s":{"id":"poi:%s","name":"Azemar encounter","x":849,"y":62,"z":1313,
                                "icon":"elite","color":-12345},
                      "%s":{"id":"%s","name":"Independent waypoint","x":-281.5,"y":28,"z":-478,
                            "icon":"waypoint","color":-11111}}}}}
                    """.formatted(INFERNAL, INFERNAL, INFERNAL, INFERNAL, INFERNAL, BANDIT, BANDIT,
                    AZEMAR, AZEMAR, LOOSE_PIN, LOOSE_PIN));
            try (AutoCloseable state = (AutoCloseable) constructor.newInstance(fixture)) {
                var packs = list(controller, "packs");
                Object old = call(state, "activeWaypoint", mainland);
                Object edited = call(state, "savedWaypoint", mainland, "poi:" + BANDIT);
                Object loose = call(state, "savedWaypoint", mainland, LOOSE_PIN);
                String eliteId = "poi:" + AZEMAR;
                Object oldElite = call(state, "savedWaypoint", mainland, eliteId);
                call(state, "migrateMainlandWaypoints", packs);
                Object moved = call(state, "activeWaypoint", mainland);
                check(!Objects.equals(old, moved) && matchesDestination(moved, destination),
                        "Existing Infernal Abyss navigation moves to the corrected entrance");
                check("Abyss run".equals(call(moved, "name")) && "waypoint".equals(call(moved, "icon"))
                                && (int) call(moved, "color") == -33152 && ("poi:" + INFERNAL).equals(call(moved, "id"))
                                && (boolean) call(state, "favorite", mainland, INFERNAL)
                                && (boolean) call(state, "completed", mainland, INFERNAL),
                        "Entrance migration preserves the saved identity, styling, favorite and completion");
                check(Objects.equals(edited, call(state, "savedWaypoint", mainland, "poi:" + BANDIT))
                                && Objects.equals(loose, call(state, "savedWaypoint", mainland, LOOSE_PIN)),
                        "Entrance migration preserves edited POI coordinates and independent waypoints");
                Object movedElite = call(state, "savedWaypoint", mainland, eliteId);
                check(!Objects.equals(oldElite, movedElite) && matchesDestination(movedElite, call(mainland, "point", AZEMAR)),
                        "Saved Azemar navigation moves to the current public encounter location");
                Object revision = call(state, "layoutRevision");
                call(state, "migrateMainlandWaypoints", packs);
                check(revision.equals(call(state, "layoutRevision")), "Reloading entrance migration is idempotent");
            }
            try (AutoCloseable state = (AutoCloseable) constructor.newInstance(fixture)) {
                check(matchesDestination(call(state, "activeWaypoint", mainland), destination),
                        "Corrected entrance navigation survives saving and reopening preferences");
            }
        } finally {
            Files.deleteIfExists(fixture);
        }
    }

    private static boolean matchesDestination(Object pin, Object point) {
        Double y = (Double) call(point, "y");
        Integer blockY = y == null ? null : (int) Math.floor(y);
        return pin != null && call(point, "x").equals(call(pin, "x"))
                && Objects.equals(blockY, call(pin, "y")) && call(point, "z").equals(call(pin, "z"));
    }
}
