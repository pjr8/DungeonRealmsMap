package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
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
import java.util.HashSet;
import java.util.List;
import javax.imageio.ImageIO;
import net.dungeonrealms.smoke.AtlasTestUi.RenderedAction;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Verifies the actual item sprites, published labels and the custom-pack loot UI. */
final class EliteLootChecks {
    private static final String RAGNAR = "Ragnar, The Commander";
    private static final String IRONCLAD = "Ironclad Walkers";
    private static final String FEARSTRIKER = "Fearstriker";
    private static final String CUSTOM_ELITE = "Fixture Vault Guard";
    private static final String CUSTOM_ITEM = "Fixture Iron Boots";

    private EliteLootChecks() {}

    static void verifyCustomLoot(ClientGameTestContext context, Screen screen) {
        setGui(context, 1280, 720, 4);
        search(context, screen, "fixture vault guard", CUSTOM_ELITE, false);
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
        search(context, screen, "Fearstriker", RAGNAR, false);
        Object ragnar = field(screen, "selectedFeature");
        verifyRagnarDrops(ragnar);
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
        clickAction(context, screen, "Close panel");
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
        check("mainland.elite.ragnar-the-commander".equals(call(ragnar, "id")), "Ragnar elite details selected");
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
