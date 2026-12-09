package net.dungeonrealms.map;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;

/** Registers the DungeonRealms atlas, navigation keys and client overlays. */
public final class DungeonRealmsMapClient implements ClientModInitializer {
    public static final String ID = "dungeonrealmsmap";
    static final String TEMPORARY_WAYPOINT_KEY = "key." + ID + ".temporary_waypoint";
    private static MapController mapController;

    /** Wires the client-only map features into Fabric. */
    @Override
    public void onInitializeClient() {
        MapController controller = new MapController(FabricLoader.getInstance().getConfigDir().resolve(ID));
        mapController = controller;
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(ID, "navigation"));
        KeyMapping open = bind(category, "open_map", InputConstants.KEY_M);
        KeyMapping minimap = bind(category, "toggle_minimap", InputConstants.KEY_J);
        KeyMapping reload = bind(category, "reload_pack", InputConstants.KEY_F8);
        KeyMapping clear = bind(category, "clear_waypoint", InputConstants.KEY_BACKSPACE);
        KeyMappingHelper.registerKeyMapping(new KeyMapping(TEMPORARY_WAYPOINT_KEY, InputConstants.Type.MOUSE,
                InputConstants.MOUSE_BUTTON_MIDDLE, category));
        MapHud.register(controller);
        WorldWaypointRenderer.register(controller);
        AtlasChatWaypoints.register(controller);
        AtlasMovement.register();
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> controller.reload());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> controller.close());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(controller::onDisconnect));
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) {
                Minecraft client = Minecraft.getInstance();
                String text = message.getString();
                controller.onDeathAnnouncement(client, text);
                controller.observeDungeonName(client, DungeonNames.fromAnnouncement(text));
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            controller.tick(client);
            handleKeys(client, controller, open, minimap, reload, clear);
        });
    }

    /** Receives the entrance title displayed by the server. */
    public static void onDungeonTitle(Component title) {
        if (mapController != null) {
            mapController.observeDungeonName(Minecraft.getInstance(), DungeonNames.fromTitle(title));
        }
    }

    /** Forwards observed server updates without changing the world or player inventory. */
    public static void onDungeonBlockUpdate(ClientLevel level, BlockPos position, BlockState block) {
        if (mapController != null) {
            mapController.dungeonObjectives().onBlockUpdate(level, position, block);
        }
    }

    private static void handleKeys(Minecraft client, MapController controller, KeyMapping open, KeyMapping minimap,
                                   KeyMapping reload, KeyMapping clear) {
        while (open.consumeClick()) {
            if (canUseWorldKeys(client)) {
                controller.focusLiveMap();
                client.gui.setScreen(new MapScreen(controller));
            }
        }
        while (minimap.consumeClick()) {
            if (canUseWorldKeys(client)) {
                MapState state = controller.state();
                state.setMinimap(!state.minimap());
                message(client, state.minimap() ? "Minimap enabled" : "Minimap hidden");
            }
        }
        while (reload.consumeClick()) {
            if (canUseWorldKeys(client)) {
                controller.reload();
                message(client, "Reloading map packs...");
            }
        }
        while (clear.consumeClick()) {
            MapPack.Layer layer = controller.liveLayer();
            if (canUseWorldKeys(client) && layer != null) {
                controller.state().clearActive(layer);
            }
        }
    }

    private static boolean canUseWorldKeys(Minecraft client) {
        return client.gui.screen() == null && client.player != null;
    }

    private static KeyMapping bind(KeyMapping.Category category, String name, int key) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping("key." + ID + "." + name, key, category));
    }

    private static void message(Minecraft client, String text) {
        client.gui.hud.setOverlayMessage(Component.literal(text), false);
    }
}
