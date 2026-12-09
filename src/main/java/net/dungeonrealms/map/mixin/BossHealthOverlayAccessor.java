package net.dungeonrealms.map.mixin;

import java.util.Map;
import java.util.UUID;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Reads the vanilla boss bars already visible to the player. */
@Mixin(BossHealthOverlay.class)
public interface BossHealthOverlayAccessor {
    /** @return The active client boss bars. */
    @Accessor("events")
    Map<UUID, LerpingBossEvent> dungeonrealmsmap$events();
}
