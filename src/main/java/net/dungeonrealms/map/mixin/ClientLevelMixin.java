package net.dungeonrealms.map.mixin;

import net.dungeonrealms.map.DungeonRealmsMapClient;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes server block updates for short dungeon hand-in signals. */
@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
    @Inject(method = "setServerVerifiedBlockState", at = @At("TAIL"))
    private void dungeonrealmsmap$observeHandIn(BlockPos position, BlockState block, int flags,
                                               CallbackInfo callback) {
        DungeonRealmsMapClient.onDungeonBlockUpdate((ClientLevel) (Object) this, position, block);
    }
}
