package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.hasColor;
import static net.dungeonrealms.smoke.AtlasTestUi.list;
import static net.dungeonrealms.smoke.AtlasTestUi.openAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.search;

import com.mojang.blaze3d.platform.InputConstants;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;

/** Builds a synthetic local pack and exercises its reload and route controls. */
final class CustomPackChecks {
    private static final int FIXTURE_ICON = 0xc561ee;

    private CustomPackChecks() {}

    static void verifyPack(ClientGameTestContext context, Object controller, Object state,
                                   Object mainland, String featureId) throws Exception {
        addTestPack();
        context.getInput().pressKey(InputConstants.KEY_F8);
        context.getInput().pressKey(InputConstants.KEY_F8);
        context.waitFor(client -> list(controller, "packs").size() == 2, 300);
        check(true, "Repeated F8 reload discovers valid custom ZIP");
        check((boolean) call(state, "favorite", mainland, featureId)
                && (boolean) call(state, "completed", mainland, featureId), "Progress survives pack reload");
        Screen screen = openAtlas(context);
        clickAction(context, screen, "Worlds");
        clickAction(context, screen, "Fixture preview overlap");
        check("avalon-overlap".equals(call(field(screen, "layer"), "id")),
                "Local pack can preview a map over the same player coordinates");
        check("dungeonrealms".equals(call(call(controller, "livePack"), "id"))
                        && "avalon".equals(call(call(controller, "liveLayer"), "id")),
                "Bundled Avalon keeps live precedence over a matching custom preview");
        clickAction(context, screen, "Worlds", "World", "Avalon");
        clickAction(context, screen, "Smoke route pack", "Route lab");
        Object routeLayer = field(screen, "layer");
        check(call(routeLayer, "id").equals("route-lab") && list(routeLayer, "routes").size() == 1,
                "Custom route loaded in the atlas");
        search(context, screen, "Smoke Route", "Smoke Route", false);
        clickAction(context, screen, "Track route", "Track");
        check("smoke-route-path".equals(call(controller, "highlightedRoute")), "Route tracking active");
        context.takeScreenshot("custom-route-atlas");
        search(context, screen, "fixture boundary", "Fixture Boundary", false);
        check(list(field(screen, "selectedFeature"), "vertices").size() == 4, "Custom area preserves its vertices");
        context.takeScreenshot("custom-region-atlas");
        search(context, screen, "fixture vault guard", "Fixture Vault Guard", false);
        context.waitTicks(16);
        check(hasColor(context.takeScreenshot("custom-png-icon-atlas"), FIXTURE_ICON, 30),
                "Custom PNG marker renders after the texture upload");
        EliteLootChecks.verifyCustomLoot(context, screen);
    }

    private static void addTestPack() throws Exception {
        Path packs = FabricLoader.getInstance().getConfigDir().resolve("dungeonrealmsmap").resolve("packs");
        Files.createDirectories(packs);
        BufferedImage tile = new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                tile.setRGB(x, y, (x + y) % 2 == 0 ? 0xff253d41 : 0xff455840);
            }
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(tile, "PNG", png);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(packs.resolve("smoke-route.zip")))) {
            put(zip, "pack.json", """
                    {"schemaVersion":1,"id":"smoke-route","name":"Smoke route pack","saves":["DungeonRealms"]}
                    """);
            put(zip, "terrain.json", """
                    {"maps":[{"id":"route-lab","name":"Route lab","dimension":"minecraft:overworld",
                     "bounds":{"x1":-512,"z1":256,"x2":0,"z2":768},
                     "tiles":[{"path":"tile.png","x1":-512,"z1":256,"x2":0,"z2":768,"width":4,"height":4}]},
                     {"id":"avalon-overlap","name":"Fixture preview overlap","dimension":"minecraft:overworld",
                      "bounds":{"x1":-1200,"z1":-3700,"x2":-1000,"z2":-3500},"tiles":[]}]}
                    """);
            put(zip, "features.json", """
                    {"categories":[{"id":"routes","name":"Routes","color":"#AAFF00"},
                     {"id":"elite","name":"Fixture Elites","color":"#FFA550"}],
                     "icons":[{"id":"fixture-marker","path":"fixture-marker.png","width":14,"height":14}],
                     "regions":[{"id":"fixture-boundary","name":"Fixture Boundary","category":"routes",
                     "vertices":[{"x":-500,"z":570},{"x":-440,"z":570},
                     {"x":-440,"z":650},{"x":-500,"z":650}]}],
                     "routes":[{"id":"smoke-route-path","name":"Smoke Route","category":"routes",
                     "vertices":[{"x":-400,"z":400},{"x":-250,"z":500},{"x":-80,"z":360}]}],
                     "points":[{"id":"fixture-vault-guard","name":"Fixture Vault Guard","category":"elite",
                     "x":-240,"y":65,"z":445,"icon":"fixture-marker",
                     "gear":[{"name":"Fixture Iron Boots","tier":3,"slot":"feet",
                     "icon":"minecraft:iron_boots","stats":["Set level 42 · Fixture",
                     "Base roll ranges at the set level (before enchantment)","HP: +100–150",
                     "ARMOR: +2–3%","ENERGY REGEN: +2–4/s","VIT: +11–19","STR: +10–12",
                     "BLOCK: +5–7%","MOVEMENT SPEED: +2–4%"]}],
                     "otherLoot":["Fixture Key","Fixture Voucher","Fixture Trinket","Fixture Scroll","Fixture Pack"] }]}
                    """);
            zip.putNextEntry(new ZipEntry("tile.png"));
            png.writeTo(zip);
            zip.closeEntry();
            BufferedImage marker = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
            for (int y = 1; y < marker.getHeight() - 1; y++) {
                for (int x = 1; x < marker.getWidth() - 1; x++) {
                    marker.setRGB(x, y, 0xff000000 | FIXTURE_ICON);
                }
            }
            zip.putNextEntry(new ZipEntry("fixture-marker.png"));
            ImageIO.write(marker, "PNG", zip);
            zip.closeEntry();
        }
    }

    private static void put(ZipOutputStream zip, String name, String payload) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(payload.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
