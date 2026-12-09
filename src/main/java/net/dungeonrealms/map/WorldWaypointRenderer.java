package net.dungeonrealms.map;

import java.util.ArrayList;
import java.util.List;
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

/** Submits the terrain route, waypoint beam and distance label to the world renderer. */
final class WorldWaypointRenderer {
    private static final RenderStateDataKey<Beacon> BEACON = RenderStateDataKey.create(() -> "DungeonRealms waypoint");
    private static final RenderStateDataKey<Route> ROUTE = RenderStateDataKey.create(() -> "DungeonRealms walking route");
    private static final int MAX_ROUTE_EDGES = 256;
    private static final double MAX_ROUTE_LENGTH = 144.0;
    private static final double ROUTE_LIFT = 0.08;
    private static final double ARROW_SPACING = 3.0;

    private List<Vec3> previousPath = List.of();
    private List<Segment> routeSegments = List.of();

    private WorldWaypointRenderer() {
    }

    /** Registers extraction and drawing for world navigation overlays. */
    static void register(MapController controller) {
        WorldWaypointRenderer renderer = new WorldWaypointRenderer();
        LevelExtractionEvents.END_EXTRACTION.register(context -> renderer.extract(context, controller));
        LevelRenderEvents.BEFORE_GIZMOS.register(WorldWaypointRenderer::draw);
    }

    private void extract(LevelExtractionContext context, MapController controller) {
        FabricRenderState renderState = (FabricRenderState) context.levelState();
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = context.level();
        if (minecraft.level != level || minecraft.gui.hud.isHidden() || minecraft.gui.screen() != null) {
            renderState.setData(BEACON, null);
            renderState.setData(ROUTE, null);
            return;
        }
        renderState.setData(BEACON, activeBeacon(minecraft, level, controller));
        renderState.setData(ROUTE, activeRoute(controller));
    }

    private static Beacon activeBeacon(Minecraft minecraft, ClientLevel level, MapController controller) {
        MapState state = controller.state();
        if (!state.showBeacon()) {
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

    private Route activeRoute(MapController controller) {
        MapState state = controller.state();
        List<Vec3> path = state.routeVisible() ? controller.worldNavigationPath() : List.of();
        if (!path.equals(previousPath)) {
            routeSegments = buildRouteSegments(path);
            previousPath = path;
        }
        if (routeSegments.isEmpty()) {
            return null;
        }
        int alpha = (state.routeOpacity() * 255 + 50) / 100;
        return new Route(routeSegments, alpha << 24 | state.routeColor(), state.routeWidth());
    }

    private static List<Segment> buildRouteSegments(List<Vec3> path) {
        if (path.size() < 2) {
            return List.of();
        }
        List<Segment> lines = new ArrayList<>();
        Vec3 start = path.getFirst().add(0, ROUTE_LIFT, 0);
        double distance = 0.0;
        double nextArrow = 2.7;
        int edges = Math.min(path.size() - 1, MAX_ROUTE_EDGES);
        for (int i = 1; i <= edges && distance < MAX_ROUTE_LENGTH; i++) {
            Vec3 end = path.get(i).add(0, ROUTE_LIFT, 0);
            double length = start.distanceTo(end);
            if (length < 0.001) {
                continue;
            }
            double section = Math.min(length, MAX_ROUTE_LENGTH - distance);
            lines.add(new Segment(start, section == length ? end : start.lerp(end, section / length)));
            while (nextArrow <= distance + section) {
                double offset = nextArrow - distance;
                if (offset >= 0.46) {
                    addChevron(lines, start, end, offset / length, length);
                }
                nextArrow += ARROW_SPACING;
            }
            distance += section;
            start = end;
        }
        return List.copyOf(lines);
    }

    private static void addChevron(List<Segment> lines, Vec3 start, Vec3 end, double along, double length) {
        double dx = end.x() - start.x();
        double dz = end.z() - start.z();
        double horizontal = Math.hypot(dx, dz);
        if (horizontal < length * 0.8) {
            return;
        }
        Vec3 tip = start.lerp(end, along);
        Vec3 tail = start.lerp(end, along - 0.42 / length);
        double sideX = -dz * 0.24 / horizontal;
        double sideZ = dx * 0.24 / horizontal;
        lines.add(new Segment(tail.add(sideX, 0, sideZ), tip));
        lines.add(new Segment(tail.add(-sideX, 0, -sideZ), tip));
    }

    private static double estimateGround(ClientLevel level, MapState.Waypoint waypoint, double fallback) {
        int x = Mth.floor(waypoint.x());
        int z = Mth.floor(waypoint.z());
        LevelChunk chunk = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(x),
                SectionPos.blockToSectionCoord(z));
        return chunk == null ? fallback : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1;
    }

    private static void draw(LevelRenderContext context) {
        FabricRenderState renderState = (FabricRenderState) context.levelState();
        Beacon beacon = renderState.getData(BEACON);
        Route route = renderState.getData(ROUTE);
        if (beacon == null && route == null) {
            return;
        }
        try (Gizmos.TemporaryCollection collection = context.levelRenderer().collectPerFrameRenderThreadGizmos()) {
            if (route != null) {
                // Keep the walking route in the ordinary depth-tested gizmo pass.
                for (Segment segment : route.lines()) {
                    Gizmos.line(segment.start(), segment.end(), route.color(), route.width());
                }
            }
            if (beacon != null) {
                drawBeacon(beacon);
            }
        }
    }

    private static void drawBeacon(Beacon beacon) {
        Vec3 base = beacon.base();
        Vec3 top = new Vec3(base.x(), beacon.top(), base.z());
        Gizmos.line(base, top, 0x60000000 | (beacon.color() & 0x00ffffff), 5.0f).setAlwaysOnTop();
        Gizmos.line(base, top, beacon.color(), 1.6f).setAlwaysOnTop();
        Gizmos.circle(base.add(0, 0.07, 0), 1.0f, GizmoStyle.stroke(beacon.color(), 1.5f)).setAlwaysOnTop();
        Gizmos.billboardText(beacon.label(), base.add(0, 1.7 + beacon.scale() * 0.32, 0),
                TextGizmo.Style.forColorAndCentered(AtlasTheme.TEXT).withScale(beacon.scale())).setAlwaysOnTop();
    }

    private record Segment(Vec3 start, Vec3 end) {
    }

    private record Route(List<Segment> lines, int color, float width) {
    }

    private record Beacon(Vec3 base, double top, int color, String label, float scale) {
    }
}
