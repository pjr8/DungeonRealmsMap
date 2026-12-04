package net.dungeonrealms.map;

import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.util.Mth;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** Submits a client-only beam and distance label for the active waypoint. */
final class WorldWaypointRenderer {
    private static final RenderStateDataKey<Beacon> BEACON = RenderStateDataKey.create(() -> "DungeonRealms waypoint");

    private WorldWaypointRenderer() {
    }

    /** Registers the extraction and drawing callbacks for the waypoint beacon. */
    static void register(MapController controller) {
        LevelExtractionEvents.END_EXTRACTION.register(context -> extract(context, controller));
        LevelRenderEvents.BEFORE_GIZMOS.register(WorldWaypointRenderer::draw);
    }

    private static void extract(LevelExtractionContext context, MapController controller) {
        FabricRenderState renderState = (FabricRenderState) context.levelState();
        renderState.setData(BEACON, activeBeacon(context, controller));
    }

    private static Beacon activeBeacon(LevelExtractionContext context, MapController controller) {
        MapState state = controller.state();
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = context.level();
        if (!state.showBeacon() || minecraft.level != level || minecraft.gui.hud.isHidden()
                || minecraft.gui.screen() != null) {
            return null;
        }
        MapPack.Layer layer = controller.liveLayer();
        MapState.Waypoint waypoint = layer == null ? null : state.activeWaypoint(layer);
        if (waypoint == null) {
            return null;
        }
        MapController.PlayerPosition player = controller.player();
        if (player == null) {
            return null;
        }
        double ground = waypoint.y() == null ? estimateGround(level, waypoint, player.y()) : waypoint.y();
        double beamTop = Math.max(ground + 40, level.getMaxY());
        double distance = Math.hypot(waypoint.x() - player.x(), waypoint.z() - player.z());
        float scale = Mth.clamp((float) distance * 0.035f, 0.36f, 20f);
        String name = minecraft.font.plainSubstrByWidth(waypoint.name(), 180);
        return new Beacon(new Vec3(waypoint.x(), ground, waypoint.z()), beamTop,
                MapHud.waypointColor(waypoint), name + "  " + MapHud.distanceText(distance), scale);
    }

    private static double estimateGround(ClientLevel level, MapState.Waypoint waypoint, double fallback) {
        int x = Mth.floor(waypoint.x());
        int z = Mth.floor(waypoint.z());
        LevelChunk chunk = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(x),
                SectionPos.blockToSectionCoord(z));
        return chunk == null ? fallback : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1;
    }

    private static void draw(LevelRenderContext context) {
        Beacon beacon = ((FabricRenderState) context.levelState()).getData(BEACON);
        if (beacon == null) {
            return;
        }
        Vec3 base = beacon.base();
        Vec3 top = new Vec3(base.x(), beacon.top(), base.z());
        try (Gizmos.TemporaryCollection collection = context.levelRenderer().collectPerFrameRenderThreadGizmos()) {
            Gizmos.line(base, top, 0x60000000 | (beacon.color() & 0x00ffffff), 5.0f).setAlwaysOnTop();
            Gizmos.line(base, top, beacon.color(), 1.6f).setAlwaysOnTop();
            Gizmos.circle(base.add(0, 0.07, 0), 1.0f, GizmoStyle.stroke(beacon.color(), 1.5f)).setAlwaysOnTop();
            Gizmos.billboardText(beacon.label(), base.add(0, 1.7 + beacon.scale() * 0.32, 0),
                    TextGizmo.Style.forColorAndCentered(AtlasTheme.TEXT).withScale(beacon.scale())).setAlwaysOnTop();
        }
    }

    private record Beacon(Vec3 base, double top, int color, String label, float scale) {
    }
}
