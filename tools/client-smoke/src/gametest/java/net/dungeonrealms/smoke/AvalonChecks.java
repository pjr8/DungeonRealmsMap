package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.HUD_FRAME;
import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.closeAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.findAction;
import static net.dungeonrealms.smoke.AtlasTestUi.hasColor;
import static net.dungeonrealms.smoke.AtlasTestUi.list;
import static net.dungeonrealms.smoke.AtlasTestUi.move;
import static net.dungeonrealms.smoke.AtlasTestUi.openAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.search;
import static net.dungeonrealms.smoke.AtlasTestUi.teleport;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.Screen;

/** Checks the live Avalon view and migration from historic Impa waypoints. */
final class AvalonChecks {
    private static final String IMPA = "Impa, The Impaler";
    private static final String IMPA_FEATURE = "avalon.elite.impa-the-impaler";
    private static final String CUSTOM_AVALON_PIN = "6e1f840d-2ff0-435b-a8e4-df19fdca966c";
    private static final double IMPA_X = -1055;
    private static final double IMPA_Y = 105;
    private static final double IMPA_Z = -3636;
    private static final String THRONE_FEATURE = "avalon.named.impa-s-throne";

    private AvalonChecks() {}

    static void verifyImpaGate(ClientGameTestContext context, TestSingleplayerContext world,
                                       Object controller, Object state) throws Exception {
        Object avalon = call(controller, "liveLayer");
        Object pack = call(controller, "livePack");
        Object impa = findById(list(avalon, "points"), IMPA_FEATURE);
        check(IMPA.equals(call(impa, "name")) && atCoordinates(impa, IMPA_X, IMPA_Y, IMPA_Z),
                "Avalon's Impa marker is at the verified elite spawn");
        check(list(avalon, "points").stream().noneMatch(point -> THRONE_FEATURE.equals(call(point, "id"))),
                "Bundle omits the stale standalone Throne landmark");
        boolean terrainCovered = hasGateTerrain(pack, avalon, IMPA_X, IMPA_Z);
        Object generated = call(state, "activeWaypoint", avalon);
        Object custom = findById((List<?>) call(state, "waypoints", avalon), CUSTOM_AVALON_PIN);

        teleport(context, world, IMPA_X - 12, IMPA_Y, IMPA_Z + 7, 0);
        check(hasColor(context.takeScreenshot("impa-gate-minimap"), HUD_FRAME, 50),
                "Minimap renders near Impa's actual gate");
        Screen screen = openAtlas(context);
        search(context, screen, "Impa, The Impaler", IMPA, false);
        boolean navigationVisible = IMPA_FEATURE.equals(call(field(screen, "selectedFeature"), "id"))
                && findAction(context, screen, "Stop navigation") != null;
        context.waitTicks(12);
        Object view = call(field(screen, "canvas"), "view");
        move(context, (double) call(view, "screenX", IMPA_X, IMPA_Z),
                (double) call(view, "screenY", IMPA_X, IMPA_Z));
        context.getInput().scroll(2);
        context.waitTicks(12);
        move(context, screen.width * 0.46, screen.height * 0.8);
        context.takeScreenshot("impa-gate-atlas");
        closeAtlas(context, screen);

        check(terrainCovered, "Bundled Avalon terrain covers the elite spawn and its vicinity");
        check(generated != null && ("poi:" + IMPA_FEATURE).equals(call(generated, "id"))
                        && IMPA.equals(call(generated, "name"))
                        && "elite".equals(call(generated, "icon")) && (int) call(generated, "color") == -895386
                        && atCoordinates(generated, IMPA_X, IMPA_Y, IMPA_Z),
                "Legacy active Impa waypoint follows the corrected destination");
        Object savedThrone = findById((List<?>) call(state, "waypoints", avalon), "poi:" + THRONE_FEATURE);
        check("Impa's Throne".equals(call(savedThrone, "name"))
                        && "named".equals(call(savedThrone, "icon")) && (int) call(savedThrone, "color") == -1193026
                        && atCoordinates(savedThrone, IMPA_X, IMPA_Y, IMPA_Z),
                "Legacy saved Throne waypoint follows the public Impa encounter");
        check(atCoordinates(custom, -1081.5, 112, -3489.5)
                        && "Custom coordinates fixture".equals(call(custom, "name"))
                        && "waypoint".equals(call(custom, "icon")) && (int) call(custom, "color") == -6579361,
                "Migration preserves the custom pin at the old coordinates");
        check(navigationVisible, "Impa's visible marker and restored active navigation refer to the same target");
    }

    private static boolean hasGateTerrain(Object pack, Object avalon, double markerX, double markerZ) throws Exception {
        List<?> tiles = list(avalon, "terrain");
        Map<Object, BufferedImage> images = new HashMap<>();
        int opaque = 0;
        boolean centerOpaque = false;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                double x = markerX + dx;
                double z = markerZ + dz;
                for (Object tile : tiles) {
                    Object bounds = call(tile, "bounds");
                    double left = (int) call(bounds, "minX");
                    double top = (int) call(bounds, "minZ");
                    double width = (int) call(bounds, "width");
                    double height = (int) call(bounds, "height");
                    if (x < left || z < top || x >= left + width || z >= top + height) {
                        continue;
                    }
                    BufferedImage image = images.get(tile);
                    if (image == null) {
                        try (InputStream png = (InputStream) call(pack, "open", call(tile, "path"))) {
                            image = ImageIO.read(png);
                        }
                        images.put(tile, image);
                    }
                    int column = (int) ((x - left) * image.getWidth() / width);
                    int row = (int) ((z - top) * image.getHeight() / height);
                    if ((image.getRGB(column, row) >>> 24) >= 128) {
                        opaque++;
                        centerOpaque |= dx == 0 && dz == 0;
                    }
                    break;
                }
            }
        }
        return centerOpaque && opaque >= 7;
    }

    private static boolean atCoordinates(Object item, double x, double y, double z) {
        Object height = call(item, "y");
        return height instanceof Number number && number.doubleValue() == y
                && ((Number) call(item, "x")).doubleValue() == x
                && ((Number) call(item, "z")).doubleValue() == z;
    }

    private static Object findById(List<?> objects, String id) {
        return objects.stream().filter(object -> id.equals(call(object, "id"))).findFirst()
                .orElseThrow(() -> new AssertionError("Missing map entry " + id));
    }
}
