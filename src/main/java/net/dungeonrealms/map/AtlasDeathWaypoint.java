package net.dungeonrealms.map;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.Objects;

/** Records the local player's death location before respawn moves them elsewhere. */
final class AtlasDeathWaypoint {
    private static final int GHOST_CONFIRMATION_TICKS = 20;
    private static final String SLAIN = " was slain by ";
    private static final String DIED = " died.";

    private ClientPacketListener connection;
    private GlobalPos lastVanillaDeath;
    private GlobalPos recordedVanillaDeath;
    private boolean wasDead;
    private PendingDeath pending;
    private int ticks;

    void tick(Minecraft client, MapController controller) {
        LocalPlayer player = client.player;
        ClientPacketListener currentConnection = client.getConnection();
        if (player == null || client.level == null || currentConnection == null) {
            reset();
            return;
        }
        if (connection != currentConnection) {
            attach(currentConnection, player);
        }
        ticks++;
        ResourceKey<Level> dimension = client.level.dimension();
        boolean dead = player.isDeadOrDying();
        if (dead && !wasDead && controller.recordDeathLocation(dimension, player.getX(), player.getBlockY(),
                player.getZ())) {
            recordedVanillaDeath = GlobalPos.of(dimension, player.blockPosition());
            pending = null;
        }
        wasDead = dead;

        GlobalPos vanillaDeath = player.getLastDeathLocation().orElse(null);
        if (!Objects.equals(vanillaDeath, lastVanillaDeath)) {
            if (vanillaDeath != null && !vanillaDeath.equals(recordedVanillaDeath)) {
                var pos = vanillaDeath.pos();
                controller.recordDeathLocation(vanillaDeath.dimension(), pos.getX() + 0.5, pos.getY(),
                        pos.getZ() + 0.5);
            }
            lastVanillaDeath = vanillaDeath;
            recordedVanillaDeath = null;
        }

        if (pending != null) {
            if (ticks - pending.receivedTick() > GHOST_CONFIRMATION_TICKS || !dimension.equals(pending.dimension())) {
                pending = null;
            } else if (player.isSpectator()) {
                controller.recordDeathLocation(pending.dimension(), pending.x(), pending.y(), pending.z());
                pending = null;
            }
        }
    }

    void observeAnnouncement(Minecraft client, String text) {
        LocalPlayer player = client.player;
        ClientPacketListener currentConnection = client.getConnection();
        if (player == null || client.level == null || currentConnection == null || player.isSpectator()
                || !matchesAnnouncement(text, player.getScoreboardName())) {
            return;
        }
        if (connection != currentConnection) {
            attach(currentConnection, player);
        }
        pending = new PendingDeath(client.level.dimension(), player.getX(), player.getBlockY(), player.getZ(), ticks);
    }

    void reset() {
        connection = null;
        lastVanillaDeath = null;
        recordedVanillaDeath = null;
        wasDead = false;
        pending = null;
        ticks = 0;
    }

    private void attach(ClientPacketListener currentConnection, LocalPlayer player) {
        reset();
        connection = currentConnection;
        lastVanillaDeath = player.getLastDeathLocation().orElse(null);
    }

    static boolean matchesAnnouncement(String message, String username) {
        String plain = ChatFormatting.stripFormatting(message);
        if (plain == null || username == null || username.isEmpty()) {
            return false;
        }
        int endOfVictim = plain.indexOf(SLAIN);
        if (endOfVictim < 0 && plain.endsWith(DIED)) {
            endOfVictim = plain.length() - DIED.length();
        }
        int startOfVictim = endOfVictim - username.length();
        return startOfVictim >= 0 && plain.regionMatches(true, startOfVictim, username, 0, username.length())
                && (startOfVictim == 0 || Character.isWhitespace(plain.charAt(startOfVictim - 1)));
    }

    private record PendingDeath(ResourceKey<Level> dimension, double x, int y, double z, int receivedTick) {}
}
