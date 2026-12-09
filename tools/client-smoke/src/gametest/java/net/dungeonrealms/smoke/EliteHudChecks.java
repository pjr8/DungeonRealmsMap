package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.setGui;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.ColoredRectangleRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Sends real legacy and resource-pack boss-bar packets and inspects the in-game HUD extraction. */
final class EliteHudChecks {
    private static final String FIXTURE_BAR = "drmap_smoke:elite_loot";
    private static final String UNRELATED = "Active: Smoke Test Boss";
    private static final String SPAWNING = "Spawn Progress: Blayshan, The Naga";
    private static final String ACTIVE = "Active: Ragnar, The Commander";
    private static final String SYLASIA_PROGRESS = "Sylasia - The Mender - 4/100";
    private static final String SYLASIA_ACTIVE = "Active: Sylasia - The Mender";
    private static final String SYLASIA_CARD = """
            {text:"",font:"dungeonrealms:hud",extra:[
            {text:"\uE008\uE026\uE006",color:"#0c9822"},
            {text:"\uE008\uE035",color:"#09a011"},
            {text:"\uE001Sylasia",color:"#09a00d"},
            {text:"\uE01487/100",color:"#09a00f"},
            {text:"\uE008The Mender",color:"#09a907"},
            {text:"\uE024",color:"#0ab022"},
            {text:"\uE018"}]}
            """;
    private static final String SYLASIA_OBJECTIVE = """
            {text:"",font:"dungeonrealms:hud",extra:[
            {text:"\uE008Defeat Sylasia, The Mender",color:"#09a007"},
            {text:"\uE0144/100",color:"#09a00f"}]}
            """;
    private static final String SYLASIA_FIGHT = """
            {text:"",font:"dungeonrealms:hud",extra:[
            {text:"\uE027",color:"#082022"},
            {text:"\uE014\uE08F",color:"#052111"},
            {text:"\uE013Sylasia, The Mender",color:"#05220d"},
            {text:"\uE015Lv 72",color:"#052b07"},
            {text:"\uE002600/600",color:"#05340f"},
            {text:"\uE018"}]}
            """;
    private static final String DROPS = "Possible drops";
    private static final int ATLAS_PANEL_COLOR = 0xf51a2830;
    private static final int ATLAS_PANEL_BORDER = 0xff45616a;
    private static final int ATLAS_PANEL_SHADOW = 0xa3071016;

    private EliteHudChecks() {}

    static void verify(ClientGameTestContext context, TestSingleplayerContext world, Object state) {
        String originalCorner = (String) call(state, "hudPosition");
        try {
            world.getServer().runCommand("bossbar add " + FIXTURE_BAR + " {text:\"" + UNRELATED + "\"}");
            world.getServer().runCommand("bossbar set " + FIXTURE_BAR + " players @a");
            waitForBossBar(context, UNRELATED, true);
            check(context.computeOnClient(client -> !hud(client).has(DROPS)),
                    "An unrelated boss bar does not reveal elite loot");

            renameBar(world, SPAWNING);
            waitForBossBar(context, SPAWNING, true);
            check(context.computeOnClient(client -> {
                Hud frame = hud(client);
                return frame.has(DROPS) && frame.has("Lv. 78") && frame.includes("Thorned")
                        && frame.includes("Leggings") && frame.includes("Wicked") && frame.includes("Axe")
                        && frame.itemModels().containsAll(modelIdentities(client, Items.DIAMOND_LEGGINGS, Items.DIAMOND_AXE));
            }), "Blayshan's spawn progress shows the level, both drop names and both native gear icons");
            context.takeScreenshot("minimap-elite-loot-spawning");

            renameBar(world, ACTIVE);
            waitForBossBar(context, ACTIVE, true);
            check(context.computeOnClient(client -> {
                Hud frame = hud(client);
                return frame.has(DROPS) && frame.has("Lv. 48") && frame.includes("Ironclad")
                        && frame.includes("Walkers") && frame.includes("Fearstriker")
                        && frame.itemModels().containsAll(modelIdentities(client, Items.IRON_BOOTS, Items.IRON_SHOVEL))
                        && !frame.has("Lv. 78");
            }), "The active Ragnar bar replaces the display with his own level and loot");
            context.takeScreenshot("minimap-elite-loot-active");

            context.runOnClient(client -> call(state, "setHudPosition", "bottom_right"));
            check(context.computeOnClient(client -> {
                Hud frame = hud(client);
                return frame.labels().stream().anyMatch(label -> label.text().equals(DROPS)
                        && label.y() > client.getWindow().getGuiScaledHeight() / 3);
            }), "The elite panel follows the minimap to its bottom-right corner");
            context.takeScreenshot("minimap-elite-loot-bottom");
            context.runOnClient(client -> call(state, "setHudPosition", originalCorner));

            context.getInput().pressKey(InputConstants.KEY_J);
            context.waitFor(client -> !(boolean) call(state, "minimap"), 80);
            check(context.computeOnClient(client -> !hud(client).has(DROPS)),
                    "Hiding the minimap also hides elite loot");
            context.getInput().pressKey(InputConstants.KEY_J);
            context.waitFor(client -> (boolean) call(state, "minimap"), 80);

            context.getInput().pressKey(InputConstants.KEY_F1);
            context.waitFor(client -> client.gui.hud.isHidden(), 80);
            check(context.computeOnClient(client -> !hud(client).has(DROPS)),
                    "Hiding the vanilla HUD also hides elite loot");
            context.getInput().pressKey(InputConstants.KEY_F1);
            context.waitFor(client -> !client.gui.hud.isHidden(), 80);

            world.getServer().runCommand("bossbar remove " + FIXTURE_BAR);
            waitForBossBar(context, ACTIVE, false);
            check(context.computeOnClient(client -> !hud(client).has(DROPS)),
                    "Removing the encounter bar clears elite loot");

            verifyModernEliteHud(context, world, state);
        } finally {
            context.runOnClient(client -> call(state, "setHudPosition", originalCorner));
        }
    }

    private static void verifyModernEliteHud(ClientGameTestContext context, TestSingleplayerContext world,
                                             Object state) {
        Predicate<String> sylasiaFight = title -> title.contains("\uE08F") && title.contains("Sylasia, The Mender")
                && title.contains("Lv 72");
        world.getServer().runCommand("bossbar add " + FIXTURE_BAR + " {text:\"" + SYLASIA_PROGRESS + "\"}");
        world.getServer().runCommand("bossbar set " + FIXTURE_BAR + " players @a");
        try {
            waitForBossBar(context, SYLASIA_PROGRESS, true);
            check(context.computeOnClient(EliteHudChecks::showsSylasiaLoot),
                    "Sylasia's current plain spawn-progress bar shows her level and both equipment drops");
            check(context.computeOnClient(client -> hud(client).has("4/100")),
                    "The ordinary spawn-progress bar supplies the exact 4/100 atlas kill count");

            renameBar(world, SYLASIA_ACTIVE);
            waitForBossBar(context, SYLASIA_ACTIVE, true);
            check(context.computeOnClient(EliteHudChecks::showsSylasiaLoot),
                    "Sylasia's current plain active bar keeps her drops visible");
            check(context.computeOnClient(client -> !hud(client).has("4/100")),
                    "Activating the elite clears the previous spawn kill count");

            setBarComponent(world, SYLASIA_OBJECTIVE);
            waitForBossBar(context, title -> title.contains("Defeat Sylasia"), true);
            check(context.computeOnClient(client -> !hud(client).has(DROPS)),
                    "An ordinary server HUD objective mentioning Sylasia does not reveal elite loot");

            setBarComponent(world, SYLASIA_CARD);
            waitForBossBar(context, sylasiaCard("87/100"), true);
            context.takeScreenshot("minimap-elite-loot-sylasia-hud");
            Hud encounter = context.computeOnClient(EliteHudChecks::hud);
            check(encounter.has(DROPS),
                    "Sylasia's resource-pack encounter opens the minimap loot card");
            check(encounter.has("Lv. 72"),
                    "Sylasia's level remains readable in the relocated loot card");
            check(encounter.includes("Fairysilk") && encounter.includes("Robes") && encounter.includes("Earthweaver"),
                    "The resource-pack encounter shows the names of both Sylasia drops");
            check(context.computeOnClient(client -> encounter.itemModels().containsAll(
                            modelIdentities(client, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_HOE))),
                    "The resource-pack encounter shows both Sylasia loot icons");
            check(context.computeOnClient(client -> hud(client).has("87/100")),
                    "The minimap shows Sylasia's exact 87/100 resource-pack kill count");
            check(context.computeOnClient(client -> hud(client).includes("The Bandit Trove")),
                    "The current elite loot card and an active waypoint remain visible together");
            check(context.computeOnClient(EliteHudChecks::keepsServerCardClear),
                    "The desktop minimap panels leave the original resource-pack kill counter unobstructed");

            setBarComponent(world, SYLASIA_CARD.replace("87/100", "94/100"));
            waitForBossBar(context, sylasiaCard("94/100"), true);
            check(context.computeOnClient(client -> {
                Hud frame = hud(client);
                return frame.has("94/100") && !frame.has("87/100");
            }), "The displayed kill count updates in place when the server changes it to 94/100");

            context.runOnClient(client -> call(state, "setHudPosition", "bottom_right"));
            check(context.computeOnClient(client -> hud(client).has("94/100") && keepsServerCardClear(client)),
                    "The bottom-right minimap keeps both kill counters visible");
            check(context.computeOnClient(EliteHudChecks::keepsHotbarClear),
                    "The relocated bottom-right minimap keeps the center hotbar clear");
            context.takeScreenshot("minimap-elite-loot-sylasia-progress-bottom");
            context.runOnClient(client -> call(state, "setHudPosition", "top_right"));
            verifyCompactEliteHud(context);

            setBarComponent(world, SYLASIA_FIGHT);
            waitForBossBar(context, sylasiaFight, true);
            check(context.computeOnClient(EliteHudChecks::showsSylasiaLoot),
                    "Sylasia's current active fight frame keeps her minimap drops visible");
            check(context.computeOnClient(client -> {
                Hud frame = hud(client);
                return !frame.has("94/100") && !frame.has("600/600");
            }), "Entering the fight ends spawn-progress reporting on the minimap");
        } finally {
            world.getServer().runCommand("bossbar remove " + FIXTURE_BAR);
        }
        waitForBossBar(context, sylasiaFight, false);
        check(context.computeOnClient(client -> {
            Hud frame = hud(client);
            return !frame.has(DROPS) && !frame.has("94/100");
        }), "Leaving the resource-pack encounter clears the minimap loot and kill count");
    }

    private static Predicate<String> sylasiaCard(String kills) {
        return title -> title.contains("\uE035") && title.contains("Sylasia")
                && title.contains(kills) && title.contains("The Mender");
    }

    private static void verifyCompactEliteHud(ClientGameTestContext context) {
        setGui(context, 1280, 720, 4);
        try {
            context.takeScreenshot("minimap-elite-loot-sylasia-compact");
            check(context.computeOnClient(client -> client.getWindow().getGuiScaledWidth() == 320
                            && client.getWindow().getGuiScaledHeight() == 180),
                    "The compact encounter fixture uses a 320 by 180 HUD");
            check(context.computeOnClient(client -> {
                Hud frame = hud(client);
                // Leave room for both drop rows and the chat and hotbar beneath them.
                int lowestHeading = client.getWindow().getGuiScaledHeight() - 80;
                return frame.labels().stream().anyMatch(label -> (label.text().equals(DROPS)
                        || label.text().equals("Drops")) && label.y() <= lowestHeading);
            }), "The compact elite loot heading leaves room for the card above chat and the hotbar");
            check(context.computeOnClient(client -> hud(client).itemModels().containsAll(
                            modelIdentities(client, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_HOE))),
                    "The compact minimap keeps both elite drop icons visible");
            check(context.computeOnClient(client -> hud(client).includes("The Bandit")),
                    "The compact minimap keeps the active navigation target readable");
            check(context.computeOnClient(client -> hud(client).has("94/100")),
                    "The compact minimap keeps the exact resource-pack kill count readable");
            check(context.computeOnClient(EliteHudChecks::keepsServerCardClear),
                    "The compact minimap panels leave the original kill counter unobstructed");
        } finally {
            setGui(context, 1280, 864, 2);
        }
    }

    private static boolean showsSylasiaLoot(Minecraft client) {
        Hud frame = hud(client);
        return frame.has(DROPS) && frame.has("Lv. 72") && frame.includes("Fairysilk")
                && frame.includes("Robes") && frame.includes("Earthweaver")
                && frame.itemModels().containsAll(modelIdentities(client, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_HOE));
    }

    private static boolean keepsServerCardClear(Minecraft client) {
        int width = client.getWindow().getGuiScaledWidth();
        // The resource pack anchors the card to the right edge. Its green row byte is 160
        // in SYLASIA_CARD, which maps to screen center + 32, with the count two pixels below the card top.
        int row = client.getWindow().getGuiScaledHeight() / 2 + 32;
        ScreenRectangle card = new ScreenRectangle(width - 132, row - 3, 132, 45);
        return avoidsAtlasPanels(client, card);
    }

    private static boolean keepsHotbarClear(Minecraft client) {
        int width = client.getWindow().getGuiScaledWidth();
        int height = client.getWindow().getGuiScaledHeight();
        ScreenRectangle hotbar = new ScreenRectangle(width / 2 - 91, height - 23, 182, 23);
        return avoidsAtlasPanels(client, hotbar);
    }

    private static boolean avoidsAtlasPanels(Minecraft client, ScreenRectangle obstruction) {
        Hud frame = hud(client);
        return !frame.panels().isEmpty() && frame.panels().stream().noneMatch(obstruction::overlaps);
    }

    private static void renameBar(TestSingleplayerContext world, String title) {
        setBarComponent(world, "{text:\"" + title + "\"}");
    }

    private static void setBarComponent(TestSingleplayerContext world, String component) {
        world.getServer().runCommand("bossbar set " + FIXTURE_BAR + " name " + component.replace("\n", ""));
    }

    private static void waitForBossBar(ClientGameTestContext context, String title, boolean present) {
        waitForBossBar(context, title::equals, present);
    }

    private static void waitForBossBar(ClientGameTestContext context, Predicate<String> titleMatches, boolean present) {
        context.waitFor(client -> {
            var events = (Map<?, ?>) field(client.gui.hud.getBossOverlay(), "events");
            return events.values().stream().map(LerpingBossEvent.class::cast)
                    .anyMatch(event -> titleMatches.test(event.getName().getString())) == present;
        }, 100);
    }

    private static Hud hud(Minecraft client) {
        GuiRenderState state = new GuiRenderState();
        client.gui.hud.extractRenderState(new GuiGraphicsExtractor(client, state, -1, -1), DeltaTracker.ZERO);
        List<Label> labels = new ArrayList<>();
        state.forEachText(entry -> {
            StringBuilder text = new StringBuilder();
            ((FormattedCharSequence) field(entry, "text")).accept((index, style, codepoint) -> {
                text.appendCodePoint(codepoint);
                return true;
            });
            labels.add(new Label(text.toString(), (int) field(entry, "y")));
        });
        List<Object> items = new ArrayList<>();
        state.forEachItem(entry -> items.add(entry.itemStackRenderState().getModelIdentity()));
        List<ScreenRectangle> panels = new ArrayList<>();
        state.forEachElement(entry -> {
            if (entry instanceof ColoredRectangleRenderState fill && fill.bounds() != null
                    && (fill.col1() == ATLAS_PANEL_COLOR || fill.col1() == ATLAS_PANEL_BORDER
                        || fill.col1() == ATLAS_PANEL_SHADOW)) {
                panels.add(fill.bounds());
            }
        }, GuiRenderState.TraverseRange.ALL);
        return new Hud(labels, items, panels);
    }

    private static List<Object> modelIdentities(Minecraft client, Item... items) {
        GuiRenderState state = new GuiRenderState();
        GuiGraphicsExtractor graphics = new GuiGraphicsExtractor(client, state, -1, -1);
        for (int index = 0; index < items.length; index++) {
            graphics.fakeItem(new ItemStack(items[index]), index * 20, 0);
        }
        List<Object> identities = new ArrayList<>();
        state.forEachItem(entry -> identities.add(entry.itemStackRenderState().getModelIdentity()));
        return identities;
    }

    private record Label(String text, int y) {}

    private record Hud(List<Label> labels, List<Object> itemModels, List<ScreenRectangle> panels) {
        boolean has(String line) {
            return labels.stream().anyMatch(label -> label.text().equals(line));
        }

        boolean includes(String text) {
            return labels.stream().anyMatch(label -> label.text().contains(text));
        }
    }
}
