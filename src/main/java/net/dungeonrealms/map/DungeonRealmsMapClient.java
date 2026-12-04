package net.dungeonrealms.map;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Registers the DungeonRealms atlas, navigation keys and client overlays. */
public final class DungeonRealmsMapClient implements ClientModInitializer {
    public static final String ID = "dungeonrealmsmap";

    /** Wires the client-only map features into Fabric. */
    @Override
    public void onInitializeClient() {
        MapController controller = new MapController(FabricLoader.getInstance().getConfigDir().resolve(ID));
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(ID, "navigation"));
        KeyMapping open = bind(category, "open_map", InputConstants.KEY_M);
        KeyMapping minimap = bind(category, "toggle_minimap", InputConstants.KEY_J);
        KeyMapping reload = bind(category, "reload_pack", InputConstants.KEY_F8);
        KeyMapping clear = bind(category, "clear_waypoint", InputConstants.KEY_BACKSPACE);
        MapHud.register(controller);
        WorldWaypointRenderer.register(controller);
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> controller.reload());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> controller.close());
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            controller.tick(client);
            handleKeys(client, controller, open, minimap, reload, clear);
        });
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
