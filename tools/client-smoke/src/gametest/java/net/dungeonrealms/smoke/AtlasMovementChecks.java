package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.click;
import static net.dungeonrealms.smoke.AtlasTestUi.clickAction;
import static net.dungeonrealms.smoke.AtlasTestUi.closeAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.move;
import static net.dungeonrealms.smoke.AtlasTestUi.openAtlas;
import static net.dungeonrealms.smoke.AtlasTestUi.teleport;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.TestInput;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;

/** Exercises walking, following, panning and text input in a live synthetic world. */
final class AtlasMovementChecks {
    private static final int FORWARD = InputConstants.KEY_W;
    private static final int GRAB = InputConstants.MOUSE_BUTTON_LEFT;
    private static final double TRACKING_ERROR = 0.75;
    private static final double STILL = 0.08;

    private AtlasMovementChecks() {}

    static void verify(ClientGameTestContext context, TestSingleplayerContext world) {
        context.waitFor(client -> client.player != null && client.player.onGround(), 160);
        Position original = playerPosition(context);
        double originalHeight = context.computeOnClient(client -> client.player.getY());
        Object nativeInput = context.computeOnClient(client -> client.player.input);

        Screen atlas = verifyOpeningWhileWalking(context);
        verifyPanningAndLocate(context, atlas);
        verifySearchInput(context, atlas);
        closeAtlas(context, atlas);
        check(context.computeOnClient(client -> client.player.input == nativeInput),
                "Closing the atlas restores normal gameplay input");

        teleport(context, world, original.x(), originalHeight, original.z(), 90);
    }

    private static Screen verifyOpeningWhileWalking(ClientGameTestContext context) {
        Position start = playerPosition(context);
        TestInput input = context.getInput();
        Screen atlas;
        input.holdKey(FORWARD);
        try {
            context.waitFor(client -> start.distanceTo(new Position(client.player.getX(), client.player.getZ())) > 1,
                    80);
            Position beforeOpening = playerPosition(context);
            atlas = openAtlas(context);
            check(playerPosition(context).distanceTo(beforeOpening) > 1,
                    "Holding W before opening the atlas continues movement through M");
            verifyFollowingWhileWalking(context, atlas, "Atlas follows the walking player across frames");
        } finally {
            input.releaseKey(FORWARD);
        }
        context.waitTicks(12);
        Position settled = playerPosition(context);
        context.waitTicks(10);
        check(playerPosition(context).distanceTo(settled) < STILL,
                "Releasing W stops movement while the atlas remains open");
        return atlas;
    }

    private static void verifyPanningAndLocate(ClientGameTestContext context, Screen atlas) {
        TestInput input = context.getInput();
        move(context, atlas.width * 0.44, atlas.height * 0.62);
        input.holdMouse(GRAB);
        boolean grabbing = true;
        try {
            Frame grabbed = frame(context, atlas);
            input.holdKey(FORWARD);
            try {
                context.waitTicks(12);
                Frame walking = frame(context, atlas);
                check(walking.player().distanceTo(grabbed.player()) > 1
                                && walking.camera().distanceTo(grabbed.camera()) < STILL,
                        "Pressing the map holds its position while the player keeps walking");

                move(context, atlas.width * 0.58, atlas.height * 0.67);
                input.releaseMouse(GRAB);
                grabbing = false;
                context.waitTicks(5);
                Frame panned = frame(context, atlas);
                check(panned.camera().distanceTo(grabbed.camera()) > 24, "Dragging pans away from the player");
                context.waitTicks(10);
                Frame detached = frame(context, atlas);
                check(detached.player().distanceTo(panned.player()) > 0.8
                                && detached.camera().distanceTo(panned.camera()) < STILL,
                        "Manual panning leaves the camera detached while walking");

                clickAction(context, atlas, "Locate player");
                verifyFollowingWhileWalking(context, atlas, "Locate player resumes live follow while walking");
            } finally {
                input.releaseKey(FORWARD);
            }
        } finally {
            if (grabbing) {
                input.releaseMouse(GRAB);
            }
        }
        context.waitTicks(12);
    }

    private static void verifyFollowingWhileWalking(ClientGameTestContext context, Screen atlas, String message) {
        Frame previous = frame(context, atlas);
        boolean tracking = previous.camera().distanceTo(previous.player()) < TRACKING_ERROR;
        for (int sample = 0; sample < 3; sample++) {
            context.waitTicks(5);
            Frame current = frame(context, atlas);
            tracking &= current.player().distanceTo(previous.player()) > 0.35
                    && current.camera().distanceTo(previous.camera()) > 0.35
                    && current.camera().distanceTo(current.player()) < TRACKING_ERROR;
            previous = current;
        }
        check(tracking, message);
    }

    private static void verifySearchInput(ClientGameTestContext context, Screen atlas) {
        EditBox search = context.computeOnClient(client -> atlas.children().stream()
                .filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow());
        click(context, search.getX() + 8, search.getY() + search.getHeight() / 2.0);

        Position beforeTyping = playerPosition(context);
        TestInput input = context.getInput();
        input.holdKey(FORWARD);
        try {
            input.typeChars("w");
            context.waitTicks(12);
            check(context.computeOnClient(client -> search.isFocused() && search.getValue().equals("w"))
                            && playerPosition(context).distanceTo(beforeTyping) < STILL,
                    "Typing W into atlas search leaves player movement disabled");
        } finally {
            input.releaseKey(FORWARD);
        }
    }

    private static Position playerPosition(ClientGameTestContext context) {
        return context.computeOnClient(client -> new Position(client.player.getX(), client.player.getZ()));
    }

    private static Frame frame(ClientGameTestContext context, Screen atlas) {
        return context.computeOnClient(client -> {
            Object view = call(field(atlas, "canvas"), "view");
            Position camera = new Position((double) call(view, "centerX"), (double) call(view, "centerZ"));
            return new Frame(new Position(client.player.getX(), client.player.getZ()), camera);
        });
    }

    private record Position(double x, double z) {
        double distanceTo(Position other) {
            return Math.hypot(other.x - x, other.z - z);
        }
    }

    private record Frame(Position player, Position camera) {}
}
