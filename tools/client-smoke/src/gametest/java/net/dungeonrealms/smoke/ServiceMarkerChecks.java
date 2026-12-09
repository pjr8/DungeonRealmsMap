package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.atlasPlan;
import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.click;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.findAction;
import static net.dungeonrealms.smoke.AtlasTestUi.inputSearch;
import static net.dungeonrealms.smoke.AtlasTestUi.list;
import static net.dungeonrealms.smoke.AtlasTestUi.requireAction;
import static net.dungeonrealms.smoke.AtlasTestUi.search;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.Screen;

/** Verifies the public service markers, their filters, and their navigation actions in the client. */
final class ServiceMarkerChecks {
    private static final List<Service> SERVICES = List.of(
            new Service("mainland.markets.cyrennica-bank-merchant", "Cyrennica Bank", "banks", "bank", "BANK"),
            new Service("mainland.banks.harrisons-field", "Harrison's Field Bank", "banks", "bank", "BANK"),
            new Service("mainland.dungeoneers.cyrennica", "Cyrennica Dungeoneer", "dungeoneers", "dungeoneer",
                    "DUNGEONEER"),
            new Service("mainland.npcs.isaam", "Isaam", "npcs", "npc", "NPC"),
            new Service("mainland.anvils.cyrennica", "Cyrennica Repair Anvil", "anvils", "anvil", "ANVIL"),
            new Service("mainland.anvils.harrisons-field", "Harrison's Field Repair Anvil", "anvils", "anvil", "ANVIL"));
    private static final Set<String> RETIRED_PINS = Set.of(
            "mainland.npcs.cyrennica-item-vendor",
            "mainland.markets.crestguard-lower-market-item-vendor",
            "mainland.markets.andleheim-market-cinder",
            "mainland.markets.andleheim-market-ash");
    private static final Set<String> INTERACTIVE_NPCS = Set.of(
            "mainland.npcs.isaam",
            "mainland.npcs.cyrennica-miner",
            "mainland.npcs.andleheim-miner",
            "mainland.npcs.cyrennica-fisherman",
            "mainland.npcs.andleheim-fisherman",
            "mainland.npcs.cyrennica-guild-registrar",
            "mainland.npcs.harrisons-field-guild-registrar",
            "mainland.npcs.cyrennica-maleck",
            "mainland.npcs.harrisons-field-maleck",
            "mainland.npcs.gloomy-hollows-maleck",
            "mainland.npcs.tripoli-maleck",
            "mainland.npcs.dark-oak-tavern-maleck",
            "avalon.npcs.avalon-maleck");

    private ServiceMarkerChecks() {}

    static void verify(ClientGameTestContext context, Screen atlas, Object controller, Object layer, Object state) {
        verifyCurrentCatalog(context, atlas, controller);
        inputSearch(context, atlas, "repair anvil");
        check(context.computeOnClient(client -> ((List<?>) field(field(atlas, "searchPane"), "results")).stream()
                .anyMatch(result -> "Cyrennica Repair Anvil".equals(call(result, "displayName")))),
                "Searching for repair anvil finds the Cyrennica repair site");

        for (Service service : SERVICES) {
            Object point = list(layer, "points").stream()
                    .filter(feature -> service.id().equals(call(feature, "id"))).findFirst()
                    .orElseThrow(() -> new AssertionError("Missing public marker " + service.name()));
            check(service.name().equals(call(point, "name")) && service.category().equals(call(point, "category"))
                    && service.icon().equals(call(point, "icon")),
                    service.name() + " uses the correct service category and icon");
            check((boolean) call(state, "visible", layer, service.category()),
                    service.name() + " is visible by default");
            search(context, atlas, service.name(), service.name(), false);
            check(field(atlas, "selectedFeature") == point, "Search opens the intended service marker");
            requireAction(context, atlas, "Navigate");
            context.takeScreenshot("service-" + service.id().substring(service.id().indexOf('.') + 1).replace('.', '-'));
            clickAction(context, atlas, "Close panel");

            focus(context, atlas, controller, point);
            context.waitFor(client -> marker(controller, point) != null, 120);
            Object symbol = context.computeOnClient(client -> call(call(marker(controller, point), "art"), "symbol"));
            check(symbol instanceof Enum<?> icon && service.symbol().equals(icon.name()),
                    service.name() + " has its distinct map artwork");

            String filter = (String) call(call(layer, "category", service.category()), "name");
            toggleFilter(context, atlas, filter);
            context.waitFor(client -> marker(controller, point) == null, 120);
            check(!(boolean) call(state, "visible", layer, service.category()),
                    filter + " can be hidden independently");
            toggleFilter(context, atlas, filter);
            context.waitFor(client -> marker(controller, point) != null, 120);

            double[] center = context.computeOnClient(client -> {
                Object bounds = call(marker(controller, point), "bounds");
                return new double[]{(int) call(bounds, "centerX"), (int) call(bounds, "centerY")};
            });
            click(context, center[0], center[1]);
            check(field(atlas, "selectedFeature") == point, "Clicking " + service.name() + " opens its map details");
            if (findAction(context, atlas, "Navigate") != null) {
                clickAction(context, atlas, "Navigate");
            }
            requireAction(context, atlas, "Stop navigation");
            Object waypoint = call(state, "activeWaypoint", layer);
            check(waypoint != null && ("poi:" + service.id()).equals(call(waypoint, "id"))
                    && call(point, "x").equals(call(waypoint, "x")) && call(point, "z").equals(call(waypoint, "z"))
                    && (int) Math.floor((double) call(point, "y")) == (int) call(waypoint, "y")
                    && service.icon().equals(call(waypoint, "icon")),
                    "Navigation uses " + service.name() + "'s map coordinates and icon");
            context.runOnClient(client -> call(state, "removeWaypoint", layer, call(waypoint, "id")));
            clickAction(context, atlas, "Close panel");
        }
    }

    private static void verifyCurrentCatalog(ClientGameTestContext context, Screen atlas, Object controller) {
        Set<String> pointIds = context.computeOnClient(client -> list(call(controller, "pack"), "maps").stream()
                .flatMap(map -> list(map, "points").stream())
                .map(point -> (String) call(point, "id"))
                .collect(Collectors.toSet()));
        check(pointIds.stream().noneMatch(ServiceMarkerChecks::retired),
                "The atlas omits the retired trainers, vendors, and decorative NPC pins");
        check(pointIds.containsAll(INTERACTIVE_NPCS),
                "The current clue, guild registration, and outpost NPCs remain available");

        inputSearch(context, atlas, "mounts");
        check(context.computeOnClient(client -> ((List<?>) field(field(atlas, "searchPane"), "results")).stream()
                .anyMatch(result -> {
                    Object feature = call(result, "feature");
                    return feature != null && "mainland.markets.cyrennica-market-merchant".equals(call(feature, "id"));
                })), "Searching for mounts finds the active Cyrennica Market Merchant");
    }

    private static boolean retired(String id) {
        return RETIRED_PINS.contains(id) || (id.contains(".npcs.")
                && (id.endsWith("-innkeeper") || id.endsWith("-animal-tamer") || id.endsWith("-skill-trainer")));
    }

    private static void toggleFilter(ClientGameTestContext context, Screen atlas, String name) {
        clickAction(context, atlas, "Filters");
        clickAction(context, atlas, name);
        clickAction(context, atlas, "Filters");
    }

    private static void focus(ClientGameTestContext context, Screen atlas, Object controller, Object point) {
        context.runOnClient(client -> {
            call(atlas, "suspendFollowing");
            call(field(atlas, "canvas"), "focus", call(point, "x"), call(point, "z"), 2.0, false);
        });
        context.waitFor(client ->
                call(atlasPlan(controller), "view").equals(call(field(atlas, "canvas"), "view")), 120);
    }

    private static Object marker(Object controller, Object point) {
        Object layout = call(atlasPlan(controller), "layout");
        return list(layout, "markers").stream().filter(candidate -> call(candidate, "point") == point)
                .findFirst().orElse(null);
    }

    private record Service(String id, String name, String category, String icon, String symbol) {}
}
