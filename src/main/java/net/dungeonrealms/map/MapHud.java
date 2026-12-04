package net.dungeonrealms.map;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3x2fStack;

/** Draws a live terrain chart, compass, and active waypoint information. */
final class MapHud {
    private static final int MARGIN = 8;
    private static final int FRAME = 3;
    private static final int HEADER = 15;
    private static final int FOOTER = 13;
    private static final int NAVIGATION_HEIGHT = 24;
    private static final int NAVIGATION_GAP = 4;
    private static final int MINIMUM_MAP_SIZE = 64;
    private static final int HOTBAR_HALF_WIDTH = 96;
    private static final int HOTBAR_CLEARANCE = 42;
    private static final int COMPASS_FACE = 0xde0b151d;
    private static final String[] CARDINALS = {"N", "E", "S", "W"};
    private static final String[] BEARINGS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    private final MapController controller;
    private Coordinates coordinates;
    private Ruler ruler;

    private MapHud(MapController controller) {
        this.controller = controller;
    }

    /** Registers the minimap with the vanilla HUD visibility condition. */
    static void register(MapController controller) {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath(DungeonRealmsMapClient.ID, "minimap"), new MapHud(controller)::extract);
    }

    private void extract(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.gui.screen() != null || graphics.guiWidth() < 130
                || graphics.guiHeight() < 42) {
            return;
        }
        MapPack.Layer layer = controller.liveLayer();
        MapPack pack = controller.livePack();
        if (layer == null || pack == null) {
            return;
        }

        MapState state = controller.state();
        MapState.Waypoint waypoint = state.activeWaypoint(layer);
        Layout layout = state.minimap() ? Layout.fit(graphics.guiWidth(), graphics.guiHeight(), state,
                !client.player.getActiveEffects().isEmpty(), waypoint != null) : null;
        if (layout == null && waypoint == null) {
            return;
        }

        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        Vec3 position = client.player.getPosition(partialTick);
        MapController.PlayerPosition player = new MapController.PlayerPosition(position.x(), position.y(), position.z(),
                client.player.getViewYRot(partialTick));
        Target target = waypoint == null ? null : Target.from(waypoint, player);
        if (layout != null) {
            extractMinimap(graphics, client.font, pack, layer, state, player, target, layout);
        } else {
            int limit = Math.min(195, graphics.guiWidth() - 12);
            int width = Math.clamp(client.font.width(waypoint.name()) + 30, Math.min(124, limit), limit);
            drawNavigation(graphics, client.font, target, (graphics.guiWidth() - width) / 2,
                    Math.max(MARGIN, graphics.guiHeight() - 74), width, true);
        }
    }

    private void extractMinimap(GuiGraphicsExtractor graphics, Font font, MapPack pack, MapPack.Layer layer,
                                MapState state, MapController.PlayerPosition player, Target target, Layout layout) {
        double rotation = state.rotate() ? -headingRadians(player.yaw()) : 0;
        int mapTop = layout.top() + HEADER;
        int mapLeft = layout.left() + FRAME;
        MapView view = new MapView(mapLeft, mapTop, mapLeft + layout.size(), mapTop + layout.size(),
                player.x(), player.z(), state.minimapZoom(), rotation);
        int chartHeight = HEADER + layout.size() + FOOTER;
        AtlasTheme.panel(graphics, layout.left(), layout.top(), layout.width(), chartHeight);

        MapRenderer renderer = controller.renderer();
        renderer.render(graphics, pack, layer, state, view, true, null, controller.highlightedRoute(layer));
        MapRenderer.drawPlayer(graphics, view, player);

        graphics.nextStratum();
        rim(graphics, view);
        drawCompass(graphics, font, view);
        if (target != null) {
            drawEdgePointer(graphics, view, target);
        }
        String area = renderer.areaName(layer, state, player.x(), player.z());
        graphics.text(font, truncate(font, area, layout.width() - 26), layout.left() + 7, layout.top() + 4,
                AtlasTheme.TEXT, false);
        int modeX = layout.left() + layout.width() - 10;
        if (state.rotate()) {
            drawDirection(graphics, modeX, layout.top() + 8, (float) -Math.PI / 2, AtlasTheme.GOLD);
        } else {
            graphics.centeredText(font, "N", modeX, layout.top() + 4, AtlasTheme.GOLD);
        }
        drawReadout(graphics, font, view, player);
        if (target != null) {
            drawNavigation(graphics, font, target, layout.left(), view.bottom() + FOOTER + NAVIGATION_GAP,
                    layout.width(), false);
        }
    }

    private static void rim(GuiGraphicsExtractor graphics, MapView view) {
        graphics.outline(view.left() - 1, view.top() - 1, view.width() + 2, view.height() + 2, AtlasTheme.INK);
        int brass = 0xbef0cc83;
        for (int horizontal = 0; horizontal < 2; horizontal++) {
            int x = horizontal == 0 ? view.left() : view.right() - 1;
            int dx = horizontal == 0 ? 4 : -4;
            for (int vertical = 0; vertical < 2; vertical++) {
                int y = vertical == 0 ? view.top() : view.bottom() - 1;
                int dy = vertical == 0 ? 4 : -4;
                graphics.horizontalLine(Math.min(x, x + dx), Math.max(x, x + dx), y, brass);
                graphics.verticalLine(x, Math.min(y, y + dy), Math.max(y, y + dy), brass);
            }
        }
    }

    private static void drawCompass(GuiGraphicsExtractor graphics, Font font, MapView view) {
        double centerX = view.centerScreenX();
        double centerY = view.centerScreenY();
        double radius = view.width() / 2.0 - 7;
        double dx = Math.sin(view.rotationRadians());
        double dy = -Math.cos(view.rotationRadians());
        // Quarter turns share the same intersection distance to the square rim.
        double step = radius / Math.max(Math.abs(dx), Math.abs(dy));
        for (int i = 0; i < CARDINALS.length; i++) {
            int x = (int) Math.round(centerX + dx * step);
            int y = (int) Math.round(centerY + dy * step);
            graphics.fill(x - 5, y - 5, x + 5, y + 6, COMPASS_FACE);
            graphics.text(font, CARDINALS[i], x - font.width(CARDINALS[i]) / 2, y - 4,
                    i == 0 ? AtlasTheme.GOLD : AtlasTheme.TEXT, false);
            double previousX = dx;
            dx = -dy;
            dy = previousX;
        }
    }

    private static void drawEdgePointer(GuiGraphicsExtractor graphics, MapView view, Target target) {
        MapState.Waypoint waypoint = target.waypoint();
        double centerX = view.centerScreenX();
        double centerY = view.centerScreenY();
        double dx = view.screenX(waypoint.x(), waypoint.z()) - centerX;
        double dy = view.screenY(waypoint.x(), waypoint.z()) - centerY;
        double edge = Math.max(Math.abs(dx), Math.abs(dy));
        double radius = view.width() / 2.0;
        if (edge <= radius - 5) {
            return;
        }
        double step = (radius - 17) / edge;
        drawDirection(graphics, (float) (centerX + dx * step), (float) (centerY + dy * step),
                (float) Math.atan2(dy, dx), target.color());
    }

    private void drawReadout(GuiGraphicsExtractor graphics, Font font, MapView view,
                             MapController.PlayerPosition player) {
        int x = Mth.floor(player.x());
        int y = Mth.floor(player.y());
        int z = Mth.floor(player.z());
        if (coordinates == null || coordinates.x() != x || coordinates.y() != y || coordinates.z() != z) {
            coordinates = new Coordinates(x, y, z, x + ", " + y + ", " + z);
        }
        int baseline = view.bottom() + 3;
        if (view.width() >= 108) {
            fitText(graphics, font, coordinates.text(), view.left() + 4, baseline, view.width() - 42,
                    AtlasTheme.MUTED, false);
            drawRuler(graphics, font, view);
        } else {
            fitText(graphics, font, coordinates.text(), (int) view.centerScreenX(), baseline, view.width() - 6,
                    AtlasTheme.MUTED, true);
        }
    }

    private void drawRuler(GuiGraphicsExtractor graphics, Font font, MapView view) {
        if (ruler == null || ruler.zoom() != view.zoom()) {
            ruler = Ruler.atZoom(view.zoom());
        }
        int right = view.right() - 4;
        int left = right - ruler.width();
        int line = view.bottom() + 10;
        graphics.horizontalLine(left, right, line, AtlasTheme.MUTED);
        graphics.fill(left, line - 1, left + 1, line + 2, AtlasTheme.MUTED);
        graphics.fill(right, line - 1, right + 1, line + 2, AtlasTheme.MUTED);
        fitText(graphics, font, ruler.label(), (left + right) / 2, view.bottom() + 1, 29, AtlasTheme.MUTED, true);
    }

    private static void drawNavigation(GuiGraphicsExtractor graphics, Font font, Target target, int x, int y,
                                       int width, boolean standalone) {
        AtlasTheme.panel(graphics, x, y, width, NAVIGATION_HEIGHT);
        boolean arrived = target.arrived();
        int emphasis = arrived ? AtlasTheme.CYAN : AtlasTheme.GOLD;
        graphics.fill(x + 2, y + 4, x + 3, y + NAVIGATION_HEIGHT - 4, emphasis);
        int iconY = y + NAVIGATION_HEIGHT / 2;
        if (standalone && !arrived) {
            drawDirection(graphics, x + 10, iconY, (float) target.relativeBearing() - (float) Math.PI / 2, emphasis);
        } else {
            AtlasTheme.icon(graphics, arrived ? AtlasTheme.Icon.CHECK : AtlasTheme.Icon.PIN,
                    x + 10, iconY, emphasis);
        }
        int contentX = x + 20;
        int contentWidth = width - 25;
        graphics.text(font, truncate(font, target.waypoint().name(), contentWidth), contentX, y + 3,
                AtlasTheme.TEXT, false);
        String status = arrived ? "Arrived" : target.status(font, contentWidth);
        fitText(graphics, font, status, contentX, y + 13, contentWidth, emphasis, false);
    }

    static String distanceText(double distance) {
        if (distance < 10_000) {
            return Math.round(distance) + " m";
        }
        long tenths = Math.round(distance / 100);
        return tenths / 10 + "." + tenths % 10 + " km";
    }

    static int waypointColor(MapState.Waypoint waypoint) {
        return waypoint.color() == 0 ? AtlasTheme.GOLD : waypoint.color() | 0xff000000;
    }

    private static double headingRadians(float yaw) {
        return Math.toRadians(yaw + 180.0);
    }

    private static String truncate(Font font, String text, int width) {
        if (font.width(text) <= width) {
            return text;
        }
        int ellipsis = font.width("…");
        return width > ellipsis ? font.plainSubstrByWidth(text, width - ellipsis) + "…" : "";
    }

    private static void fitText(GuiGraphicsExtractor graphics, Font font, String text, int x, int y, int maxWidth,
                                int color, boolean centered) {
        int width = font.width(text);
        int offset = centered ? -width / 2 : 0;
        if (width <= maxWidth) {
            graphics.text(font, text, x + offset, y, color, false);
            return;
        }
        float scale = (float) maxWidth / width;
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.translate(x, y + (1 - scale) * 3).scale(scale);
            graphics.text(font, text, offset, 0, color, false);
        } finally {
            pose.popMatrix();
        }
    }

    private static void drawDirection(GuiGraphicsExtractor graphics, float x, float y, float angle, int color) {
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.translate(x, y).rotate(angle);
            graphics.fill(-5, -4, -1, 5, AtlasTheme.INK);
            graphics.fill(-3, -3, 2, 4, AtlasTheme.INK);
            graphics.fill(-1, -2, 5, 3, AtlasTheme.INK);
            graphics.fill(-4, -3, -2, 4, color);
            graphics.fill(-2, -2, 0, 3, color);
            graphics.fill(0, -1, 2, 2, color);
            graphics.fill(2, 0, 4, 1, color);
        } finally {
            pose.popMatrix();
        }
    }

    private record Target(MapState.Waypoint waypoint, int color, double distance, double elevation, double bearing,
                          double relativeBearing) {
        static Target from(MapState.Waypoint waypoint, MapController.PlayerPosition player) {
            double dx = waypoint.x() - player.x();
            double dz = waypoint.z() - player.z();
            double elevation = waypoint.y() == null ? 0 : waypoint.y() - player.y();
            double bearing = Math.atan2(dx, -dz);
            return new Target(waypoint, waypointColor(waypoint), Math.hypot(dx, dz), elevation, bearing,
                    bearing - headingRadians(player.yaw()));
        }

        boolean arrived() {
            return distance <= 4 && Math.abs(elevation) <= 4;
        }

        String status(Font font, int width) {
            String range = distanceText(distance);
            int index = Math.floorMod((int) Math.round(bearing / (Math.PI / 4)), BEARINGS.length);
            if (distance > 4) {
                range += "  " + BEARINGS[index];
            }
            if (Math.abs(elevation) > 4) {
                String vertical = (elevation > 0 ? "↑" : "↓") + Math.round(Math.abs(elevation)) + " m";
                if (distance <= 4) {
                    return vertical;
                }
                String withElevation = range + "  " + vertical;
                if (font.width(withElevation) <= width) {
                    return withElevation;
                }
            }
            return range;
        }
    }

    private record Coordinates(int x, int y, int z, String text) {
    }

    private record Ruler(double zoom, int width, String label) {
        static Ruler atZoom(double zoom) {
            double raw = 26 / zoom;
            int decade = Math.max(1, (int) Math.pow(10, Math.floor(Math.log10(raw))));
            int units = (int) raw / decade;
            int blocks = (units >= 5 ? 5 : units >= 2 ? 2 : 1) * decade;
            return new Ruler(zoom, (int) Math.round(blocks * zoom), blocks + " m");
        }
    }

    private record Layout(int left, int top, int size) {
        static Layout fit(int width, int height, MapState state, boolean effects, boolean navigation) {
            String anchor = state.hudPosition();
            boolean right = anchor.endsWith("right");
            boolean bottom = anchor.startsWith("bottom");
            int fixedHeight = HEADER + FOOTER + (navigation ? NAVIGATION_HEIGHT + NAVIGATION_GAP : 0);
            int desired = Math.min(state.hudSize().width(), Math.min(width / 3, height * 56 / 100));
            boolean overlapsHotbar = MARGIN + desired + FRAME * 2 > width / 2 - HOTBAR_HALF_WIDTH;
            int lowerInset = bottom && overlapsHotbar ? HOTBAR_CLEARANCE : 0;
            int upperInset = !bottom && right && effects && height >= 240 ? 48 : 0;
            int size = Math.min(desired, height - MARGIN * 2 - fixedHeight - lowerInset - upperInset);
            if (size < MINIMUM_MAP_SIZE) {
                return null;
            }
            int left = right ? width - MARGIN - size - FRAME * 2 : MARGIN;
            int top = bottom ? height - MARGIN - lowerInset - fixedHeight - size : MARGIN + upperInset;
            return new Layout(left, top, size);
        }

        int width() {
            return size + FRAME * 2;
        }
    }
}
