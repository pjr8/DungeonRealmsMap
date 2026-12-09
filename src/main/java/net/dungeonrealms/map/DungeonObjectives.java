package net.dungeonrealms.map;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** Tracks the keys carried and the server-confirmed hand-ins for the current dungeon visit. */
final class DungeonObjectives {
    static final int READY_COLOR = 0xff6dffe1;
    private static final int CHECK_INTERVAL = 4;

    record Objective(MapPack.Layer layer, MapPack.Point point, BlockPos counter, BlockPos signal) {
        boolean complete(ClientLevel world, BlockState state) {
            return switch (point.handIn().trigger()) {
                case HOPPER -> state.is(Blocks.REDSTONE_BLOCK) && world.getBlockState(counter).is(Blocks.HOPPER);
                case PEDESTAL -> state.is(Blocks.END_PORTAL_FRAME) && state.getValue(BlockStateProperties.EYE);
            };
        }
    }

    private final MapState state;
    private final List<Objective> entries = new ArrayList<>();
    private final Set<String> relevantItems = new HashSet<>();
    private final Set<String> carried = new HashSet<>();
    private final Set<String> ready = new HashSet<>();
    private ClientLevel world;
    private MapPack pack;
    private int checkDelay;

    DungeonObjectives(MapState state) {
        this.state = state;
    }

    void tick(ClientLevel level, LocalPlayer player, MapPack livePack, MapPack.Layer liveLayer) {
        if (level != world || livePack != pack) {
            bind(level, livePack);
        }
        if (entries.isEmpty() || --checkDelay > 0) {
            return;
        }
        checkDelay = CHECK_INTERVAL;

        carried.clear();
        for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
            readCarriedItem(stack);
        }
        readCarriedItem(player.getOffhandItem());

        ready.clear();
        for (Objective entry : entries) {
            String id = entry.point().id();
            if (state.handInConfirmed(entry.layer(), id)) {
                continue;
            }
            BlockPos signal = entry.signal();
            if (WorldRouteTerrain.loaded(level, signal.getX(), signal.getZ())
                    && entry.complete(level, level.getBlockState(signal))) {
                state.confirmHandIn(entry.layer(), id);
            } else if (acceptsCarriedItem(entry.point().handIn())) {
                ready.add(id);
            }
        }
        state.setReadyHandIns(liveLayer, ready);
    }

    private void readCarriedItem(ItemStack stack) {
        var custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom != null) {
            String id = custom.copyTag().getCompoundOrEmpty("PublicBukkitValues")
                    .getStringOr("dr:custom_item_id", "");
            if (relevantItems.contains(id)) {
                carried.add(id);
            }
        }
    }

    private boolean acceptsCarriedItem(MapPack.HandIn handIn) {
        for (String key : handIn.items()) {
            if (carried.contains(key)) {
                return true;
            }
        }
        return false;
    }

    void onBlockUpdate(ClientLevel level, BlockPos position, BlockState block) {
        if (level != world || !(block.is(Blocks.REDSTONE_BLOCK) || block.is(Blocks.END_PORTAL_FRAME))) {
            return;
        }
        for (Objective entry : entries) {
            if (position.equals(entry.signal()) && entry.complete(level, block)) {
                state.confirmHandIn(entry.layer(), entry.point().id());
            }
        }
    }

    Objective nearestReady(MapPack.Layer liveLayer, double x, double y, double z) {
        Objective nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (Objective entry : entries) {
            MapPack.Point point = entry.point();
            if (!state.handInReady(entry.layer(), point.id())
                    || !state.visible(entry.layer(), point.category(), true)) {
                continue;
            }
            double dx = point.x() - x;
            double dy = point.y() - y;
            double dz = point.z() - z;
            double next = dx * dx + dy * dy + dz * dz;
            boolean onFloor = entry.layer() == liveLayer;
            boolean nearestOnFloor = nearest != null && nearest.layer() == liveLayer;
            if (nearest == null || onFloor && !nearestOnFloor || onFloor == nearestOnFloor && next < distance) {
                nearest = entry;
                distance = next;
            }
        }
        return nearest;
    }

    private void bind(ClientLevel level, MapPack livePack) {
        clear();
        world = level;
        pack = livePack;
        for (MapPack.Layer layer : pack.maps()) {
            for (MapPack.Point point : layer.points()) {
                MapPack.HandIn handIn = point.handIn();
                if (handIn != null) {
                    BlockPos counter = BlockPos.containing(point.x(), point.y(), point.z());
                    BlockPos signal = handIn.trigger() == MapPack.HandInTrigger.HOPPER ? counter.below() : counter;
                    entries.add(new Objective(layer, point, counter, signal));
                    relevantItems.addAll(handIn.items());
                }
            }
        }
        if (entries.isEmpty()) {
            state.setReadyHandIns(pack.maps().getFirst(), Set.of());
        }
    }

    void clear() {
        world = null;
        pack = null;
        entries.clear();
        relevantItems.clear();
        carried.clear();
        ready.clear();
        checkDelay = 0;
    }
}
