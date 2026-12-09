package net.dungeonrealms.map.mixin;

import net.dungeonrealms.map.DungeonRealmsMapClient;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes the dungeon title when the client receives it. */
@Mixin(Hud.class)
abstract class HudTitleMixin {
    @Inject(method = "setTitle", at = @At("TAIL"))
    private void dungeonrealmsmap$readDungeonTitle(Component title, CallbackInfo callback) {
        DungeonRealmsMapClient.onDungeonTitle(title);
    }
}
