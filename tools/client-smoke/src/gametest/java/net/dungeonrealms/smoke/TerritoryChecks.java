package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.atlasCaptions;
import static net.dungeonrealms.smoke.AtlasTestUi.atlasPlan;
import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.click;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.list;

import java.util.Arrays;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.util.FormattedCharSequence;

/** Drives the atlas outline and reads the body used for the rendered territory inspector. */
final class TerritoryChecks {
    private static final String TIER_FOUR = "mainland.territory.shattered-chasm";
    private static final String TIER_TWO = "mainland.territory.widow-s-cove";

    private TerritoryChecks() {}

    static void verifyMainland(ClientGameTestContext context, Screen atlas, Object controller, Object layer,
                               Object state) {
        boolean floatingBadgesGone = context.computeOnClient(client -> {
            Object layout = call(atlasPlan(controller), "layout");
            return Arrays.stream(layout.getClass().getDeclaredMethods())
                            .noneMatch(method -> method.getName().equals("grindCaptions"))
                    && atlasCaptions(controller).stream().map(caption -> (String) call(caption, "text"))
                            .noneMatch(text -> text.startsWith("Est. Lv.") || text.startsWith("Gear Lv."));
        });
        check(floatingBadgesGone, "The fullscreen atlas has no floating grind badges");
        check((boolean) call(state, "visible", layer, "territory"), "Territories are available on the fresh atlas");

        Object tierFour = region(layer, TIER_FOUR);
        focus(context, atlas, controller, tierFour);
        double[] interior = insideOutline(context, atlas, controller, layer, state, tierFour);
        click(context, interior[0], interior[1]);
        check(field(atlas, "selectedFeature") == tierFour, "Clicking the territory interior selects its polygon");
        String tierFourBody = context.computeOnClient(client -> bodyText(atlas));
        check(tierFourBody.contains("Average level: 65 (est.)") && tierFourBody.contains("Tier 4 guild territory")
                        && !tierFourBody.contains("Mobs in this territory")
                        && !tierFourBody.contains("No published or observed mobs"),
                "Shattered Chasm shows tier four's estimated average level of 65 without the mob list");
        context.takeScreenshot("territory-average-tier-four");
        clickAction(context, atlas, "Close panel");

        clickAction(context, atlas, "Filters");
        clickAction(context, atlas, "Territories");
        clickAction(context, atlas, "Filters");
        click(context, interior[0], interior[1]);
        check(field(atlas, "selectedFeature") != tierFour, "Hiding Territories makes its polygon unselectable");
        if (field(atlas, "selectedFeature") != null) {
            clickAction(context, atlas, "Close panel");
        }
        clickAction(context, atlas, "Filters");
        clickAction(context, atlas, "Territories");
        clickAction(context, atlas, "Filters");

        Object tierTwo = region(layer, TIER_TWO);
        focus(context, atlas, controller, tierTwo);
        double[] other = insideOutline(context, atlas, controller, layer, state, tierTwo);
        click(context, other[0], other[1]);
        String tierTwoBody = context.computeOnClient(client -> bodyText(atlas));
        check(field(atlas, "selectedFeature") == tierTwo && tierTwoBody.contains("Average level: 25 (est.)"),
                "A different published territory tier uses its own average level");
        context.takeScreenshot("territory-average-tier-two");
        clickAction(context, atlas, "Close panel");
    }

    private static Object region(Object layer, String id) {
        return list(layer, "regions").stream().filter(region -> id.equals(call(region, "id"))).findFirst()
                .orElseThrow(() -> new AssertionError("Missing territory fixture " + id));
    }

    private static void focus(ClientGameTestContext context, Screen atlas, Object controller, Object region) {
        context.runOnClient(client -> {
            call(atlas, "suspendFollowing");
            Object anchor = call(region, "anchor");
            call(field(atlas, "canvas"), "focus", call(anchor, "x"), call(anchor, "z"), 0.65, false);
        });
        context.waitFor(client ->
                call(atlasPlan(controller), "view").equals(call(field(atlas, "canvas"), "view")), 120);
    }

    private static double[] insideOutline(ClientGameTestContext context, Screen atlas, Object controller,
                                          Object layer, Object state, Object region) {
        return context.computeOnClient(client -> {
            Object view = call(field(atlas, "canvas"), "view");
            Object anchor = call(region, "anchor");
            double centerX = (double) call(view, "screenX", call(anchor, "x"), call(anchor, "z"));
            double centerY = (double) call(view, "screenY", call(anchor, "x"), call(anchor, "z"));
            Object renderer = call(controller, "renderer");
            int[] offsets = {0, -6, 6, -12, 12, -18, 18, -24, 24};
            for (int dy : offsets) {
                for (int dx : offsets) {
                    double x = centerX + dx;
                    double y = centerY + dy;
                    if (!(boolean) call(atlas, "overlayCovers", x, y)
                            && call(renderer, "hitPin", layer, state, view, x, y) == null
                            && call(renderer, "hitFeature", layer, state, view, x, y) == region) {
                        return new double[] {x, y};
                    }
                }
            }
            throw new AssertionError("No unobstructed interior for " + call(region, "name"));
        });
    }

    private static String bodyText(Screen atlas) {
        Object body = field(atlas, "detailBody");
        if (body == null) {
            return "";
        }
        var text = new StringBuilder();
        for (Object value : list(body, "lines")) {
            ((FormattedCharSequence) value).accept((index, style, codepoint) -> {
                text.appendCodePoint(codepoint);
                return true;
            });
            text.append(' ');
        }
        return text.toString();
    }
}
