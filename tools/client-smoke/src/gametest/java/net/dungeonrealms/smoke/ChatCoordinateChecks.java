package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.click;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.list;

import com.google.gson.JsonPrimitive;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import java.util.Objects;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ActiveTextCollector.ClickableStyleFinder;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Style;

/** Clicks real player and server chat to exercise local temporary navigation. */
final class ChatCoordinateChecks {
    private ChatCoordinateChecks() {}

    static void verify(ClientGameTestContext context, TestSingleplayerContext world, Object controller, Object state,
                       Object mainland, Object previousDestination) {
        Object avalon = list(call(controller, "pack"), "maps").stream()
                .filter(layer -> "avalon".equals(call(layer, "id"))).findFirst().orElseThrow();
        Object previousAvalonDestination = call(state, "activeWaypoint", avalon);
        ChatComponent.State previousChat = context.computeOnClient(client -> client.gui.hud.getChat().storeState());
        try {
            receiveServerChatWithSprite(context, world);
            clickChatLink(context);
            verifyTarget(context, state, mainland, 744, 23, 1547);
            check(true, "Clicking a shared NPC location after an inline sprite navigates to the visible coordinates");
            closeChat(context);

            receivePlayerChat(context, "-1197, 85, 143");
            clickChatLink(context);
            verifyTarget(context, state, mainland, -1197, 85, 143);
            check(true, "Clicking a raw coordinate triple from player chat starts temporary navigation");
            closeChat(context);

            receiveServerChat(context, world, "Try Avalon · Dwarven Mines · X -1692 Z -3386 tonight");
            clickChatLink(context);
            verifyTarget(context, state, avalon, -1692, null, -3386);
            check(context.computeOnClient(client -> call(controller, "liveLayer") == mainland
                            && client.gui.screen() instanceof ChatScreen),
                    "Clicking a two-axis share from Andalucia targets Avalon while keeping chat open");
            closeChat(context);

            verifyOriginalServerAction(context, world, state, mainland);
        } finally {
            closeChat(context);
            context.runOnClient(client -> {
                client.gui.hud.getChat().restoreState(previousChat);
                call(state, "clearTemporaryWaypoints");
            });
        }
        check(context.computeOnClient(client -> Objects.equals(call(state, "activeWaypoint", mainland),
                        previousDestination) && Objects.equals(call(state, "activeWaypoint", avalon),
                        previousAvalonDestination)), "Clearing chat destinations restores the saved navigation");
    }

    private static void receiveServerChat(ClientGameTestContext context, TestSingleplayerContext world, String text) {
        clearChat(context);
        world.getServer().runCommand("tellraw @a {text:" + new JsonPrimitive(text) + "}");
        waitForChatMessage(context, text);
    }

    private static void receiveServerChatWithSprite(ClientGameTestContext context, TestSingleplayerContext world) {
        String fallback = "X -1197 Y 85 Z 143";
        String share = " Meet at Andleheim Miner · Andalucia · Fae Ruins · X 744 Y 23 Z 1547";
        clearChat(context);
        world.getServer().runCommand("tellraw @a [{object:\"atlas\",sprite:\"minecraft:block/diamond_block\",fallback:"
                + new JsonPrimitive(fallback) + "},{text:" + new JsonPrimitive(share) + "}]");
        waitForChatMessage(context, fallback + share);
    }

    private static void receivePlayerChat(ClientGameTestContext context, String text) {
        clearChat(context);
        openChat(context);
        context.getInput().typeChars(text);
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        waitForChatMessage(context, text);
        closeChat(context);
    }

    private static void verifyOriginalServerAction(ClientGameTestContext context, TestSingleplayerContext world,
                                                   Object state, Object mainland) {
        clearChat(context);
        world.getServer().runCommand("""
                tellraw @a {text:"X 744 Y 23 Z 1547",click_event:{action:"suggest_command",command:"/say preserved"}}
                """.strip());
        waitForChatMessage(context, "X 744 Y 23 Z 1547");
        Object previous = context.computeOnClient(client -> call(state, "activeWaypoint", mainland));
        clickChatLink(context, ClickEvent.SuggestCommand.class);
        EditBox input = context.computeOnClient(client -> client.gui.screen().children().stream()
                .filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow());
        check(context.computeOnClient(client -> "/say preserved".equals(input.getValue())
                        && Objects.equals(previous, call(state, "activeWaypoint", mainland))),
                "The original server action still suggests its text when clicked");
        context.runOnClient(client -> input.setValue(""));

        clickChatLink(context);
        verifyTarget(context, state, mainland, 744, 23, 1547);
        check(true, "The separate waypoint link navigates without replacing the original server action");
    }

    private static void clearChat(ClientGameTestContext context) {
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false));
    }

    private static void waitForChatMessage(ClientGameTestContext context, String text) {
        context.waitFor(client -> ((List<?>) field(client.gui.hud.getChat(), "allMessages")).stream()
                .map(GuiMessage.class::cast)
                .anyMatch(message -> message.content().getString().contains(text)), 120);
    }

    private static void clickChatLink(ClientGameTestContext context) {
        clickChatLink(context, ClickEvent.Custom.class);
    }

    private static void clickChatLink(ClientGameTestContext context, Class<? extends ClickEvent> action) {
        openChat(context);
        ChatLink link = context.computeOnClient(client -> findChatLink(client, action));
        if (link == null) {
            throw new AssertionError("The received chat message has no visible " + action.getSimpleName() + " action");
        }
        click(context, link.x(), link.y());
    }

    private static ChatLink findChatLink(Minecraft client, Class<? extends ClickEvent> action) {
        // Use the same vanilla hit test as ChatScreen, including its chat zoom and line wrapping.
        var hud = client.gui.hud;
        int height = client.getWindow().getGuiScaledHeight();
        int width = Math.min(client.getWindow().getGuiScaledWidth(),
                ChatComponent.getWidth(client.options.chatWidth().get()) + 8);
        int top = Math.max(0, height - ChatComponent.getHeight(client.options.chatHeightFocused().get()) - 50);
        for (int y = height - 36; y >= top; y -= 3) {
            for (int x = 3; x < width; x += 3) {
                var finder = new ClickableStyleFinder(client.font, x, y);
                hud.getChat().captureClickableText(finder, height, hud.getGuiTicks(), ChatComponent.DisplayMode.FOREGROUND);
                Style style = finder.result();
                if (style != null && action.isInstance(style.getClickEvent())) {
                    return new ChatLink(x, y);
                }
            }
        }
        return null;
    }

    private static void openChat(ClientGameTestContext context) {
        if (!context.computeOnClient(client -> client.gui.screen() instanceof ChatScreen)) {
            context.getInput().pressKey(InputConstants.KEY_T);
            context.waitFor(client -> client.gui.screen() instanceof ChatScreen, 100);
        }
    }

    private static void closeChat(ClientGameTestContext context) {
        context.runOnClient(client -> {
            if (client.gui.screen() instanceof ChatScreen chat) {
                chat.onClose();
            }
        });
    }

    private static void verifyTarget(ClientGameTestContext context, Object state, Object layer, int x, Integer y, int z) {
        context.waitFor(client -> {
            Object pin = call(state, "activeWaypoint", layer);
            return pin != null && ((String) call(pin, "id")).startsWith("temporary:")
                    && (double) call(pin, "x") == x && Objects.equals(call(pin, "y"), y) && (double) call(pin, "z") == z;
        }, 100);
    }

    private record ChatLink(int x, int y) {}
}
