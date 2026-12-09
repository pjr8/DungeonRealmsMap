package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.atlasPlan;
import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.click;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.findAction;
import static net.dungeonrealms.smoke.AtlasTestUi.list;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.Screen;

/** Exercises the real map locations where nearby points previously disappeared. */
final class MarkerOverlapChecks {
    private static final double FIRST_ZOOM = 0.32;
    private static final double[] ZOOMS = {FIRST_ZOOM, 0.40, 0.50, 0.64, 0.82, FIRST_ZOOM};
    private static final String BANK_ID = "mainland.banks.andleheim-pier";
    private static final String PIER_ID = "mainland.named.andleheim-pier";
    private static final Site ANDLEHEIM = new Site("Andleheim Pier", 850, 1634, List.of(
            BANK_ID, PIER_ID, "mainland.dungeoneers.andleheim-pier"));
    private static final Site MITSUKI = new Site("Mitsuki's area", -963, 739, List.of(
            "mainland.elite.mitsuki-the-dominator", "mainland.dungeon_entrances.the-bandit-trove",
            "mainland.altar.plains-of-cyrene-altar", "mainland.named.stonehenge",
            "mainland.dungeoneers.bandit-trove"));

    private MarkerOverlapChecks() {}

    static void verify(ClientGameTestContext context, Screen atlas, Object controller, Object layer, Object state) {
        Site bankOverview = new Site("Andleheim Pier Bank", ANDLEHEIM.x(), ANDLEHEIM.z(), List.of(BANK_ID));
        focus(context, atlas, controller, bankOverview, 0.18);
        context.runOnClient(client -> readPlacements(controller, layer, state, bankOverview, 0.18));

        List<Placement> pier = verifyZooms(context, atlas, controller, layer, state, ANDLEHEIM);
        Placement bank = pier.get(0);
        Placement settlement = pier.get(1);
        check(bank.natural().intersects(settlement.natural()) && bank.bounds().equals(bank.natural())
                        && !settlement.bounds().intersects(bank.bounds()),
                "The Andleheim Pier bank keeps its visible anchor when the settlement would cover it");
        context.takeScreenshot("atlas-overlap-andleheim-pier");

        List<Placement> encounter = verifyZooms(context, atlas, controller, layer, state, MITSUKI);
        context.takeScreenshot("atlas-overlap-mitsuki");
        Placement displaced = encounter.stream().filter(marker -> !marker.bounds().equals(marker.natural()))
                .findFirst().orElseThrow(() -> new AssertionError("Expected a displaced marker near Mitsuki"));
        verifyClick(context, atlas, controller, layer, state, displaced);
    }

    private static List<Placement> verifyZooms(ClientGameTestContext context, Screen atlas, Object controller,
                                                Object layer, Object state, Site site) {
        List<Placement> original = null;
        List<Placement> current = List.of();
        for (double zoom : ZOOMS) {
            focus(context, atlas, controller, site, zoom);
            current = context.computeOnClient(client -> readPlacements(controller, layer, state, site, zoom));
            if (original == null) {
                original = current;
            }
            if (site == MITSUKI && zoom == 0.82) {
                context.takeScreenshot("atlas-overlap-mitsuki-labels");
            }
        }
        check(current.equals(original), site.name() + " restores the same marker positions when zoom returns");
        return current;
    }

    private static void focus(ClientGameTestContext context, Screen atlas, Object controller, Site site, double zoom) {
        Object canvas = field(atlas, "canvas");
        context.runOnClient(client -> {
            call(atlas, "suspendFollowing");
            call(canvas, "focus", site.x(), site.z(), zoom, false);
        });
        context.waitFor(client -> call(atlasPlan(controller), "view").equals(call(canvas, "view")), 120);
    }

    private static List<Placement> readPlacements(Object controller, Object layer, Object state, Site site, double zoom) {
        Object plan = atlasPlan(controller);
        Object view = call(plan, "view");
        Object layout = call(plan, "layout");
        Object renderer = call(controller, "renderer");
        List<Placement> result = new ArrayList<>(site.ids().size());
        List<?> markers = list(layout, "markers");
        for (String id : site.ids()) {
            Object marker = markers.stream().filter(candidate -> {
                Object feature = call(candidate, "point");
                return feature != null && id.equals(call(feature, "id"));
            }).findFirst().orElseThrow(() -> new AssertionError(id + " was hidden at zoom " + zoom));
            Object point = call(marker, "point");
            Bounds bounds = Bounds.read(call(marker, "bounds"));
            Bounds natural = Bounds.read(call(marker, "naturalBounds"));
            Object art = call(marker, "art");
            double x = (double) call(view, "screenX", call(point, "x"), call(point, "z"));
            double y = (double) call(view, "screenY", call(point, "x"), call(point, "z"));
            if (!natural.equals(Bounds.read(call(art, "position", x, y)))
                    || call(layout, "hitMarker", bounds.centerX(), bounds.centerY()) != marker
                    || call(renderer, "hitFeature", layer, state, view, bounds.centerX(), bounds.centerY()) != point) {
                throw new AssertionError(id + " lost its world anchor or independent hitbox at zoom " + zoom);
            }
            result.add(new Placement(point, bounds, natural));
        }
        check(true, site.name() + " keeps every nearby marker visible and clickable at zoom " + zoom);
        return List.copyOf(result);
    }

    private static void verifyClick(ClientGameTestContext context, Screen atlas, Object controller, Object layer,
                                    Object state, Placement marker) {
        Object canvas = field(atlas, "canvas");
        Object renderer = call(controller, "renderer");
        double x = marker.bounds().centerX();
        double y = marker.bounds().centerY();
        boolean pickedPaintedMarker = context.computeOnClient(client -> {
            call(canvas, "focus", MITSUKI.x() + 40, MITSUKI.z() - 23, 0.70, false);
            Object nextView = call(canvas, "view");
            boolean matched = call(renderer, "hitFeature", layer, state, nextView, x, y) == marker.point();
            call(canvas, "focus", MITSUKI.x(), MITSUKI.z(), FIRST_ZOOM, false);
            return matched;
        });
        check(pickedPaintedMarker, "A click uses the displaced icon from the last painted frame during a zoom change");

        click(context, x, y);
        check(context.computeOnClient(client -> field(atlas, "selectedFeature") == marker.point()),
                "Clicking a displaced marker opens its own details");
        if (findAction(context, atlas, "Navigate") != null) {
            clickAction(context, atlas, "Navigate");
        }
        Object waypoint = call(state, "activeWaypoint", layer);
        Object point = marker.point();
        check(waypoint != null && ("poi:" + call(point, "id")).equals(call(waypoint, "id"))
                        && call(point, "x").equals(call(waypoint, "x")) && call(point, "z").equals(call(waypoint, "z"))
                        && (int) Math.floor((double) call(point, "y")) == (int) call(waypoint, "y"),
                "Navigation retains the displaced marker's original world coordinates");
        context.runOnClient(client -> call(state, "removeWaypoint", layer, call(waypoint, "id")));
        clickAction(context, atlas, "Close panel");
    }

    private record Site(String name, double x, double z, List<String> ids) {}

    private record Placement(Object point, Bounds bounds, Bounds natural) {}

    private record Bounds(int left, int top, int right, int bottom) {
        static Bounds read(Object bounds) {
            return new Bounds((int) call(bounds, "left"), (int) call(bounds, "top"),
                    (int) call(bounds, "right"), (int) call(bounds, "bottom"));
        }

        double centerX() {
            return (left + right) / 2.0;
        }

        double centerY() {
            return (top + bottom) / 2.0;
        }

        boolean intersects(Bounds other) {
            return left < other.right && right > other.left && top < other.bottom && bottom > other.top;
        }
    }
}
