package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.click;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.inputSearch;
import static net.dungeonrealms.smoke.AtlasTestUi.search;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.Objects;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputQuirks;
import net.minecraft.client.input.KeyEvent;

/** Exercises the atlas coordinate clipboard for selected locations and unmarked coordinates. */
final class ClipboardLocationChecks {
    private static final int MINES_X = -1692;
    private static final int MINES_Y = 79;
    private static final int MINES_Z = -3386;
    private static final String MINES_LOCATION = "Avalon · Dwarven Mines · ";

    private ClipboardLocationChecks() {}

    static void verify(ClientGameTestContext context, Screen atlas, Object state) {
        Object avalon = field(atlas, "layer");
        boolean territoriesWereVisible = context.computeOnClient(client -> (boolean) call(state, "visible", avalon,
                "territory"));
        String previousClipboard = context.computeOnClient(client -> client.keyboardHandler.getClipboard());
        try {
            if (territoriesWereVisible) {
                clickAction(context, atlas, "Filters");
                clickAction(context, atlas, "Territories");
                clickAction(context, atlas, "Filters");
            }
            check(context.computeOnClient(client -> !(boolean) call(state, "visible", avalon, "territory")),
                    "The copy fixture has the territory filter disabled");

            inputSearch(context, atlas, "X -1692 Y 79 Z -3386");
            selectCoordinates(context, atlas, MINES_X, MINES_Y, MINES_Z);
            check((MINES_LOCATION + "X -1692 Y 79 Z -3386").equals(copyCoordinates(context, atlas)),
                    "Copy coordinates includes Avalon and Dwarven Mines even with the territory filter disabled");

            clickAction(context, atlas, "Worlds");
            clickAction(context, atlas, "Andalucia");
            check("mainland".equals(call(field(atlas, "layer"), "id")), "The paste fixture starts on Andalucia");
            pasteClipboardIntoSearch(context, atlas, MINES_LOCATION + "X -1692 Y 79 Z -3386");
            selectCoordinates(context, atlas, MINES_X, MINES_Y, MINES_Z);
            check("avalon".equals(call(field(atlas, "layer"), "id")),
                    "Pasting the location-rich clipboard text resolves the coordinates on Avalon");

            inputSearch(context, atlas, "X -1692 Z -3386");
            selectCoordinates(context, atlas, MINES_X, null, MINES_Z);
            check((MINES_LOCATION + "X -1692 Z -3386").equals(copyCoordinates(context, atlas)),
                    "Copy coordinates keeps the map and territory when the height is unknown");

            inputSearch(context, atlas, "X -2215 Z -3285");
            selectCoordinates(context, atlas, -2215, null, -3285);
            check("Avalon · X -2215 Z -3285".equals(copyCoordinates(context, atlas)),
                    "Copy coordinates uses the layer name when there is no containing territory");

            verifyNamedLocations(context, atlas);
        } finally {
            context.runOnClient(client -> {
                call(state, "setVisible", avalon, "territory", territoriesWereVisible);
                client.keyboardHandler.setClipboard(previousClipboard);
            });
        }
    }

    private static void verifyNamedLocations(ClientGameTestContext context, Screen atlas) {
        search(context, atlas, "Andleheim Miner", "Andleheim Miner", false);
        context.waitTicks(4);
        String miner = "Andleheim Miner · Andalucia · Fae Ruins · X 744 Y 23 Z 1547";
        check(miner.equals(copyCoordinates(context, atlas)),
                "Copy coordinates includes the selected service NPC and its territory");
        pasteClipboardIntoSearch(context, atlas, miner);
        selectCoordinates(context, atlas, 744, 23, 1547);
        check("mainland".equals(call(field(atlas, "layer"), "id")),
                "Pasting the named service NPC location resolves its coordinates on Andalucia");

        search(context, atlas, "Ragnar", "Ragnar, The Commander", false);
        context.waitTicks(4);
        String elite = "Ragnar, The Commander · Andalucia · Windswept Fields · X -1197 Y 85 Z 143";
        check(elite.equals(copyCoordinates(context, atlas)),
                "Copy coordinates includes the selected elite and its territory");
        clickAction(context, atlas, "Worlds");
        clickAction(context, atlas, "Avalon");
        pasteClipboardIntoSearch(context, atlas, elite);
        selectCoordinates(context, atlas, -1197, 85, 143);
        check("mainland".equals(call(field(atlas, "layer"), "id")),
                "Pasting the named elite location resolves its coordinates on Andalucia");
        clickAction(context, atlas, "Worlds");
        clickAction(context, atlas, "Avalon");
    }

    private static void selectCoordinates(ClientGameTestContext context, Screen atlas, int x, Integer y, int z) {
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        context.waitFor(client -> {
            Object target = field(atlas, "coordinateTarget");
            return target != null && (double) call(target, "x") == x && (double) call(target, "z") == z
                    && Objects.equals(call(target, "y"), y);
        }, 160);
        context.waitTicks(4);
    }

    private static String copyCoordinates(ClientGameTestContext context, Screen atlas) {
        clickAction(context, atlas, "Copy coordinates");
        return context.computeOnClient(client -> client.keyboardHandler.getClipboard());
    }

    private static void pasteClipboardIntoSearch(ClientGameTestContext context, Screen atlas, String expected) {
        EditBox search = context.computeOnClient(client -> atlas.children().stream()
                .filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow());
        click(context, search.getX() + 8, search.getY() + search.getHeight() / 2.0);
        context.runOnClient(client -> {
            search.setValue("");
            // Fabric's simulated keyboard events omit modifier keys.
            atlas.keyPressed(new KeyEvent(InputConstants.KEY_V, InputConstants.KEYCODE_V,
                    InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER));
        });
        check(context.computeOnClient(client -> expected.equals(search.getValue())),
                "The atlas search field accepts the copied location text via paste");
    }
}
