package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.atlasPlan;
import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.click;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.findAction;
import static net.dungeonrealms.smoke.AtlasTestUi.list;
import static net.dungeonrealms.smoke.AtlasTestUi.move;
import static net.dungeonrealms.smoke.AtlasTestUi.requireAction;
import static net.dungeonrealms.smoke.AtlasTestUi.search;
import static net.dungeonrealms.smoke.AtlasTestUi.setGui;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import javax.imageio.ImageIO;
import net.dungeonrealms.smoke.AtlasTestUi.RenderedAction;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Verifies the actual item sprites, published labels and the custom-pack loot UI. */
final class EliteLootChecks {
    private static final String RAGNAR = "Ragnar, The Commander";
    private static final String RAGNAR_LEVEL = "Lv. 48";
    private static final String RAGNAR_FEATURE = "mainland.elite.ragnar-the-commander";
    private static final String RAGNAR_PIN = "poi:" + RAGNAR_FEATURE;
    private static final String IRONCLAD = "Ironclad Walkers";
    private static final String FEARSTRIKER = "Fearstriker";
    private static final String CUSTOM_ELITE = "Fixture Vault Guard";
    private static final String CUSTOM_ITEM = "Fixture Iron Boots";

    private EliteLootChecks() {}

    static void verifyCustomLoot(ClientGameTestContext context, Screen screen) {
        setGui(context, 1280, 720, 4);
        search(context, screen, "fixture vault guard", CUSTOM_ELITE, false);
        check(overviewText(context, screen).stream().noneMatch(text -> text.matches("Lv\\. [0-9]+")),
                "The custom loot overview has no unverified elite level");
        Object point = field(screen, "selectedFeature");
        Object item = list(point, "gear").getFirst();
        check(list(item, "stats").contains("HP: +100–150") && list(point, "otherLoot").size() == 5,
                "Local custom pack still accepts authored numeric rolls and secondary drops");
        Object loot = field(screen, "loot");
        clickAction(context, screen, "Inspect " + CUSTOM_ITEM);
        check(CUSTOM_ITEM.equals(call(call(loot, "gear"), "name")),
                "Compact custom gear opens the expected rolls");
        check(findAction(context, screen, "Navigate") != null, "Navigation stays visible beside compact stat rolls");
        context.takeScreenshot("custom-loot-compact-rolls");
        int previous = (int) field(screen, "drawerScroll");
        scrollLoot(context, screen, -5);
        check((int) field(screen, "drawerScroll") > previous, "Compact stat rolls scroll inside the drawer");
        context.takeScreenshot("custom-loot-compact-last-rolls");
        clickAction(context, screen, "Back to loot");
        check(call(loot, "gear") == null, "Compact Back to loot restores the gear overview");

        revealOtherDrops(context, screen, -2);
        clickAction(context, screen, "Other drops (5)");
        check((boolean) field(loot, "otherExpanded"), "Compact secondary drop list expands");
        scrollLoot(context, screen, -10);
        check((int) field(screen, "drawerScroll") == (int) field(screen, "maxDrawerScroll"),
                "Compact secondary drop list can scroll to the last entry");
        context.takeScreenshot("custom-loot-compact-other-drops");
        revealOtherDrops(context, screen, 1);
        clickAction(context, screen, "Other drops (5)");
        check(!(boolean) field(loot, "otherExpanded"), "Compact secondary drop list collapses");
        clickAction(context, screen, "Close panel");
    }

    private static void revealOtherDrops(ClientGameTestContext context, Screen screen, int direction) {
        for (int attempt = 0; attempt < 5 && findAction(context, screen, "Other drops (5)") == null; attempt++) {
            scrollLoot(context, screen, direction);
        }
    }

    private static void scrollLoot(ClientGameTestContext context, Screen screen, int amount) {
        double[] center = context.computeOnClient(client -> {
            Object panel = call(screen, "drawerBounds", call(screen, "layout"));
            return new double[] { (int) call(panel, "centerX"), (int) call(panel, "centerY") };
        });
        move(context, center[0], center[1]);
        context.getInput().scroll(amount);
        context.waitTicks(4);
    }

    static void verifyEliteLoot(ClientGameTestContext context, Screen screen) throws Exception {
        search(context, screen, "Blayshan", "Blayshan, The Naga", false);
        check(overviewText(context, screen).contains("Lv. 78"),
                "Blayshan's overview renders his exact level of 78");
        context.takeScreenshot("elite-level-blayshan");

        search(context, screen, "Fearstriker", RAGNAR, false);
        Object ragnar = field(screen, "selectedFeature");
        verifyRagnarDrops(ragnar);
        check(overviewText(context, screen).contains(RAGNAR_LEVEL),
                "Ragnar's overview renders his exact level of 48");
        check(findAction(context, screen, "Other drops") == null,
                "Bundled gear does not display unpublished reward lists");
        Object loot = field(screen, "loot");
        List<?> gear = list(ragnar, "gear");
        boolean iconsMatch = context.computeOnClient(client -> {
            ItemStack boots = (ItemStack) call(loot, "itemFor", gear.get(0));
            ItemStack weapon = (ItemStack) call(loot, "itemFor", gear.get(1));
            return boots.is(Items.IRON_BOOTS) && weapon.is(Items.IRON_SHOVEL);
        });
        check(iconsMatch, "Loot renderer resolves native boot and shovel ItemStacks");

        check(findAction(context, screen, "Favorite") != null && findAction(context, screen, "Done") != null
                        && findAction(context, screen, "Navigate") != null
                        && findAction(context, screen, "Copy coordinates") != null,
                "Elite loot keeps destination actions available");
        RenderedAction bootRow = requireAction(context, screen, "Inspect " + IRONCLAD);
        RenderedAction weaponRow = requireAction(context, screen, "Inspect " + FEARSTRIKER);
        move(context, screen.width * 0.45, screen.height * 0.65);
        Path overview = context.takeScreenshot("elite-loot-ragnar");
        check(hasLootIconPixels(overview, screen, bootRow) && hasLootIconPixels(overview, screen, weaponRow),
                "Gear rows render both item silhouettes");

        clickAction(context, screen, "Inspect " + IRONCLAD);
        requireAction(context, screen, "Back to loot");
        check(IRONCLAD.equals(call(call(loot, "gear"), "name")), "Ironclad row opens the expected inspector");
        move(context, screen.width * 0.45, screen.height * 0.65);
        context.takeScreenshot("elite-loot-ironclad-stats");
        clickAction(context, screen, "Back to loot");
        clickAction(context, screen, "Inspect " + FEARSTRIKER);
        requireAction(context, screen, "Back to loot");
        check(FEARSTRIKER.equals(call(call(loot, "gear"), "name")), "Fearstriker row opens the expected inspector");
        move(context, screen.width * 0.45, screen.height * 0.65);
        context.takeScreenshot("elite-loot-fearstriker-stats");
        clickAction(context, screen, "Back to loot");
        check(findAction(context, screen, "Inspect " + IRONCLAD) != null,
                "Back from item rolls restores the elite gear list");
        verifyRagnarTracked(context, screen, ragnar);
    }

    private static void verifyRagnarTracked(ClientGameTestContext context, Screen screen, Object ragnar) {
        Object controller = field(screen, "controller");
        Object state = call(controller, "state");
        Object layer = field(screen, "layer");
        clickAction(context, screen, "Navigate");
        check(RAGNAR_PIN.equals(call(call(state, "activeWaypoint", layer), "id")),
                "Navigating to the named elite creates the canonical pin");
        requireAction(context, screen, "Stop navigation");
        requireAction(context, screen, "Inspect " + IRONCLAD);
        clickAction(context, screen, "Close panel");

        context.runOnClient(client -> {
            call(screen, "suspendFollowing");
            call(field(screen, "canvas"), "focus", call(ragnar, "x"), call(ragnar, "z"), 0.65, false);
        });
        context.waitFor(client -> {
            Object plan = atlasPlan(controller);
            Object canvasView = call(field(screen, "canvas"), "view");
            return canvasView.equals(call(plan, "view")) && trackedMarker(plan) != null;
        }, 80);
        double[] center = context.computeOnClient(client -> {
            Object plan = atlasPlan(controller);
            Object marker = trackedMarker(plan);
            Object bounds = call(marker, "bounds");
            double x = ((int) call(bounds, "left") + (int) call(bounds, "right")) / 2.0;
            double y = ((int) call(bounds, "top") + (int) call(bounds, "bottom")) / 2.0;
            Object pin = call(call(controller, "renderer"), "hitPin", layer, state, call(plan, "view"), x, y);
            check(pin != null && RAGNAR_PIN.equals(call(pin, "id"))
                            && !(boolean) call(screen, "overlayCovers", x, y),
                    "Active elite hit area resolves to the waypoint on the map");
            Object mapped = call(screen, "waypointLootPoint", pin);
            check(mapped != null && RAGNAR_FEATURE.equals(call(mapped, "id")),
                    "The canonical elite waypoint resolves to its loot point");
            return new double[] {x, y};
        });
        move(context, center[0], center[1]);
        context.waitFor(client -> {
            var window = client.getWindow();
            return Math.abs(client.mouseHandler.getScaledXPos(window) - center[0]) < 1
                    && Math.abs(client.mouseHandler.getScaledYPos(window) - center[1]) < 1;
        }, 40);
        click(context, center[0], center[1]);
        context.takeScreenshot("elite-loot-active-marker");
        checkTrackedLoot(context, screen, "Clicking the active elite marker reopens its gear panel");
        clickAction(context, screen, "Inspect " + IRONCLAD);
        Object loot = field(screen, "loot");
        check(IRONCLAD.equals(call(call(loot, "gear"), "name")),
                "Tracked elite marker still opens published gear stats");
        clickAction(context, screen, "Back to loot");

        clickAction(context, screen, "Close panel");
        clickAction(context, screen, "Pins");
        clickAction(context, screen, RAGNAR);
        checkTrackedLoot(context, screen, "Selecting the active elite in Pins also shows loot");
        clickAction(context, screen, "Stop navigation");
        check(call(state, "activeWaypoint", layer) == null && findAction(context, screen, "Navigate") != null
                        && findAction(context, screen, "Inspect " + FEARSTRIKER) != null,
                "Stopping navigation keeps the elite gear panel open");
        clickAction(context, screen, "Manage waypoint");
        requireAction(context, screen, "Edit", "Edit waypoint");
        clickAction(context, screen, "Remove", "Remove waypoint");
        List<?> saved = (List<?>) call(state, "waypoints", layer);
        check(saved.stream().noneMatch(pin -> RAGNAR_PIN.equals(call(pin, "id"))),
                "Named elite pins remain manageable from the gear panel");
        clickAction(context, screen, "Pins");
    }

    private static void checkTrackedLoot(ClientGameTestContext context, Screen screen, String text) {
        Object selected = field(screen, "selectedFeature");
        check(selected != null && RAGNAR_FEATURE.equals(call(selected, "id")),
                text + " after selecting " + (selected == null ? field(screen, "selectedWaypointId") : call(selected, "id")));
        requireAction(context, screen, "Stop navigation");
        requireAction(context, screen, "Inspect " + IRONCLAD);
        requireAction(context, screen, "Inspect " + FEARSTRIKER);
        check(overviewText(context, screen).contains(RAGNAR_LEVEL),
                "The tracked elite overview still renders Ragnar's level");
    }

    private static List<String> overviewText(ClientGameTestContext context, Screen screen) {
        return context.computeOnClient(client -> {
            GuiRenderState state = new GuiRenderState();
            screen.extractRenderState(new GuiGraphicsExtractor(client, state, -1, -1), -1, -1, 0);
            List<String> lines = new ArrayList<>();
            state.forEachText(entry -> {
                StringBuilder text = new StringBuilder();
                ((FormattedCharSequence) field(entry, "text")).accept((index, style, codepoint) -> {
                    text.appendCodePoint(codepoint);
                    return true;
                });
                lines.add(text.toString());
            });
            return lines;
        });
    }

    private static Object trackedMarker(Object plan) {
        for (Object marker : list(call(plan, "layout"), "markers")) {
            Object waypoint = call(marker, "waypoint");
            if (waypoint != null && RAGNAR_PIN.equals(call(waypoint, "id")) && (boolean) call(marker, "active")) {
                return marker;
            }
        }
        return null;
    }

    private static boolean hasLootIconPixels(Path path, Screen screen, RenderedAction row) throws Exception {
        BufferedImage image = ImageIO.read(path.toFile());
        double scaleX = image.getWidth() / (double) screen.width;
        double scaleY = image.getHeight() / (double) screen.height;
        var shades = new HashSet<Integer>();
        int bright = 0;
        int left = (int) ((row.left() + 4) * scaleX);
        int top = (int) ((row.top() + 4) * scaleY);
        int width = (int) (16 * scaleX);
        int height = (int) (16 * scaleY);
        for (int y = top; y < top + height; y++) {
            for (int x = left; x < left + width; x++) {
                int color = image.getRGB(x, y) & 0xffffff;
                if (((color >> 16) & 0xff) >= 125 && ((color >> 8) & 0xff) >= 125 && (color & 0xff) >= 125) {
                    bright++;
                    shades.add(color);
                }
            }
        }
        return bright >= 12 * scaleX * scaleY && shades.size() >= 3;
    }

    private static void verifyRagnarDrops(Object ragnar) {
        check(RAGNAR_FEATURE.equals(call(ragnar, "id")), "Ragnar elite details selected");
        List<?> gear = list(ragnar, "gear");
        check(gear.size() == 2, "Ragnar lists both named gear drops");
        verifyGear(gear.get(0), IRONCLAD, "feet", Items.IRON_BOOTS,
                "VIT", "STR", "BLOCK", "MOVEMENT SPEED");
        verifyGear(gear.get(1), FEARSTRIKER, "hand", Items.IRON_SHOVEL,
                "PURE DMG", "ACCURACY", "CRUSHING", "vs. PLAYERS");
        check(list(ragnar, "otherLoot").isEmpty(), "Ragnar's bundle contains only public gear information");
    }

    private static void verifyGear(Object gear, String name, String slot, Item icon, String... statNames) {
        Identifier iconId = Identifier.parse((String) call(gear, "icon"));
        check(name.equals(call(gear, "name")) && slot.equals(call(gear, "slot"))
                        && (int) call(gear, "tier") == 3 && BuiltInRegistries.ITEM.getValue(iconId) == icon,
                name + " resolves to its correct Tier 3 item and equipment slot");
        List<?> stats = list(gear, "stats");
        check(stats.equals(List.of(statNames)), name + " shows only the officially published stat names");
    }
}
