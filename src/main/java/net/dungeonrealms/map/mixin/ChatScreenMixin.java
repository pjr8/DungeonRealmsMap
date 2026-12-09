package net.dungeonrealms.map.mixin;

import net.dungeonrealms.map.AtlasChatWaypoints;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Gives coordinate links a client-only click action in chat. */
@Mixin(ChatScreen.class)
abstract class ChatScreenMixin {
    @Inject(method = "handleComponentClicked", at = @At("HEAD"), cancellable = true)
    private void dungeonrealmsmap$handleWaypointClick(Style style, boolean insertion,
                                                    CallbackInfoReturnable<Boolean> callback) {
        if (!insertion && AtlasChatWaypoints.handleClick(style)) {
            callback.setReturnValue(true);
        }
    }
}
