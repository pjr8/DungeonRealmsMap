package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.HUD_FRAME;
import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.closeAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.hasColor;
import static net.dungeonrealms.smoke.AtlasTestUi.openAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.search;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.flat.FlatLayerInfo;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.minecraft.world.level.material.MapColor;

/** Enters two real dungeon-shaped dimensions at identical positions before switching back to the atlas. */
final class DungeonMapChecks {
    static final String FIRST_INSTANCE = "minecraft:dungeon_1700000000001_123";
    static final String SECOND_INSTANCE = "minecraft:dungeon_1700000000002_456";
    static final String SAME_TEMPLATE_INSTANCE = "minecraft:dungeon_1700000000003_789";
    static final String MAINLAND = "minecraft:overworld";
    static final double X = -246.5;
    static final int DUNGEON_Y = -59;
    static final int UPPER_Y = -51;
    static final double Z = 412.5;

    private DungeonMapChecks() {}

    static void configureWorld(WorldCreationUiState settings) {
        settings.updateDimensions((registries, dimensions) -> {
            Map<ResourceKey<LevelStem>, LevelStem> stems = new HashMap<>(dimensions.dimensions());
            LevelStem overworld = dimensions.get(LevelStem.OVERWORLD).orElseThrow();
            stems.put(stemKey(FIRST_INSTANCE), new LevelStem(overworld.type(), floor(registries, Blocks.WOOL.red())));
            stems.put(stemKey(SECOND_INSTANCE), new LevelStem(overworld.type(), floor(registries, Blocks.WOOL.blue())));
            stems.put(stemKey(SAME_TEMPLATE_INSTANCE), new LevelStem(overworld.type(), floor(registries, Blocks.WOOL.red())));
            return new WorldDimensions(stems);
        });
    }

    static void verify(ClientGameTestContext context, TestSingleplayerContext world) throws Exception {
        Screen mainlandAtlas = openAtlas(context);
        Object controller = field(mainlandAtlas, "controller");
        Object state = call(controller, "state");
        Object mainland = field(mainlandAtlas, "layer");
        boolean seedDestination = context.computeOnClient(client -> call(state, "activeWaypoint", mainland)) == null;
        if (seedDestination) {
            search(context, mainlandAtlas, "Cyrennica", "Cyrennica", false);
            clickAction(context, mainlandAtlas, "Navigate", "Navigate to", "Go");
        }
        Object savedDestination = context.computeOnClient(client -> call(state, "activeWaypoint", mainland));
        check(savedDestination != null, "A mainland waypoint is active before entering the dungeon");
        closeAtlas(context, mainlandAtlas);

        enter(context, world, FIRST_INSTANCE, DUNGEON_Y);
        Object first = waitForDungeon(context, controller, "Dungeon");
        world.getServer().runCommand("tellraw @a {text:\"You have entered The Bandit Trove.\"}");
        first = waitForDungeon(context, controller, "The Bandit Trove");
        check(first != mainland, "A dungeon instance takes priority over mainland at overlapping coordinates");
        check(hasColor(context.takeScreenshot("dungeon-minimap"), HUD_FRAME, 50), "Minimap displays inside a dungeon");
        Screen firstAtlas = openAtlas(context);
        check(field(firstAtlas, "layer") == first, "The atlas opens on the active dungeon instance");
        int redFloor = sampleFloor(context, controller, DUNGEON_Y);
        check(redFloor == MapColor.COLOR_RED.calculateARGBColor(MapColor.Brightness.NORMAL),
                "The atlas maps the red wool under the player in the first dungeon");
        context.takeScreenshot("dungeon-instance-red");
        world.getServer().runCommand("execute in " + FIRST_INSTANCE
                + " run fill -249 -52 409 -244 -52 414 minecraft:green_wool");
        enter(context, world, FIRST_INSTANCE, UPPER_Y);
        int upperFloor = sampleFloor(context, controller, UPPER_Y);
        check(upperFloor == MapColor.COLOR_GREEN.calculateARGBColor(MapColor.Brightness.NORMAL),
                "The atlas changes to the green platform on the same dungeon's upper floor");
        context.takeScreenshot("dungeon-instance-upper-floor");
        enter(context, world, FIRST_INSTANCE, DUNGEON_Y);
        check(sampleFloor(context, controller, DUNGEON_Y) == redFloor && call(controller, "liveLayer") == first,
                "Descending restores the lower floor without changing the dungeon identity");
        Object firstLayer = first;
        context.runOnClient(client -> {
            Object waypoint = call(state, "setTemporaryWaypoint", firstLayer, X + 4, DUNGEON_Y, Z);
            check(waypoint.equals(call(state, "activeWaypoint", firstLayer)),
                    "A waypoint activates inside its dungeon instance");
        });
        closeAtlas(context, firstAtlas);

        enter(context, world, SECOND_INSTANCE, DUNGEON_Y);
        Object second = waitForDungeon(context, controller, "Dungeon");
        check(!Objects.equals(call(second, "id"), call(first, "id")),
                "Separate instances have distinct map identities at the same coordinates");
        check(context.computeOnClient(client -> call(state, "activeWaypoint", second)) == null,
                "The second dungeon does not inherit the first dungeon's waypoint");
        world.getServer().runCommand("bossbar add drmap_smoke:dungeon {text:\"The Infernal Abyss - Killed 0/100 - 5 Lives\"}");
        world.getServer().runCommand("bossbar set drmap_smoke:dungeon players @a");
        waitForDungeon(context, controller, "The Infernal Abyss");
        Screen secondAtlas = openAtlas(context);
        int blueFloor = sampleFloor(context, controller, DUNGEON_Y);
        check(blueFloor == MapColor.COLOR_BLUE.calculateARGBColor(MapColor.Brightness.NORMAL) && redFloor != blueFloor,
                "The two dungeon maps display distinct floor colors at the same coordinates");
        context.takeScreenshot("dungeon-instance-blue");
        closeAtlas(context, secondAtlas);
        world.getServer().runCommand("bossbar remove drmap_smoke:dungeon");

        enter(context, world, MAINLAND, 90);
        context.waitFor(client -> call(controller, "liveLayer") == mainland, 120);
        Screen reopened = openAtlas(context);
        check(field(reopened, "layer") == mainland, "Leaving a dungeon restores the mainland atlas");
        check(context.computeOnClient(client -> Objects.equals(savedDestination, call(state, "activeWaypoint", mainland))),
                "Dungeon navigation leaves the mainland destination intact");
        closeAtlas(context, reopened);
        AuthoredDungeonMapChecks.verify(context, world, controller, state, mainland, savedDestination);
        if (seedDestination) {
            context.runOnClient(client -> call(state, "removeWaypoint", mainland, call(savedDestination, "id")));
        }
    }

    private static ResourceKey<LevelStem> stemKey(String dimension) {
        return ResourceKey.create(Registries.LEVEL_STEM, Identifier.parse(dimension));
    }

    private static FlatLevelSource floor(RegistryAccess registries, Block block) {
        FlatLevelGeneratorSettings settings = FlatLevelGeneratorSettings.getDefault(registries.lookupOrThrow(Registries.BIOME),
                registries.lookupOrThrow(Registries.STRUCTURE_SET), registries.lookupOrThrow(Registries.PLACED_FEATURE));
        settings.getLayersInfo().add(new FlatLayerInfo(1, block));
        settings.updateLayers();
        return new FlatLevelSource(settings);
    }

    static void enter(ClientGameTestContext context, TestSingleplayerContext world, String dimension, int y) {
        world.getServer().runCommand("execute in " + dimension + " run tp @a " + X + " " + y + " " + Z + " 90 0");
        context.waitFor(client -> client.player != null && client.level != null
                && client.level.dimension().identifier().toString().equals(dimension)
                && Math.abs(client.player.getX() - X) < 0.1 && Math.abs(client.player.getY() - y) < 1
                && Math.abs(client.player.getZ() - Z) < 0.1, 300);
        world.getConnection().waitForChunksRender();
    }

    static Object waitForDungeon(ClientGameTestContext context, Object controller, String name) {
        context.waitFor(client -> {
            Object layer = call(controller, "liveLayer");
            return layer != null && "@dungeon".equals(call(layer, "packId")) && name.equals(call(layer, "name"));
        }, 160);
        return context.computeOnClient(client -> call(controller, "liveLayer"));
    }

    static int sampleFloor(ClientGameTestContext context, Object controller, int y) {
        Object terrain = field(call(controller, "renderer"), "dungeonTerrain");
        context.waitFor(client -> floorPixel(terrain, y) != 0, 150);
        return context.computeOnClient(client -> floorPixel(terrain, y));
    }

    private static int floorPixel(Object terrain, int y) {
        Object floor = field(terrain, "floor");
        if (floor == null || (int) call(floor, "y") != y || !(field(floor, "tiles") instanceof Map<?, ?> tiles)) {
            return 0;
        }
        int x = (int) Math.floor(X);
        int z = (int) Math.floor(Z);
        for (Object tile : tiles.values()) {
            Object bounds = field(tile, "bounds");
            if ((boolean) call(bounds, "contains", (double) x, (double) z)) {
                int[] pixels = (int[]) field(tile, "pixels");
                int offsetX = x - (int) call(bounds, "minX");
                int offsetZ = z - (int) call(bounds, "minZ");
                return pixels[offsetZ * 16 + offsetX];
            }
        }
        return 0;
    }
}
