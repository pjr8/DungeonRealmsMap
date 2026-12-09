package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.HUD_FRAME;
import static net.dungeonrealms.smoke.AtlasTestUi.atlasCaptions;
import static net.dungeonrealms.smoke.AtlasTestUi.atlasPlan;
import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.closeAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.findAction;
import static net.dungeonrealms.smoke.AtlasTestUi.hasColor;
import static net.dungeonrealms.smoke.AtlasTestUi.hasTerrainOnLeft;
import static net.dungeonrealms.smoke.AtlasTestUi.inputSearch;
import static net.dungeonrealms.smoke.AtlasTestUi.list;
import static net.dungeonrealms.smoke.AtlasTestUi.move;
import static net.dungeonrealms.smoke.AtlasTestUi.openAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.requireAction;
import static net.dungeonrealms.smoke.AtlasTestUi.screenMatches;
import static net.dungeonrealms.smoke.AtlasTestUi.search;
import static net.dungeonrealms.smoke.AtlasTestUi.setGui;
import static net.dungeonrealms.smoke.AtlasTestUi.teleport;

import com.mojang.blaze3d.platform.InputConstants;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;

/** Exercises the shipped atlas and HUD in an isolated DungeonRealms-named world. */
public final class MapVerification implements FabricClientGameTest {
    private static final String DUNGEON = "The Bandit Trove";
    private static final String DUNGEON_CATEGORY = "dungeon_entrances";
    private static final String CUSTOM_WAYPOINT = "Atlas smoke waypoint";

    @Override
    public void runTest(ClientGameTestContext context) {
        check(FabricLoader.getInstance().isModLoaded("dungeonrealmsmap"), "Assembled atlas mod loaded by Fabric");
        setGui(context, 1280, 864, 2);
        try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> {
            settings.setName("DungeonRealms");
            settings.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
            if (!Boolean.getBoolean("drmap.smoke.baseline")) {
                DungeonMapChecks.configureWorld(settings);
            }
        }).create()) {
            world.getServer().runCommand("gamerule minecraft:send_command_feedback false");
            world.getServer().runCommand("time set noon");
            world.getServer().runCommand("weather clear");
            teleport(context, world, -246.5, 90, 412.5, 90);
            if (Boolean.getBoolean("drmap.smoke.baseline")) {
                context.takeScreenshot("baseline-minimap");
                openAtlas(context);
                context.takeScreenshot("baseline-atlas");
                return;
            }
            DungeonMapChecks.verify(context, world);
            AtlasMovementChecks.verify(context, world);
            verifyAtlas(context, world);
        } catch (Exception exception) {
            throw new RuntimeException(exception);
        }
    }

    private static void verifyAtlas(ClientGameTestContext context, TestSingleplayerContext world) throws Exception {
        Path north = context.takeScreenshot("mainland-minimap");
        check(hasColor(north, HUD_FRAME, 50), "North-up minimap drawn");
        context.getInput().pressKey(InputConstants.KEY_J);
        context.waitTicks(5);
        check(!hasColor(context.takeScreenshot("minimap-hidden"), HUD_FRAME, 50), "J hides the minimap");
        context.getInput().pressKey(InputConstants.KEY_J);

        Screen pannedAtlas = openAtlas(context);
        Object pannedCamera = field(pannedAtlas, "canvas");
        double openingZoom = (double) call(call(pannedCamera, "view"), "zoom");
        context.runOnClient(client -> call(pannedCamera, "focus",
                client.player.getX() + 96, client.player.getZ() - 96, openingZoom, false));
        closeAtlas(context, pannedAtlas);

        Screen screen = openAtlas(context);
        check(context.computeOnClient(client -> {
            Object view = call(field(screen, "canvas"), "view");
            return Math.abs((double) call(view, "centerX") - client.player.getX()) < 0.01
                    && Math.abs((double) call(view, "centerZ") - client.player.getZ()) < 0.01
                    && Math.abs((double) call(view, "zoom") - openingZoom) < 0.001;
        }), "Reopening the atlas centers the player and preserves useful zoom");
        Object layer = field(screen, "layer");
        Object controller = field(screen, "controller");
        Object state = call(controller, "state");
        check(call(layer, "id").equals("mainland"), "Atlas opens on Andalucia");
        EntranceWaypointChecks.verify(controller, layer);
        check(list(layer, "points").size() >= 70 && list(layer, "regions").size() >= 84,
                "Bundled point and region data present");
        check(!list(layer, "terrain").isEmpty(), "Bundled multilayer terrain present");
        Path overview = context.takeScreenshot("mainland-atlas");
        check(hasTerrainOnLeft(overview), "Terrain visible beneath left edge of atlas");
        check(field(screen, "drawer").toString().equals("CLOSED"), "Atlas opens with the drawer closed");
        List<?> captions = context.computeOnClient(client -> atlasCaptions(controller));
        check(captions.stream().anyMatch(caption -> "Cyrennica".equals(call(caption, "text"))),
                "Cyrennica appears as a direct map label");
        Object quietPlan = context.computeOnClient(client -> atlasPlan(controller));
        check(list(quietPlan, "terrain").size() < list(layer, "terrain").size(),
                "Atlas limits the render plan to terrain touching the camera");
        move(context, screen.width * 0.43, screen.height * 0.63);
        context.waitTicks(5);
        check(context.computeOnClient(client -> atlasPlan(controller)) == quietPlan,
                "Moving the cursor without panning reuses the render plan");
        Object overviewView = call(field(screen, "canvas"), "view");
        double startX = (double) call(overviewView, "centerX");
        move(context, screen.width * 0.41, screen.height * 0.52);
        context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
        move(context, screen.width * 0.51, screen.height * 0.55);
        context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(5);
        Object panned = call(field(screen, "canvas"), "view");
        check(Math.abs((double) call(panned, "centerX") - startX) > 20, "Dragging pans the map");
        clickAction(context, screen, "Fit map");
        context.waitTicks(18);
        context.takeScreenshot("mainland-atlas-fit");
        TerritoryChecks.verifyMainland(context, screen, controller, layer, state);
        ServiceMarkerChecks.verify(context, screen, controller, layer, state);
        NearbyServiceSearchChecks.verify(context, world, screen, controller);
        MarkerOverlapChecks.verify(context, screen, controller, layer, state);
        clickAction(context, screen, "Locate player");
        context.waitFor(client -> {
            Object centered = call(field(screen, "canvas"), "view");
            return Math.abs((double) call(centered, "centerX") - client.player.getX()) < 3;
        }, 120);
        check(true, "Locate player recenters the map");

        clickAction(context, screen, "Filters");
        Path filtered = context.takeScreenshot("atlas-filters");
        check(hasTerrainOnLeft(filtered), "Opening filters leaves the left map visible");
        boolean before = (boolean) call(state, "visible", layer, DUNGEON_CATEGORY);
        clickAction(context, screen, "Dungeon entrances");
        check((boolean) call(state, "visible", layer, DUNGEON_CATEGORY) != before, "Entrance filter switched off");
        search(context, screen, "bandit trove", DUNGEON, false);
        context.takeScreenshot("atlas-hidden-category-preview");
        check(!(boolean) call(state, "visible", layer, DUNGEON_CATEGORY),
                "Search previews filtered locations without changing filters");
        clickAction(context, screen, "Close panel");
        clickAction(context, screen, "Filters");
        clickAction(context, screen, "Dungeon entrances");
        check((boolean) call(state, "visible", layer, DUNGEON_CATEGORY) == before, "Entrance filter restored");
        clickAction(context, screen, "Filters");

        clickAction(context, screen, "Settings");
        boolean labels = (boolean) call(state, "labels");
        clickAction(context, screen, "Map labels");
        check((boolean) call(state, "labels") != labels, "Map label preference toggles from settings");
        check(context.computeOnClient(client -> atlasCaptions(controller).isEmpty()),
                "Label toggle suppresses captions in the actual renderer");
        clickAction(context, screen, "Map labels");
        clickAction(context, screen, "Settings");
        search(context, screen, "Cyrennica", "Cyrennica", true);
        context.waitTicks(12);
        context.takeScreenshot("atlas-city-search");
        clickAction(context, screen, "Close panel");
        Object view = call(field(screen, "canvas"), "view");
        double startZoom = (double) call(view, "zoom");
        move(context, screen.width * 0.47, screen.height * 0.56);
        context.getInput().scroll(2.0);
        context.waitTicks(8);
        Object zoomed = call(field(screen, "canvas"), "view");
        check((double) call(zoomed, "zoom") > startZoom, "Mouse wheel zooms the map");
        context.takeScreenshot("atlas-city-detail");

        EliteLootChecks.verifyEliteLoot(context, screen);
        verifyCaptionStreaks(context, screen, controller);

        search(context, screen, "infernal abyss", "The Infernal Abyss", false);
        clickAction(context, screen, "Navigate", "Navigate to", "Go");
        Object abyss = call(state, "activeWaypoint", layer);
        check(abyss != null && Double.valueOf(-300.5).equals(call(abyss, "x"))
                        && Integer.valueOf(-22).equals(call(abyss, "y"))
                        && Double.valueOf(-475.5).equals(call(abyss, "z")),
                "Navigating to the Infernal Abyss targets the underground portal approach");

        search(context, screen, "bandit trove", DUNGEON, true);
        Object feature = field(screen, "selectedFeature");
        String featureId = (String) call(feature, "id");
        context.takeScreenshot("atlas-selected-feature");
        clickAction(context, screen, "Favorite", "Star", "Add favorite");
        clickAction(context, screen, "Mark complete", "Completed", "Done");
        check((boolean) call(state, "favorite", layer, featureId), "POI favorite saves");
        check((boolean) call(state, "completed", layer, featureId), "POI completion saves");
        clickAction(context, screen, "Navigate", "Navigate to", "Go");
        Object waypoint = call(state, "activeWaypoint", layer);
        check(waypoint != null && call(waypoint, "name").equals(DUNGEON), "Detail action activates navigation");
        closeAtlas(context, screen);
        context.takeScreenshot("mainland-navigation");
        AtlasNavigationChecks.verifyTemporaryAndRoute(context, world, layer, controller, state, waypoint);
        DeathWaypointChecks.verify(context, world, layer, controller, state, waypoint);
        ChatCoordinateChecks.verify(context, world, controller, state, layer, waypoint);
        EliteHudChecks.verify(context, world, state);

        setGui(context, 1280, 720, 4);
        check(context.computeOnClient(client -> client.getWindow().getGuiScale()) == 4, "Effective GUI scale 4");
        check(hasColor(context.takeScreenshot("minimap-compact"), HUD_FRAME, 50),
                "North-up navigation visible at compact GUI size");
        context.runOnClient(client -> {
            call(state, "setHudPosition", "bottom_right");
            call(state, "setRotate", true);
        });
        context.waitTicks(8);
        check(hasColor(context.takeScreenshot("minimap-rotating-compact"), HUD_FRAME, 50),
                "Rotating navigation visible at compact GUI size");

        context.getInput().pressKey(InputConstants.KEY_BACKSPACE);
        context.waitTicks(5);
        check(call(state, "activeWaypoint", layer) == null, "Backspace clears active navigation");
        Screen compact = openAtlas(context);
        context.takeScreenshot("atlas-compact");
        clickAction(context, compact, "Pins", "Waypoints");
        clickAction(context, compact, "New waypoint", "Add waypoint", "+ New waypoint");
        context.waitFor(client -> screenMatches(client.gui.screen(), "WaypointEditorScreen"));
        for (int key = 0; key < 12; key++) {
            context.getInput().pressKey(InputConstants.KEY_BACKSPACE);
        }
        context.getInput().typeChars(CUSTOM_WAYPOINT);
        context.takeScreenshot("waypoint-editor");
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        context.waitFor(client -> screenMatches(client.gui.screen(), "MapScreen"));
        waypoint = call(state, "activeWaypoint", layer);
        check(waypoint != null && call(waypoint, "name").equals(CUSTOM_WAYPOINT), "Custom waypoint editor saves");
        compact = context.computeOnClient(client -> client.gui.screen());
        clickAction(context, compact, "Remove", "Remove waypoint");
        check(call(state, "activeWaypoint", layer) == null, "Custom waypoint deletes");

        clickAction(context, compact, "Worlds", "World", "Andalucia");
        clickAction(context, compact, "Avalon");
        Object avalon = field(compact, "layer");
        check(call(avalon, "id").equals("avalon"), "Avalon available from the compact world picker");
        check(!list(avalon, "terrain").isEmpty() && !list(avalon, "points").isEmpty(), "Avalon tiles and landmarks");
        context.waitTicks(18);
        context.takeScreenshot("avalon-atlas-compact");
        Object avalonCamera = field(compact, "canvas");
        double compactZoom = (double) call(call(avalonCamera, "view"), "zoom");
        double compactFit = (double) call(avalonCamera, "fitZoom");
        setGui(context, 1280, 864, 2);
        double desktopZoom = (double) call(call(avalonCamera, "view"), "zoom");
        double desktopFit = (double) call(avalonCamera, "fitZoom");
        check(desktopZoom > compactZoom * 1.5
                        && Math.abs(desktopZoom / desktopFit - compactZoom / compactFit) < 0.03,
                "Avalon preserves its map-to-viewport scale when resizing to desktop");
        context.takeScreenshot("avalon-atlas");
        clickAction(context, compact, "Worlds");
        clickAction(context, compact, "Andalucia");
        inputSearch(context, compact, "Z -3371 X -1295 Y 78");
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        Screen atlas = compact;
        context.waitFor(client -> field(atlas, "coordinateTarget") != null, 160);
        Object destination = field(compact, "coordinateTarget");
        check(call(field(compact, "layer"), "id").equals("avalon")
                && (double) call(destination, "x") == -1295 && (double) call(destination, "z") == -3371
                && (int) call(destination, "y") == 78, "Labeled coordinate search resolves across map layers");
        context.takeScreenshot("atlas-coordinate-search");
        ClipboardLocationChecks.verify(context, compact, state);
        closeAtlas(context, compact);

        context.runOnClient(client -> {
            call(state, "setHudPosition", "top_right");
            call(state, "setRotate", false);
        });
        teleport(context, world, -1295.5, 193, -3371.5, 0);
        context.waitFor(client -> {
            Object live = call(controller, "liveLayer");
            return live != null && "avalon".equals(call(live, "id"));
        }, 300);
        context.waitTicks(10);
        check(hasColor(context.takeScreenshot("avalon-minimap"), HUD_FRAME, 50), "Avalon minimap follows player");
        AvalonChecks.verifyImpaGate(context, world, controller, state);
        CustomPackChecks.verifyPack(context, controller, state, layer, featureId);
    }

    private static void verifyCaptionStreaks(ClientGameTestContext context, Screen screen,
                                             Object controller) throws Exception {
        if (findAction(context, screen, "Clear search") != null) {
            clickAction(context, screen, "Clear search");
            if ((boolean) field(screen, "searchOpen")) {
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            }
        }
        exerciseCaptions(context, screen, controller, "caption-stress-desktop");
        setGui(context, 1280, 720, 4);
        exerciseCaptions(context, screen, controller, "caption-stress-compact");
        setGui(context, 1280, 864, 2);
        exerciseCaptions(context, screen, controller, "caption-stress-restored");
    }

    private static void exerciseCaptions(ClientGameTestContext context, Screen screen, Object controller,
                                          String frame) throws Exception {
        clickAction(context, screen, screen.width < 400 ? "Fit map" : "Locate player");
        context.waitTicks(16);
        for (int index = 0; index < 4; index++) {
            int direction = index % 2 == 0 ? 1 : -1;
            move(context, screen.width * 0.46, screen.height * 0.54);
            context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
            move(context, screen.width * (0.46 + direction * 0.08), screen.height * (0.54 - direction * 0.04));
            context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
            context.getInput().scroll(direction);
            context.waitTicks(3);
        }
        List<?> captions = context.computeOnClient(client -> atlasCaptions(controller));
        if (screen.width < 400 && captions.isEmpty()) {
            clickAction(context, screen, "Locate player");
            context.waitTicks(10);
            captions = context.computeOnClient(client -> atlasCaptions(controller));
        }
        // Avoid counting the deliberately dark hover outline of a territory as a caption artifact.
        var close = requireAction(context, screen, "Close atlas");
        move(context, close.centerX(), close.centerY());
        context.waitTicks(4);
        Path shot = context.takeScreenshot(frame);
        check(captions.size() >= (screen.width < 400 ? 1 : 2), frame + " exercises visible map captions");
        check(!DiagonalStreakCheck.hasStreaks(shot), frame + " has no long parallel dark streaks");
    }
}
