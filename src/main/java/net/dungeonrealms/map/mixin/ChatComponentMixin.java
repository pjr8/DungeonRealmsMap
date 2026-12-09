package net.dungeonrealms.map.mixin;

import net.dungeonrealms.map.AtlasChatWaypoints;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Decorates only the displayed chat lines and leaves the original chat history intact. */
@Mixin(ChatComponent.class)
abstract class ChatComponentMixin {
    @ModifyVariable(method = "addMessageToDisplayQueue", at = @At("HEAD"), argsOnly = true)
    private GuiMessage dungeonrealmsmap$addCoordinateLinks(GuiMessage message) {
        return AtlasChatWaypoints.forDisplay(message);
    }
}
