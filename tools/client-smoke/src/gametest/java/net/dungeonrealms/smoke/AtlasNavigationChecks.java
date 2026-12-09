package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.atlasPlan;
import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.closeAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.findAction;
import static net.dungeonrealms.smoke.AtlasTestUi.hasColor;
import static net.dungeonrealms.smoke.AtlasTestUi.list;
import static net.dungeonrealms.smoke.AtlasTestUi.move;
import static net.dungeonrealms.smoke.AtlasTestUi.openAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.screenMatches;
import static net.dungeonrealms.smoke.AtlasTestUi.teleport;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;

/** Exercises temporary pins and the world route against real terrain and rendering. */
final class AtlasNavigationChecks {
    private static final int FIXTURE_COLOR = 0xff00d4;
    private static final Vec3 START = new Vec3(-256.5, 193, 425.5);
    private static final Vec3 TARGET = new Vec3(-256.5, 194, 452.5);
    private static final Vec3 MOUNT_TARGET = new Vec3(-256.5, 193, 442.5);
    private static final Vec3 DISTANT = new Vec3(-256.5, 193, 1253.5);
    private static final int WALL_Z = 438;
    private static final String TEST_HORSE = "@e[type=minecraft:horse,tag=drmap_smoke_mount,limit=1]";

    private AtlasNavigationChecks() {}

    static void verifyTemporaryAndRoute(ClientGameTestContext context, TestSingleplayerContext world, Object layer,
                                        Object controller, Object state, Object saved) throws Exception {
        verifyTemporary(context, layer, controller, state, saved);
        verifyWorldRoute(context, world, layer, controller, state, saved);
    }

    private static void verifyTemporary(ClientGameTestContext context, Object layer, Object controller, Object state,
                                        Object saved) throws IOException {
        Screen atlas = openAtlas(context);
        Object view = call(field(atlas, "canvas"), "view");
        double targetX = -360.5;
        double targetZ = 352.5;
        middleClick(context, (double) call(view, "screenX", targetX, targetZ),
                (double) call(view, "screenY", targetX, targetZ));
        Object temporary = call(state, "activeWaypoint", layer);
        check(temporary != null && ((String) call(temporary, "id")).startsWith("temporary:")
                        && Math.abs((double) call(temporary, "x") - targetX) < 2
                        && Math.abs((double) call(temporary, "z") - targetZ) < 2,
                "Middle-click creates an active temporary pin at the map cursor");

        clickAction(context, atlas, "Pins");
        check(findAction(context, atlas, "Temporary waypoint") != null
                        && findAction(context, atlas, "Clear temporary waypoint") != null,
                "Pins identifies the active temporary waypoint separately");
        clickAction(context, atlas, "Pins");
        verifyTemporaryNotSaved(context, atlas, state, saved, temporary);

        double[] center = context.computeOnClient(client -> {
            Object plan = atlasPlan(controller);
            Object marker = list(call(plan, "layout"), "markers").stream()
                    .filter(item -> temporary.equals(call(item, "waypoint")))
                    .findFirst().orElseThrow(() -> new AssertionError("Temporary marker was not rendered"));
            Object bounds = call(marker, "bounds");
            return new double[] { ((int) call(bounds, "left") + (int) call(bounds, "right")) / 2.0,
                    ((int) call(bounds, "top") + (int) call(bounds, "bottom")) / 2.0 };
        });
        middleClick(context, center[0], center[1]);
        check(saved.equals(call(state, "activeWaypoint", layer))
                        && ((List<?>) call(state, "waypoints", layer)).stream().noneMatch(temporary::equals),
                "Middle-clicking the temporary marker removes it and restores saved navigation");
        closeAtlas(context, atlas);
    }

    private static void verifyWorldRoute(ClientGameTestContext context, TestSingleplayerContext world, Object layer,
                                         Object controller, Object state, Object saved) throws Exception {
        Vec3 originalPosition = context.computeOnClient(client ->
                new Vec3(client.player.getX(), client.player.getY(), client.player.getZ()));
        float originalYaw = context.computeOnClient(client -> client.player.getYRot());
        RouteStyle original = context.computeOnClient(client -> new RouteStyle(
                (boolean) call(state, "routeVisible"), (int) call(state, "routeColor"),
                (int) call(state, "routeOpacity"), (int) call(state, "routeWidth"),
                (boolean) call(state, "showBeacon")));
        teleport(context, world, START.x(), START.y() + 3.0, START.z(), 0);
        world.getServer().runCommand("fill -268 192 419 -244 192 460 minecraft:stone");
        world.getServer().runCommand("fill -268 193 438 -244 195 438 minecraft:stone");
        world.getServer().runCommand("fill -253 193 438 -251 195 438 minecraft:air");
        world.getServer().runCommand("fill -268 193 446 -244 193 460 minecraft:stone");
        placeCamera(context, world, START);

        try {
            context.runOnClient(client -> {
                call(state, "setRouteVisible", true);
                call(state, "setRouteWidth", 1);
                call(state, "setRouteOpacity", 90);
                call(state, "setShowBeacon", false);
                setTarget(state, layer, TARGET);
            });
            context.waitFor(client -> reaches(controller, layer) && crossingInside(worldPath(controller), -253, -250),
                    240);
            List<Vec3> path = context.computeOnClient(client -> worldPath(controller));
            check(path.getFirst().distanceTo(START) < 1.5 && path.getLast().distanceTo(TARGET) < 1.0
                            && path.stream().anyMatch(point -> Math.abs(point.y() - 193.0) < 0.1)
                            && path.stream().anyMatch(point -> Math.abs(point.y() - 194.0) < 0.1),
                    "The world route uses the loaded gap and climbs a real one-block raised platform");
            verifyRouteStyle(context, world, layer, controller, state);

            context.runOnClient(client -> call(state, "setRouteVisible", true));
            world.getServer().runCommand("fill -253 193 438 -251 195 438 minecraft:stone");
            world.getServer().runCommand("fill -263 193 438 -261 195 438 minecraft:air");
            context.waitFor(client -> reaches(controller, layer) && crossingInside(worldPath(controller), -263, -260),
                    240);
            check(true, "The route changes when blocks close the old gap and open another gap");

            Vec3 moved = START.add(-4, 0, 0);
            placeCamera(context, world, moved);
            context.waitFor(client -> !worldPath(controller).isEmpty()
                    && worldPath(controller).getFirst().distanceTo(moved) < 1.5, 240);
            check(true, "Moving the player recalculates the beginning of the world route");

            verifyMountedRoute(context, world, layer, controller, state);

            int farX = SectionPos.blockToSectionCoord((int) Math.floor(DISTANT.x()));
            int farZ = SectionPos.blockToSectionCoord((int) Math.floor(DISTANT.z()));
            check(context.computeOnClient(client -> client.level.getChunkSource().getChunkNow(farX, farZ) == null),
                    "The distant waypoint chunk is outside the client-loaded world");
            context.runOnClient(client -> setTarget(state, layer, DISTANT));
            context.waitFor(client -> "PARTIAL".equals(call(controller, "navigationStatus", layer).toString())
                    && worldPath(controller).size() >= 2, 240);
            List<Vec3> partial = context.computeOnClient(client -> worldPath(controller));
            check(!context.computeOnClient(client -> reaches(controller, layer))
                            && partial.getLast().distanceTo(DISTANT) > 100
                            && context.computeOnClient(client -> partial.stream().allMatch(point ->
                            client.level.getChunkSource().getChunkNow(
                                    SectionPos.blockToSectionCoord((int) Math.floor(point.x())),
                                    SectionPos.blockToSectionCoord((int) Math.floor(point.z()))) != null)),
                    "A distant waypoint guides only through loaded ground and does not claim arrival");
        } finally {
            context.runOnClient(client -> {
                call(state, "selectWaypoint", layer, call(saved, "id"));
                call(state, "setRouteVisible", original.visible());
                call(state, "setRouteColor", original.color());
                call(state, "setRouteOpacity", original.opacity());
                call(state, "setRouteWidth", original.width());
                call(state, "setShowBeacon", original.beacon());
            });
            teleport(context, world, originalPosition.x(), originalPosition.y(), originalPosition.z(), originalYaw);
        }
    }

    private static void verifyMountedRoute(ClientGameTestContext context, TestSingleplayerContext world, Object layer,
                                           Object controller, Object state) throws IOException {
        // The direct one-block gap fits a player. A horse has to center itself in the two-block gap farther west.
        world.getServer().runCommand("fill -257 193 438 -257 195 438 minecraft:air");
        world.getServer().runCommand("fill -261 193 438 -261 195 438 minecraft:stone");
        placeCamera(context, world, START);
        context.runOnClient(client -> setTarget(state, layer, MOUNT_TARGET));
        context.waitFor(client -> reaches(controller, layer) && crossingInside(worldPath(controller), -257, -256),
                240);
        check(true, "A player on foot takes the narrow gap");

        context.runOnClient(client -> call(state, "setRouteOpacity", 100));
        world.getServer().runCommand("summon minecraft:horse " + START.x() + " " + START.y() + " " + START.z()
                + " {Tags:[\"drmap_smoke_mount\"],Tame:1b,NoAI:1b,Rotation:[0.0f,0.0f]}");
        try {
            world.getServer().runCommand("ride @p mount " + TEST_HORSE);
            context.waitFor(client -> client.player.isPassenger(), 100);
            waitForWideMountedRoute(context, layer, controller);
            check(context.computeOnClient(client -> {
                var vehicle = client.player.getVehicle();
                Vec3 first = worldPath(controller).getFirst();
                return vehicle != null && first.distanceTo(vehicle.position()) < 1.0
                        && Math.abs(first.y() - vehicle.getY()) < 0.1
                        && client.player.getY() - first.y() > 0.5;
            }), "Mounted navigation replans through the wider gap from the horse's feet");
            check(countRoutePixels(context.takeScreenshot("world-route-on-horse")) >= 20,
                    "The ground route remains visibly drawn while riding a horse");

            context.runOnClient(client -> setTarget(state, layer, TARGET));
            waitForWideMountedRoute(context, layer, controller);
            check(context.computeOnClient(client -> worldPath(controller).getLast().distanceTo(TARGET) < 1.0),
                    "The mounted route climbs the real one-block ledge beyond the gap");

            world.getServer().runCommand("ride @p dismount");
            context.waitFor(client -> !client.player.isPassenger(), 100);
            context.waitFor(client -> reaches(controller, layer) && crossingInside(worldPath(controller), -257, -256),
                    240);
            check(true, "Dismounting recalculates the route through the narrow gap again");
        } finally {
            world.getServer().runCommand("kill " + TEST_HORSE);
        }
    }

    private static void waitForWideMountedRoute(ClientGameTestContext context, Object layer, Object controller) {
        try {
            context.waitFor(client -> reaches(controller, layer)
                    && crossingInside(worldPath(controller), -263, -261), 240);
        } catch (AssertionError error) {
            String route = context.computeOnClient(client -> {
                var vehicle = client.player.getVehicle();
                return call(controller, "navigationStatus", layer) + " from "
                        + (vehicle == null ? "no vehicle" : vehicle.position()) + " via " + worldPath(controller);
            });
            throw new AssertionError("Mounted route did not reach the wide gap: " + route, error);
        }
    }

    private static void verifyRouteStyle(ClientGameTestContext context, TestSingleplayerContext world, Object layer,
                                         Object controller, Object state) throws Exception {
        Screen atlas = openAtlas(context);
        settings(context, atlas);
        clickAction(context, atlas, "Route color");
        context.waitFor(client -> screenMatches(client.gui.screen(), "RouteColorScreen"));
        context.getInput().typeChars("#FF00D4");
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        context.waitFor(client -> client.gui.screen() == atlas);
        context.waitTicks(5);
        check((int) call(state, "routeColor") == FIXTURE_COLOR,
                "The world route color picker applies a custom RGB value");
        settings(context, atlas);
        clickAction(context, atlas, "Route opacity");
        check((int) call(state, "routeOpacity") == 100, "The world route opacity control reaches full opacity");
        clickAction(context, atlas, "Settings");
        check(!hasColor(context.takeScreenshot("world-route-not-on-atlas"), FIXTURE_COLOR, 10),
                "The active world route does not draw its line on the fullscreen atlas");
        closeAtlas(context, atlas);
        placeCamera(context, world, START);
        Path opaque = context.takeScreenshot("world-route-opaque");
        int narrow = countRoutePixels(opaque);
        check(narrow >= 20, "The configured world route draws visible magenta pixels over the stone floor");
        check(!minimapUsesRouteColor(opaque), "The active world route does not draw its line on the minimap");

        Screen widthScreen = openAtlas(context);
        settings(context, widthScreen);
        clickAction(context, widthScreen, "Route width");
        clickAction(context, widthScreen, "Route width");
        check((int) call(state, "routeWidth") == 3, "The world route width setting increases the line width");
        closeAtlas(context, widthScreen);
        placeCamera(context, world, START);
        int thick = countRoutePixels(context.takeScreenshot("world-route-wide"));
        check(thick > narrow, "A wider world route is visible at the same camera angle and color");

        Screen opacityScreen = openAtlas(context);
        settings(context, opacityScreen);
        clickAction(context, opacityScreen, "Route opacity");
        check((int) call(state, "routeOpacity") == 10, "The opacity control cycles to a translucent world route");
        closeAtlas(context, opacityScreen);
        placeCamera(context, world, START);
        int blended = countRoutePixels(context.takeScreenshot("world-route-translucent"));
        check(blended < narrow && context.computeOnClient(client -> reaches(controller, layer)),
                "Low opacity blends the world route without stopping navigation");

        Screen visibilityScreen = openAtlas(context);
        settings(context, visibilityScreen);
        clickAction(context, visibilityScreen, "World path");
        closeAtlas(context, visibilityScreen);
        placeCamera(context, world, START);
        check(!(boolean) call(state, "routeVisible") && context.computeOnClient(client -> worldPath(controller).isEmpty())
                        && countRoutePixels(context.takeScreenshot("world-route-off")) < narrow,
                "The World path toggle removes the in-game path");
    }

    private static void placeCamera(ClientGameTestContext context, TestSingleplayerContext world, Vec3 position) {
        world.getServer().runCommand("tp @a " + position.x() + " " + position.y() + " " + position.z() + " 0 22");
        context.waitFor(client -> client.player != null
                && Math.abs(client.player.getX() - position.x()) < 0.25
                && Math.abs(client.player.getY() - position.y()) < 0.25
                && Math.abs(client.player.getZ() - position.z()) < 0.25
                && Math.abs(client.player.getXRot() - 22) < 0.25, 300);
        world.getConnection().waitForChunksRender();
        context.waitTicks(5);
    }

    private static void middleClick(ClientGameTestContext context, double x, double y) {
        move(context, x, y);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_MIDDLE);
        context.waitTicks(5);
    }

    private static void setTarget(Object state, Object layer, Vec3 position) {
        call(state, "setTemporaryWaypoint", layer, position.x(), (int) position.y(), position.z());
    }

    private static boolean reaches(Object controller, Object layer) {
        return "READY".equals(call(controller, "navigationStatus", layer).toString());
    }

    private static List<Vec3> worldPath(Object controller) {
        return list(controller, "worldNavigationPath").stream().map(Vec3.class::cast).toList();
    }

    private static boolean crossingInside(List<Vec3> path, double gapStart, double gapEnd) {
        for (int index = 1; index < path.size(); index++) {
            Vec3 first = path.get(index - 1);
            Vec3 second = path.get(index);
            double midpoint = WALL_Z + 0.5;
            if (first.z() < midpoint && second.z() >= midpoint) {
                double x = first.x() + (second.x() - first.x()) * (midpoint - first.z()) / (second.z() - first.z());
                return x > gapStart && x < gapEnd && first.y() < 194.5 && second.y() < 194.5;
            }
        }
        return false;
    }

    private static void verifyTemporaryNotSaved(ClientGameTestContext context, Screen atlas, Object state, Object saved,
                                                Object temporary) throws IOException {
        boolean labels = (boolean) call(state, "labels");
        settings(context, atlas);
        clickAction(context, atlas, "Map labels");

        JsonObject snapshot = waitForLabelsSave(context, !labels);
        JsonObject layer = snapshot.getAsJsonObject("layers").getAsJsonObject("dungeonrealms/mainland");
        String id = (String) call(temporary, "id");
        check(layer.get("active").getAsString().equals(call(saved, "id")) && !snapshot.toString().contains(id)
                        && !layer.has("temporary"),
                "Saving preferences while the temporary pin is active writes only the saved waypoint");
        clickAction(context, atlas, "Map labels");
        clickAction(context, atlas, "Settings");
    }

    private static JsonObject waitForLabelsSave(ClientGameTestContext context, boolean expected) throws IOException {
        Path state = FabricLoader.getInstance().getConfigDir().resolve("dungeonrealmsmap/state.json");
        for (int tick = 0; tick < 80; tick += 2) {
            context.waitTicks(2);
            if (Files.isRegularFile(state)) {
                JsonObject snapshot = JsonParser.parseString(Files.readString(state)).getAsJsonObject();
                if (snapshot.get("labels").getAsBoolean() == expected) {
                    return snapshot;
                }
            }
        }
        throw new AssertionError("Changing atlas labels did not produce a fresh state file");
    }

    private static void settings(ClientGameTestContext context, Screen atlas) {
        if (findAction(context, atlas, "Route opacity") == null) {
            clickAction(context, atlas, "Settings");
        }
    }

    private static int countRoutePixels(Path screenshot) throws IOException {
        BufferedImage image = ImageIO.read(screenshot.toFile());
        int matching = 0;
        for (int y = image.getHeight() / 4; y < image.getHeight() * 9 / 10; y++) {
            for (int x = image.getWidth() / 7; x < image.getWidth() * 6 / 7; x++) {
                int pixel = image.getRGB(x, y);
                int red = pixel >>> 16 & 255;
                int green = pixel >>> 8 & 255;
                int blue = pixel & 255;
                if (red >= 160 && green <= 95 && blue >= 135 && red - green >= 75 && blue - green >= 65) {
                    matching++;
                }
            }
        }
        return matching;
    }

    private static boolean minimapUsesRouteColor(Path screenshot) throws IOException {
        BufferedImage image = ImageIO.read(screenshot.toFile());
        for (int y = 0; y < image.getHeight() * 3 / 8; y++) {
            for (int x = image.getWidth() * 3 / 4; x < image.getWidth(); x++) {
                if ((image.getRGB(x, y) & 0xffffff) == FIXTURE_COLOR) {
                    return true;
                }
            }
        }
        return false;
    }

    private record RouteStyle(boolean visible, int color, int opacity, int width, boolean beacon) {}
}
