package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.atlasPlan;
import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.click;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.closeAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.list;
import static net.dungeonrealms.smoke.AtlasTestUi.openAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.teleport;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.Screen;

/** Exercises ordinary death, immediate respawn, and navigating back through the atlas. */
final class DeathWaypointChecks {
    private static final String DEATH_ID = "death:latest";
    private static final String LABEL = "Last death";
    private static final Position FIRST = new Position(-270.5, 101, 410.5);
    private static final Position SECOND = new Position(-261.5, 101, 425.5);
    private static final Position GHOST = new Position(-256.5, 101, 418.5);

    private DeathWaypointChecks() {}

    static void verify(ClientGameTestContext context, TestSingleplayerContext world, Object layer,
                       Object controller, Object state, Object previousRoute) throws IOException {
        double[] original = context.computeOnClient(client -> new double[] {
                client.player.getX(), client.player.getY(), client.player.getZ(), client.player.getYRot()
        });
        Position start = new Position(original[0], original[1], original[2]);
        world.getServer().runCommand("gamerule minecraft:immediate_respawn false");
        world.getServer().runCommand("fill -274 100 404 -254 100 431 minecraft:stone");
        dieAt(context, world, FIRST);
        context.waitFor(client -> client.gui.screen() instanceof DeathScreen
                && respawnButton(client.gui.screen()) != null, 100);
        context.waitFor(client -> at(deathPin(state, layer), FIRST), 100);
        check(previousRoute.equals(call(state, "activeWaypoint", layer)),
                "An ordinary death stores its position without replacing the active destination");
        double[] button = context.computeOnClient(client -> {
            AbstractWidget respawn = respawnButton(client.gui.screen());
            return new double[] {respawn.getX() + respawn.getWidth() / 2.0,
                    respawn.getY() + respawn.getHeight() / 2.0};
        });
        click(context, button[0], button[1]);
        context.waitFor(client -> client.gui.screen() == null && client.player != null && client.player.isAlive(), 200);
        teleport(context, world, start.x(), start.y(), start.z(), (float) original[3]);

        Screen atlas = openAtlas(context);
        check(layer == field(atlas, "layer"), "The death pin stays on the map where the player died");
        context.runOnClient(client -> {
            call(atlas, "suspendFollowing");
            call(field(atlas, "canvas"), "focus", FIRST.x(), FIRST.z(), 1.4, false);
        });
        context.waitFor(client -> deathMarker(controller, FIRST), 100);
        context.takeScreenshot("death-waypoint-marker");
        clickAction(context, atlas, "Pins");
        clickAction(context, atlas, LABEL);
        clickAction(context, atlas, "Navigate");
        check(waypointId(call(state, "activeWaypoint", layer)).equals(DEATH_ID),
                "The saved death marker can be set as a navigation destination");
        context.takeScreenshot("death-waypoint-navigation");
        closeAtlas(context, atlas);

        context.runOnClient(client -> call(state, "selectWaypoint", layer, waypointId(previousRoute)));
        world.getServer().runCommand("gamerule minecraft:immediate_respawn true");
        try {
            dieAt(context, world, SECOND);
            context.waitFor(client -> client.gui.screen() == null && client.player != null && client.player.isAlive()
                    && at(deathPin(state, layer), SECOND), 200);
            check(deathPins(state, layer).size() == 1 && previousRoute.equals(call(state, "activeWaypoint", layer)),
                    "Immediate respawn replaces the last death marker and preserves the prior destination");
            waitForSavedDeath(context, SECOND);
        } finally {
            world.getServer().runCommand("gamerule minecraft:immediate_respawn false");
        }

        verifyGhostDeath(context, world, layer, controller, state, previousRoute, start, (float) original[3]);
        Screen reopened = openAtlas(context);
        clickAction(context, reopened, "Pins");
        clickAction(context, reopened, LABEL);
        clickAction(context, reopened, "Remove", "Remove waypoint");
        check(deathPin(state, layer) == null && previousRoute.equals(call(state, "activeWaypoint", layer)),
                "The player can remove the death marker without deleting another waypoint");
        closeAtlas(context, reopened);
    }

    private static void verifyGhostDeath(ClientGameTestContext context, TestSingleplayerContext world, Object layer,
                                         Object controller, Object state, Object previousRoute, Position respawn,
                                         float yaw) {
        teleport(context, world, GHOST.x(), GHOST.y(), GHOST.z(), 0);
        Object watcher = field(controller, "deathWaypoint");
        context.runOnClient(client -> call(watcher, "observeAnnouncement", client, "FixtureOther died."));
        world.getServer().runCommand("gamemode spectator @a");
        try {
            context.waitFor(client -> client.player != null && client.player.isSpectator(), 100);
            context.waitTicks(3);
            check(at(deathPin(state, layer), SECOND), "Another player's death and entering spectator create no pin");
        } finally {
            world.getServer().runCommand("gamemode creative @a");
        }

        context.waitFor(client -> client.player != null && !client.player.isSpectator(), 100);
        // Deliver DungeonRealms' announcement to the watcher while the isolated world supplies the real mode change.
        context.runOnClient(client -> call(watcher, "observeAnnouncement", client,
                "[Fixture] " + client.player.getScoreboardName() + " was slain by Fixture Mob"));
        context.waitTicks(2);
        check(at(deathPin(state, layer), SECOND), "An announcement alone leaves the last death marker unchanged");
        world.getServer().runCommand("gamemode spectator @a");
        try {
            context.waitFor(client -> at(deathPin(state, layer), GHOST), 100);
            teleport(context, world, respawn.x(), respawn.y(), respawn.z(), yaw);
            check(at(deathPin(state, layer), GHOST) && previousRoute.equals(call(state, "activeWaypoint", layer)),
                    "DungeonRealms ghost-mode confirmation retains the death origin after its respawn teleport");
        } finally {
            world.getServer().runCommand("gamemode creative @a");
        }
        context.waitFor(client -> client.player != null && !client.player.isSpectator(), 100);
    }

    private static void dieAt(ClientGameTestContext context, TestSingleplayerContext world, Position position) {
        teleport(context, world, position.x(), position.y(), position.z(), 0);
        context.waitFor(client -> client.player != null && client.player.isAlive()
                && Math.abs(client.player.getY() - position.y()) < 0.05, 100);
        world.getServer().runCommand("kill @a");
    }

    private static AbstractWidget respawnButton(Screen screen) {
        return screen.children().stream().filter(AbstractWidget.class::isInstance)
                .map(AbstractWidget.class::cast)
                .filter(widget -> widget.isActive() && "Respawn".equals(widget.getMessage().getString()))
                .findFirst().orElse(null);
    }

    private static Object deathPin(Object state, Object layer) {
        List<?> pins = deathPins(state, layer);
        return pins.isEmpty() ? null : pins.getFirst();
    }

    private static List<?> deathPins(Object state, Object layer) {
        return ((List<?>) call(state, "waypoints", layer)).stream()
                .filter(pin -> DEATH_ID.equals(waypointId(pin))).toList();
    }

    private static boolean deathMarker(Object controller, Position position) {
        Object plan = atlasPlan(controller);
        return plan != null && list(call(plan, "layout"), "markers").stream()
                .map(marker -> call(marker, "waypoint"))
                .anyMatch(pin -> DEATH_ID.equals(waypointId(pin)) && at(pin, position));
    }

    private static boolean at(Object pin, Position position) {
        return pin != null && Math.floor((double) call(pin, "x")) == Math.floor(position.x())
                && (int) call(pin, "y") == (int) position.y()
                && Math.floor((double) call(pin, "z")) == Math.floor(position.z());
    }

    private static String waypointId(Object pin) {
        return pin == null ? "" : (String) call(pin, "id");
    }

    private static void waitForSavedDeath(ClientGameTestContext context, Position position) throws IOException {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("dungeonrealmsmap/state.json");
        for (int attempt = 0; attempt < 40; attempt++) {
            context.waitTicks(2);
            if (!Files.isRegularFile(path)) {
                continue;
            }
            JsonObject state = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            JsonObject pins = state.getAsJsonObject("layers").getAsJsonObject("dungeonrealms/mainland")
                    .getAsJsonObject("waypoints");
            JsonObject pin = pins.getAsJsonObject(DEATH_ID);
            if (pin != null && Math.floor(pin.get("x").getAsDouble()) == Math.floor(position.x())
                    && pin.get("y").getAsInt() == (int) position.y()
                    && Math.floor(pin.get("z").getAsDouble()) == Math.floor(position.z())) {
                check(true, "The latest death coordinates are persisted to disk");
                return;
            }
        }
        throw new AssertionError("The latest death coordinates did not save");
    }

    private record Position(double x, double y, double z) {}
}
