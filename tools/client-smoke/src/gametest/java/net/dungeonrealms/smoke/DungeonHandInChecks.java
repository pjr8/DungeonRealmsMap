package net.dungeonrealms.smoke;

import static net.dungeonrealms.smoke.AtlasTestUi.call;
import static net.dungeonrealms.smoke.AtlasTestUi.check;
import static net.dungeonrealms.smoke.AtlasTestUi.field;
import static net.dungeonrealms.smoke.AtlasTestUi.hasColor;
import static net.dungeonrealms.smoke.AtlasTestUi.list;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

/** Uses synced inventory and blocks to verify live dungeon objective state. */
final class DungeonHandInChecks {
    private static final String HOPPER = "locked-gate";
    private static final String PEDESTAL = "fixture-pedestal";

    private DungeonHandInChecks() {}

    static void verify(ClientGameTestContext context, TestSingleplayerContext world, Object controller,
                       Object state, Object layer) throws Exception {
        setBlock(world, "-241 -59 412", "minecraft:hopper");
        setBlock(world, "-231 -59 412", "minecraft:end_portal_frame[eye=false]");

        world.getServer().runCommand("give @a minecraft:trial_key 1");
        awaitItem(context, "trial_key", true);
        context.waitTicks(4);
        check(!ready(context, state, layer, HOPPER), "An ordinary trial key does not highlight a dungeon hand-in");

        give(world, "trial_key", "fixture_key");
        context.waitFor(client -> Boolean.TRUE.equals(call(state, "handInReady", layer, HOPPER)), 100);
        context.waitFor(client -> drawsMarker(controller, HOPPER, "ready"), 100);
        check(hasColor(context.takeScreenshot("dungeon-key-ready"), 0x6dffe1, 12),
                "Carrying a matching server key highlights its hand-in on the minimap");
        check(!ready(context, state, layer, PEDESTAL), "A hopper key does not highlight an unrelated pedestal");

        world.getServer().runCommand("clear @a minecraft:trial_key");
        context.waitFor(client -> !Boolean.TRUE.equals(call(state, "handInReady", layer, HOPPER)), 100);
        check(!completed(context, state, layer, HOPPER), "Removing a key without a hand-in signal leaves the objective open");

        give(world, "trial_key", "fixture_key");
        context.waitFor(client -> Boolean.TRUE.equals(call(state, "handInReady", layer, HOPPER)), 100);
        setBlock(world, "-241 -60 412", "minecraft:redstone_block");
        context.waitFor(client -> client.level != null
                && client.level.getBlockState(new BlockPos(-241, -60, 412)).is(Blocks.REDSTONE_BLOCK), 100);
        check(context.computeOnClient(client -> client.level.getBlockState(new BlockPos(-241, -59, 412)).is(Blocks.HOPPER)),
                "The test hopper remains at the tracked position after activation");
        context.waitFor(client -> Boolean.TRUE.equals(call(state, "handInConfirmed", layer, HOPPER)), 100);
        context.waitFor(client -> drawsMarker(controller, HOPPER, "completed"), 100);
        check(completed(context, state, layer, HOPPER) && !ready(context, state, layer, HOPPER),
                "A server-powered hopper shows a completion check instead of a key highlight");
        setBlock(world, "-241 -60 412", "minecraft:red_wool");
        context.waitTicks(4);
        check(completed(context, state, layer, HOPPER), "A completed hand-in stays done after its block signal resets");

        world.getServer().runCommand("item replace entity @a weapon.offhand with " + item("ender_eye", "fixture_blue_key"));
        context.waitFor(client -> Boolean.TRUE.equals(call(state, "handInReady", layer, PEDESTAL)), 100);
        setBlock(world, "-231 -59 412", "minecraft:end_portal_frame[eye=true]");
        context.waitFor(client -> drawsMarker(controller, PEDESTAL, "completed"), 100);
        check(completed(context, state, layer, PEDESTAL) && !ready(context, state, layer, PEDESTAL),
                "An alternate accepted key highlights its pedestal and the inserted eye marks it done");

        world.getServer().runCommand("clear @a minecraft:trial_key");
        world.getServer().runCommand("clear @a minecraft:ender_eye");
    }

    private static void awaitItem(ClientGameTestContext context, String name, boolean present) {
        context.waitFor(client -> present == client.player.getInventory().getNonEquipmentItems().stream()
                .anyMatch(stack -> stack.is(net.minecraft.core.registries.BuiltInRegistries.ITEM
                        .getValue(net.minecraft.resources.Identifier.withDefaultNamespace(name)))), 100);
    }

    private static boolean drawsMarker(Object controller, String id, String flag) {
        Object renderer = call(controller, "renderer");
        Object plan = field(renderer, "minimapPlan");
        return plan != null && list(call(plan, "layout"), "markers").stream().anyMatch(marker ->
                id.equals(call(marker, "id")) && Boolean.TRUE.equals(call(marker, flag)));
    }

    private static boolean ready(ClientGameTestContext context, Object state, Object layer, String id) {
        return context.computeOnClient(client -> Boolean.TRUE.equals(call(state, "handInReady", layer, id)));
    }

    private static boolean completed(ClientGameTestContext context, Object state, Object layer, String id) {
        return context.computeOnClient(client -> Boolean.TRUE.equals(call(state, "completed", layer, id)));
    }

    private static void give(TestSingleplayerContext world, String item, String id) {
        world.getServer().runCommand("give @a " + item(item, id));
    }

    private static String item(String material, String id) {
        return "minecraft:" + material
                + "[minecraft:custom_data={PublicBukkitValues:{\"dr:custom_item_id\":\"" + id + "\"}}] 1";
    }

    private static void setBlock(TestSingleplayerContext world, String coordinate, String block) {
        world.getServer().runCommand("execute in " + DungeonMapChecks.FIRST_INSTANCE + " run setblock "
                + coordinate + " " + block);
    }
}
