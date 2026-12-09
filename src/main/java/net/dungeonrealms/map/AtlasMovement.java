package net.dungeonrealms.map;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.lwjgl.sdl.SDLMouse;
import org.lwjgl.sdl.SDLScancode;

/** Supplies the player's configured movement input while the fullscreen atlas accepts it. */
final class AtlasMovement {
    private LocalPlayer player;
    private AtlasInput installed;

    private AtlasMovement() {
    }

    /** Registers client tick and disconnect hooks for the atlas-only input. */
    static void register() {
        AtlasMovement movement = new AtlasMovement();
        ClientTickEvents.START_CLIENT_TICK.register(movement::update);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> movement.detach());
    }

    /** Checks for conflicts between configured movement and atlas shortcuts. */
    static boolean matchesMovementKey(Options options, KeyEvent event) {
        return options.keyUp.matches(event) || options.keyDown.matches(event)
                || options.keyLeft.matches(event) || options.keyRight.matches(event)
                || options.keyJump.matches(event) || options.keyShift.matches(event) || options.keySprint.matches(event);
    }

    private void update(Minecraft client) {
        LocalPlayer current = client.player;
        boolean mapOpen = current != null && client.level != null && client.gui.screen() instanceof MapScreen;
        if (installed != null && (!mapOpen || player != current || current.input != installed)) {
            detach();
        }
        // A different input class may belong to another mod, so only replace the vanilla implementation.
        if (mapOpen && installed == null && current.input.getClass() == KeyboardInput.class) {
            player = current;
            installed = new AtlasInput(client, current.input);
            current.input = installed;
        }
    }

    private void detach() {
        if (installed != null && player.input == installed) {
            installed.previous.keyPresses = installed.keyPresses;
            player.input = installed.previous;
        }
        player = null;
        installed = null;
    }

    private static boolean held(KeyMapping mapping) {
        if (mapping.isUnbound()) {
            return false;
        }
        InputConstants.Key key = KeyMappingHelper.getBoundKeyOf(mapping);
        int value = key.getValue();
        return switch (key.getType()) {
            case KEYBOARD -> value > 0 && value < SDLScancode.SDL_SCANCODE_COUNT && InputConstants.isKeyDown(value);
            case MOUSE -> value >= InputConstants.MOUSE_BUTTON_LEFT && value <= InputConstants.MOUSE_BUTTON_8
                    && (SDLMouse.SDL_GetMouseState(null, null) & (1 << (value - 1))) != 0;
        };
    }

    /** Keeps the atlas movement state separate from vanilla key mappings and click counters. */
    private static final class AtlasInput extends ClientInput {
        private final Minecraft client;
        private final ClientInput previous;
        private final Toggle sneak;
        private final Toggle sprint;
        private boolean acceptingInput;

        AtlasInput(Minecraft client, ClientInput previous) {
            this.client = client;
            this.previous = previous;
            keyPresses = previous.keyPresses;
            moveVector = previous.getMoveVector();
            sneak = new Toggle(keyPresses.shift());
            sprint = new Toggle(keyPresses.sprint());
        }

        /** Samples movement bindings before vanilla applies player physics. */
        @Override
        public void tick() {
            if (!(client.gui.screen() instanceof MapScreen map)) {
                // A screen can change within the same client tick, before the bridge is detached.
                previous.tick();
                keyPresses = previous.keyPresses;
                moveVector = previous.getMoveVector();
                return;
            }
            if (!client.isWindowActive() || client.gui.overlay() != null || !map.allowsMovement()) {
                keyPresses = Input.EMPTY;
                moveVector = Vec2.ZERO;
                acceptingInput = false;
                return;
            }

            Options options = client.options;
            boolean forward = held(options.keyUp);
            boolean backward = held(options.keyDown);
            boolean left = held(options.keyLeft);
            boolean right = held(options.keyRight);
            boolean crouching = sneak.read(held(options.keyShift), options.toggleCrouch().get(), acceptingInput);
            boolean sprinting = sprint.read(held(options.keySprint), options.toggleSprint().get(), acceptingInput);
            keyPresses = new Input(forward, backward, left, right, held(options.keyJump), crouching, sprinting);
            moveVector = new Vec2(impulse(left, right), impulse(forward, backward)).normalized();
            acceptingInput = true;
        }

        private static float impulse(boolean positive, boolean negative) {
            return positive == negative ? 0 : positive ? 1 : -1;
        }
    }

    /** A held key from another screen or from text entry must not count as a new toggle press. */
    private static final class Toggle {
        private boolean down;
        private boolean active;

        Toggle(boolean active) {
            this.active = active;
        }

        boolean read(boolean held, boolean toggle, boolean acceptingInput) {
            if (toggle && acceptingInput && held && !down) {
                active = !active;
            }
            down = held;
            return toggle ? active : held;
        }
    }
}
