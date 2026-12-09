package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.closeAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.hasColor;
import static net.dungeonrealms.smoke.AtlasTestUi.list;
import static net.dungeonrealms.smoke.AtlasTestUi.openAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.search;
import static net.dungeonrealms.smoke.DungeonMapChecks.DUNGEON_Y;
import static net.dungeonrealms.smoke.DungeonMapChecks.FIRST_INSTANCE;
import static net.dungeonrealms.smoke.DungeonMapChecks.MAINLAND;
import static net.dungeonrealms.smoke.DungeonMapChecks.SAME_TEMPLATE_INSTANCE;
import static net.dungeonrealms.smoke.DungeonMapChecks.SECOND_INSTANCE;
import static net.dungeonrealms.smoke.DungeonMapChecks.UPPER_Y;
import static net.dungeonrealms.smoke.DungeonMapChecks.X;
import static net.dungeonrealms.smoke.DungeonMapChecks.Z;
import static net.dungeonrealms.smoke.DungeonMapChecks.enter;
import static net.dungeonrealms.smoke.DungeonMapChecks.sampleFloor;
import static net.dungeonrealms.smoke.DungeonMapChecks.waitForDungeon;

import com.mojang.blaze3d.platform.InputConstants;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.level.material.MapColor;

/** Exercises complete, synthetic dungeon maps from an optional local pack. */
final class AuthoredDungeonMapChecks {
    private static final String PACK_ID = "dungeon-atlas";
    private static final String BANDIT = "The Bandit Trove";
    private static final int LOWER_COLOR = 0x19e1a1;
    private static final int UPPER_COLOR = 0xe138bc;

    private AuthoredDungeonMapChecks() {}

    static void verify(ClientGameTestContext context, TestSingleplayerContext world, Object controller, Object state,
                       Object mainland, Object savedDestination) throws Exception {
        Path fixture = writePack();
        try {
            reload(context, controller, true);
            verifyPreview(context);
            Object instance = verifyLiveFloors(context, world, controller, state);
            verifyInstanceIsolation(context, world, controller, state, instance);
            enter(context, world, MAINLAND, 90);
            context.waitFor(client -> {
                Object live = call(controller, "liveLayer");
                return live != null && "mainland".equals(call(live, "id"));
            }, 120);
            check(context.computeOnClient(client -> Objects.equals(savedDestination, call(state, "activeWaypoint", mainland))),
                    "Authored dungeon floors leave the mainland destination intact");
        } finally {
            Files.deleteIfExists(fixture);
        }
        reload(context, controller, false);
    }

    private static void verifyPreview(ClientGameTestContext context) throws Exception {
        Screen preview = openAtlas(context);
        clickAction(context, preview, "Worlds", "World", "Andalucia");
        clickAction(context, preview, BANDIT);
        waitForView(context, preview, "lower");
        check(PACK_ID.equals(call(field(preview, "layer"), "packId")),
                "The world picker opens the pre-rendered dungeon before entering its instance");
        checkColor(context, "authored-dungeon-preview-lower", LOWER_COLOR,
                "Pre-rendered lower terrain draws from the local pack while still in the mainland");
        chooseFloor(context, preview, "Upper floor");
        waitForView(context, preview, "upper");
        checkColor(context, "authored-dungeon-preview-upper", UPPER_COLOR,
                "The floor picker previews the other complete floor before entering the dungeon");
        closeAtlas(context, preview);
    }

    private static Object verifyLiveFloors(ClientGameTestContext context, TestSingleplayerContext world,
                                           Object controller, Object state) throws Exception {
        enterBandit(context, world, FIRST_INSTANCE);
        Object lower = waitForLiveView(context, controller, "lower");
        DungeonHandInChecks.verify(context, world, controller, state, lower);
        Screen atlas = openAtlas(context);
        waitForView(context, atlas, "lower");
        checkColor(context, "authored-dungeon-live-lower", LOWER_COLOR,
                "The named live instance uses the lower pre-rendered floor");
        Object target = context.computeOnClient(client -> call(state, "setTemporaryWaypoint", lower, X + 4, DUNGEON_Y, Z));

        enter(context, world, FIRST_INSTANCE, UPPER_Y);
        Object upper = waitForLiveView(context, controller, "upper");
        waitForView(context, atlas, "upper");
        checkColor(context, "authored-dungeon-live-upper", UPPER_COLOR,
                "The live atlas automatically selects the pre-rendered floor at the player's elevation");
        check(context.computeOnClient(client -> Objects.equals(target, call(state, "activeWaypoint", upper))),
                "A dungeon waypoint remains active across pre-rendered floors of the same instance");

        chooseFloor(context, atlas, "Lower floor");
        waitForView(context, atlas, "lower");
        checkColor(context, "authored-dungeon-manual-lower", LOWER_COLOR,
                "Manual floor selection can inspect downstairs while the player stays upstairs");
        chooseFloor(context, atlas, "Auto (player floor)", "Auto · player floor");
        waitForView(context, atlas, "upper");
        checkColor(context, "authored-dungeon-auto-restored", UPPER_COLOR,
                "Auto floor selection returns the atlas to the player's elevation");
        search(context, atlas, "Fixture Key", "Locked Gate", false);
        context.waitTicks(15);
        Object gate = field(atlas, "selectedFeature");
        check("lower".equals(view(field(atlas, "layer"))) && call(controller, "liveLayer") == upper
                        && "Use the Fixture Key here.".equals(call(gate, "description")),
                "Searching for a key keeps the objective and its instructions open on the other floor");
        clickAction(context, atlas, "Navigate", "Navigate to", "Go");
        Object gateTarget = context.computeOnClient(client -> call(state, "activeWaypoint", upper));
        check(gateTarget != null && "Locked Gate".equals(call(gateTarget, "name"))
                        && Double.valueOf(-240.5).equals(call(gateTarget, "x"))
                        && Integer.valueOf(DUNGEON_Y).equals(call(gateTarget, "y"))
                        && Double.valueOf(412.5).equals(call(gateTarget, "z")),
                "Dungeon objective navigation uses the authored coordinates across floors");
        closeAtlas(context, atlas);
        return lower;
    }

    private static void verifyInstanceIsolation(ClientGameTestContext context, TestSingleplayerContext world,
                                                Object controller, Object state, Object firstInstance) {
        enterBandit(context, world, SAME_TEMPLATE_INSTANCE);
        Object second = waitForLiveView(context, controller, "lower");
        check(!Objects.equals(call(firstInstance, "preferenceKey"), call(second, "preferenceKey"))
                        && context.computeOnClient(client -> call(state, "activeWaypoint", second)) == null
                        && !context.computeOnClient(client -> Boolean.TRUE.equals(call(state, "completed", second, "locked-gate"))),
                "Matching authored templates still isolate waypoints between concurrent instances");

        enter(context, world, SECOND_INSTANCE, DUNGEON_Y);
        world.getServer().runCommand("tellraw @a {text:\"You have entered The Infernal Abyss.\"}");
        Object fallback = waitForDungeon(context, controller, "The Infernal Abyss");
        check(call(fallback, "dungeonView") == null && list(fallback, "terrain").isEmpty()
                        && sampleFloor(context, controller, DUNGEON_Y)
                        == MapColor.COLOR_BLUE.calculateARGBColor(MapColor.Brightness.NORMAL),
                "A dungeon without a pre-rendered template still draws the explored floor");
    }

    private static void enterBandit(ClientGameTestContext context, TestSingleplayerContext world, String dimension) {
        enter(context, world, dimension, DUNGEON_Y);
        world.getServer().runCommand("tellraw @a {text:\"You have entered The Bandit Trove.\"}");
    }

    private static void chooseFloor(ClientGameTestContext context, Screen atlas, String... labels) {
        clickAction(context, atlas, "Dungeon floors", "Floors");
        clickAction(context, atlas, labels);
    }

    private static void waitForView(ClientGameTestContext context, Screen atlas, String expected) {
        context.waitFor(client -> expected.equals(view(field(atlas, "layer"))), 160);
    }

    private static Object waitForLiveView(ClientGameTestContext context, Object controller, String expected) {
        context.waitFor(client -> {
            Object live = call(controller, "liveLayer");
            return live != null && "@dungeon".equals(call(live, "packId")) && expected.equals(view(live));
        }, 160);
        return context.computeOnClient(client -> call(controller, "liveLayer"));
    }

    private static Object view(Object layer) {
        Object metadata = layer == null ? null : call(layer, "dungeonView");
        return metadata == null ? null : call(metadata, "view");
    }

    private static void reload(ClientGameTestContext context, Object controller, boolean present) {
        context.getInput().pressKey(InputConstants.KEY_F8);
        context.waitFor(client -> present == list(controller, "packs").stream().anyMatch(pack -> PACK_ID.equals(call(pack, "id"))), 300);
        context.waitTicks(8);
    }

    private static void checkColor(ClientGameTestContext context, String screenshot, int color, String description)
            throws Exception {
        context.waitTicks(20);
        check(hasColor(context.takeScreenshot(screenshot), color, 200), description);
    }

    private static Path writePack() throws Exception {
        Path packs = FabricLoader.getInstance().getConfigDir().resolve("dungeonrealmsmap").resolve("packs");
        Files.createDirectories(packs);
        Path fixture = packs.resolve("smoke-dungeon-atlas.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(fixture))) {
            writeJson(zip, "pack.json", """
                    {"schemaVersion":1,"id":"dungeon-atlas","name":"Synthetic dungeon interiors"}
                    """);
            writeJson(zip, "terrain.json", """
                    {"maps":[
                      {"id":"bandit-lower","name":"The Bandit Trove","dimension":"minecraft:overworld",
                       "bounds":{"x1":-320,"z1":340,"x2":-176,"z2":484},
                       "dungeon":{"id":"bandit_trove","view":"lower","label":"Lower floor",
                                  "default":true,"archived":false,"minY":-64,"maxY":-55},
                       "tiles":[{"path":"lower.png","x1":-320,"z1":340,"x2":-176,"z2":484,"width":16,"height":16}]},
                      {"id":"bandit-upper","name":"The Bandit Trove","dimension":"minecraft:overworld",
                       "bounds":{"x1":-320,"z1":340,"x2":-176,"z2":484},
                       "dungeon":{"id":"bandit_trove","view":"upper","label":"Upper floor",
                                  "default":false,"archived":false,"minY":-54,"maxY":-45},
                       "tiles":[{"path":"upper.png","x1":-320,"z1":340,"x2":-176,"z2":484,"width":16,"height":16}]}
                    ]}
                    """);
            writeJson(zip, "features.json", """
                    {"categories":[{"id":"dungeon-objective-use","name":"Hand-in points","icon":"key"}],
                     "points":[{"mapId":"bandit-lower","id":"locked-gate","name":"Locked Gate",
                                "category":"dungeon-objective-use","x":-240.5,"y":-59,"z":412.5,
                                "description":"Use the Fixture Key here.",
                                "handIn":{"items":["fixture_key"],"trigger":"hopper"}},
                               {"mapId":"bandit-lower","id":"fixture-pedestal","name":"Fixture Pedestal",
                                "category":"dungeon-objective-use","x":-230.5,"y":-59,"z":412.5,
                                "description":"Place an eye here.",
                                "handIn":{"items":["fixture_red_key","fixture_blue_key"],"trigger":"pedestal"}}]}
                    """);
            writeTile(zip, "lower.png", LOWER_COLOR);
            writeTile(zip, "upper.png", UPPER_COLOR);
        }
        return fixture;
    }

    private static void writeJson(ZipOutputStream zip, String name, String json) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(json.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static void writeTile(ZipOutputStream zip, String name, int color) throws Exception {
        BufferedImage tile = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < tile.getHeight(); y++) {
            for (int x = 0; x < tile.getWidth(); x++) {
                tile.setRGB(x, y, 0xff000000 | color);
            }
        }
        zip.putNextEntry(new ZipEntry(name));
        ImageIO.write(tile, "PNG", zip);
        zip.closeEntry();
    }
}
