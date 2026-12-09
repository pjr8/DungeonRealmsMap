package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.inputSearch;
import static net.dungeonrealms.smoke.AtlasTestUi.search;

import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.Screen;

/** Verifies that service searches use the live player position. */
final class NearbyServiceSearchChecks {
    private static final String CYRENNICA_BANK = "mainland.markets.cyrennica-bank-merchant";
    private static final String CYRENNICA_MERCHANT = "mainland.markets.cyrennica-market-merchant";
    private static final String HARRISON_BANK = "mainland.banks.harrisons-field";
    private static final String ROUGHBLOOD_BANK = "mainland.markets.roughblood-bank-merchant";
    private static final Position CYRENNICA = new Position(-343.5, 90, 432.5, 0);
    private static final Position ROUGHBLOOD = new Position(-512.0, 90, 1577.5, 0);

    private NearbyServiceSearchChecks() {}

    static void verify(ClientGameTestContext context, TestSingleplayerContext world, Screen atlas, Object controller) {
        Position start = context.computeOnClient(client -> new Position(client.player.getX(), client.player.getY(),
                client.player.getZ(), client.player.getYRot()));
        try {
            movePlayer(context, world, CYRENNICA);
            verifySearch(context, atlas, controller, "banks", CYRENNICA_BANK);
            verifySearch(context, atlas, controller, "repair anvil", "mainland.anvils.cyrennica");
            verifySearch(context, atlas, controller, "merchants", CYRENNICA_MERCHANT);
            check(context.computeOnClient(client -> {
                List<String> ids = results(atlas).stream().map(NearbyServiceSearchChecks::markerId).toList();
                return ids.contains(CYRENNICA_BANK) && !ids.contains(HARRISON_BANK);
            }), "Merchant search includes bank merchants and excludes bank-only markers");

            context.runOnClient(client -> {
                call(atlas, "suspendFollowing");
                call(field(atlas, "canvas"), "focus", ROUGHBLOOD.x(), ROUGHBLOOD.z(), 0.5, false);
            });
            inputSearch(context, atlas, "bank");
            check(context.computeOnClient(client -> {
                Object view = call(field(atlas, "canvas"), "view");
                double centerX = (double) call(view, "centerX");
                double centerZ = (double) call(view, "centerZ");
                return Math.hypot(centerX - ROUGHBLOOD.x(), centerZ - ROUGHBLOOD.z()) < 1
                        && CYRENNICA_BANK.equals(firstId(atlas));
            }), "Panning to another town keeps service search centered on the player");

            context.runOnClient(client -> {
                call(controller, "selectLayer", "avalon");
                call(atlas, "synchronizeLayer");
            });
            inputSearch(context, atlas, "bank");
            check(context.computeOnClient(client -> "avalon".equals(call(field(atlas, "layer"), "id"))
                    && CYRENNICA_BANK.equals(firstId(atlas))),
                    "Previewing Avalon keeps the player's mainland bank first");

            movePlayer(context, world, ROUGHBLOOD);
            context.waitFor(client -> ROUGHBLOOD_BANK.equals(firstId(atlas)), 120);
            check(true, "Open bank results refresh when the player moves to Roughblood");
            verifySearch(context, atlas, controller, "anvil", "mainland.anvils.roughblood");
            verifySearch(context, atlas, controller, "merchant", ROUGHBLOOD_BANK);
            search(context, atlas, "Cyrennica Bank", "Cyrennica Bank", false);
            clickAction(context, atlas, "Close panel");
        } finally {
            movePlayer(context, world, start);
            context.runOnClient(client -> {
                call(atlas, "closeSearch");
                call(controller, "focusLiveMap");
                call(atlas, "synchronizeLayer");
            });
        }
    }

    private static void verifySearch(ClientGameTestContext context, Screen atlas, Object controller,
                                     String query, String expectedFirst) {
        inputSearch(context, atlas, query);
        String first = context.computeOnClient(client -> firstId(atlas));
        check(expectedFirst.equals(first), "Searching " + query + " puts the nearest service first (found " + first + ")");
        check(context.computeOnClient(client -> {
            Object liveLayer = call(controller, "liveLayer");
            double x = client.player.getX();
            double z = client.player.getZ();
            double previous = -1;
            boolean otherLayer = false;
            for (Object match : results(atlas)) {
                if (call(match, "layer") != liveLayer) {
                    otherLayer = true;
                    continue;
                }
                Object point = call(match, "feature");
                double distance = Math.hypot((double) call(point, "x") - x, (double) call(point, "z") - z);
                if (otherLayer || distance < previous) {
                    return false;
                }
                previous = distance;
            }
            return previous >= 0;
        }), "Search results for " + query + " order live-layer services by horizontal distance");
    }

    private static List<?> results(Screen atlas) {
        return (List<?>) field(field(atlas, "searchPane"), "results");
    }

    private static String firstId(Screen atlas) {
        List<?> matches = results(atlas);
        return matches.isEmpty() ? "" : markerId(matches.getFirst());
    }

    private static String markerId(Object match) {
        Object point = call(match, "feature");
        return point == null ? "" : (String) call(point, "id");
    }

    private static void movePlayer(ClientGameTestContext context, TestSingleplayerContext world, Position position) {
        world.getServer().runCommand(String.format(Locale.ROOT, "tp @a %.4f %.4f %.4f %.4f 0",
                position.x(), position.y(), position.z(), position.yaw()));
        context.waitFor(client -> client.player != null && Math.abs(client.player.getX() - position.x()) < 0.01
                && Math.abs(client.player.getZ() - position.z()) < 0.01, 300);
        context.waitTicks(6);
    }

    private record Position(double x, double y, double z, float yaw) {}
}
