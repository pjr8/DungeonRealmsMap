package net.dungeonrealms.map;

import java.util.List;
import net.dungeonrealms.map.AtlasNearbyElite.Encounter;
import net.dungeonrealms.map.AtlasNearbyElite.CardRows;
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

/** Draws the live terrain chart, navigation, and nearby named elite drops. */
final class MapHud {
    private static final int MARGIN = 8;
    private static final int FRAME = 3;
    private static final int HEADER = 15;
    private static final int FOOTER = 13;
    private static final int NAVIGATION_HEIGHT = 24;
    private static final int PANEL_GAP = 4;
    private static final int MINIMUM_MAP_SIZE = 64;
    private static final int COMPACT_MAP_SIZE = 50;
    private static final int SIDE_PANEL_WIDTH = 142;
    private static final int HOTBAR_HALF_WIDTH = 96;
    private static final int HOTBAR_CLEARANCE = 42;
    private static final int OBJECTIVES_WIDTH = 132;
    private static final int COMPASS_FACE = 0xde0b151d;
    private static final String[] CARDINALS = {"N", "E", "S", "W"};
    private static final String[] BEARINGS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    private final MapController controller;
    private final AtlasNearbyElite nearbyElite = new AtlasNearbyElite();
    private final AtlasEliteHud eliteLoot = new AtlasEliteHud();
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
        Encounter encounter = state.minimap() || waypoint != null
                ? nearbyElite.find(client, layer, client.player.getX(), client.player.getY(), client.player.getZ())
                : null;
        boolean showEliteName = encounter != null && (waypoint == null
                || !MapState.featureWaypointId(encounter.point().id()).equals(waypoint.id()));
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        AtlasMarkers.Rect serverCard = serverCardBounds(encounter, width, height);
        boolean effects = !client.player.getActiveEffects().isEmpty();
        Layout layout = state.minimap() ? Layout.choose(width, height, state, effects, waypoint != null,
                encounter, showEliteName, serverCard) : null;
        if (layout == null && waypoint == null) {
            return;
        }

        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        Vec3 position = client.player.getPosition(partialTick);
        MapController.PlayerPosition player = new MapController.PlayerPosition(position.x(), position.y(), position.z(),
                client.player.getViewYRot(partialTick));
        Target target = waypoint == null ? null : Target.from(waypoint, player);
        if (layout != null) {
            extractMinimap(graphics, client.font, pack, layer, state, player, target, layout, encounter, showEliteName);
        } else {
            drawStandaloneNavigation(graphics, client.font, target, width, height, serverCard);
        }
    }

    private static AtlasMarkers.Rect serverCardBounds(Encounter encounter, int width, int height) {
        CardRows rows = encounter == null ? null : encounter.serverRows();
        if (rows == null) {
            return null;
        }
        // The objectives shader anchors its right-aligned cards at the vertical center of the window.
        int top = Math.max(0, height / 2 + rows.top());
        int bottom = Math.min(height, height / 2 + rows.bottom());
        return top < bottom ? new AtlasMarkers.Rect(Math.max(0, width - OBJECTIVES_WIDTH), top, width, bottom) : null;
    }

    private static void drawStandaloneNavigation(GuiGraphicsExtractor graphics, Font font, Target target, int width,
                                                 int height, AtlasMarkers.Rect serverCard) {
        int limit = Math.min(195, width - 12);
        int cardWidth = Math.clamp(font.width(target.waypoint().name()) + 30, Math.min(124, limit), limit);
        int left = (width - cardWidth) / 2;
        int top = Math.max(MARGIN, height - 74);
        if (serverCard != null && AtlasMarkers.Rect.size(left, top, cardWidth, NAVIGATION_HEIGHT).expand(2)
                .intersects(serverCard)) {
            int available = serverCard.left() - 2 * MARGIN;
            if (available >= MINIMUM_MAP_SIZE) {
                cardWidth = Math.min(cardWidth, available);
                left = (serverCard.left() - cardWidth) / 2;
            } else {
                top = serverCard.top() - NAVIGATION_HEIGHT - PANEL_GAP;
                if (top < MARGIN) {
                    return;
                }
            }
        }
        drawNavigation(graphics, font, target, left, top, cardWidth, true);
    }

    private void extractMinimap(GuiGraphicsExtractor graphics, Font font, MapPack pack, MapPack.Layer layer,
                                MapState state, MapController.PlayerPosition player, Target target, Layout layout,
                                Encounter encounter, boolean showEliteName) {
        double rotation = state.rotate() ? -headingRadians(player.yaw()) : 0;
        int mapTop = layout.top() + HEADER;
        int mapLeft = layout.left() + FRAME;
        MapView view = new MapView(mapLeft, mapTop, mapLeft + layout.size(), mapTop + layout.size(),
                player.x(), player.z(), state.minimapZoom(), rotation);
        int chartHeight = HEADER + layout.size() + FOOTER;
        AtlasTheme.panel(graphics, layout.left(), layout.top(), layout.width(), chartHeight);

        MapRenderer renderer = controller.renderer();
        AtlasMarkers.Rect playerMask = AtlasLayout.playerMask(view, player);
        renderer.render(graphics, pack, layer, state, view, true, null, controller.highlightedRoute(layer), false,
                Double.NaN, Double.NaN, playerMask == null ? List.of() : List.of(playerMask));
        MapRenderer.drawPlayer(graphics, view, player);

        graphics.nextStratum();
        rim(graphics, view);
        drawCompass(graphics, font, view);
        DungeonObjectives.Objective objective = target == null && layer.isDungeonInstance()
                ? controller.dungeonObjectives().nearestReady(layer, player.x(), player.y(), player.z()) : null;
        if (target != null) {
            drawEdgePointer(graphics, view, target.waypoint().x(), target.waypoint().z(), target.color());
        } else if (objective != null && objective.layer() == layer) {
            drawEdgePointer(graphics, view, objective.point().x(), objective.point().z(), DungeonObjectives.READY_COLOR);
        }
        String area = renderer.areaName(layer, state, player.x(), player.z());
        boolean otherFloor = objective != null && objective.layer() != layer;
        if (otherFloor) {
            area = (objective.point().y() >= player.y() ? "↑ " : "↓ ") + objective.point().name();
        }
        graphics.text(font, truncate(font, area, layout.width() - 26), layout.left() + 7, layout.top() + 4,
                otherFloor ? DungeonObjectives.READY_COLOR : AtlasTheme.TEXT, false);
        int modeX = layout.left() + layout.width() - 10;
        if (state.rotate()) {
            drawDirection(graphics, modeX, layout.top() + 8, (float) -Math.PI / 2, AtlasTheme.GOLD);
        } else {
            graphics.centeredText(font, "N", modeX, layout.top() + 4, AtlasTheme.GOLD);
        }
        drawReadout(graphics, font, view, player);
        int nextPanelY = layout.panelTop();
        if (target != null) {
            drawNavigation(graphics, font, target, layout.panelLeft(), nextPanelY, layout.panelWidth(), false);
            nextPanelY += NAVIGATION_HEIGHT + PANEL_GAP;
        }
        if (layout.showLoot()) {
            eliteLoot.draw(graphics, font, layer, encounter, showEliteName, layout.panelLeft(), nextPanelY,
                    layout.panelWidth(), layout.compact());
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

    private static void drawEdgePointer(GuiGraphicsExtractor graphics, MapView view, double x, double z, int color) {
        double centerX = view.centerScreenX();
        double centerY = view.centerScreenY();
        double dx = view.screenX(x, z) - centerX;
        double dy = view.screenY(x, z) - centerY;
        double edge = Math.max(Math.abs(dx), Math.abs(dy));
        double radius = view.width() / 2.0;
        if (edge <= radius - 5) {
            return;
        }
        double step = (radius - 17) / edge;
        drawDirection(graphics, (float) (centerX + dx * step), (float) (centerY + dy * step),
                (float) Math.atan2(dy, dx), color);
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

    private record Layout(int left, int top, int size, int panelLeft, int panelTop, int panelWidth, int panelHeight,
                          boolean compact, boolean showLoot) {
        static Layout choose(int width, int height, MapState state, boolean effects, boolean navigation,
                             Encounter encounter, boolean showName, AtlasMarkers.Rect serverCard) {
            int regularLoot = AtlasEliteHud.height(encounter, showName, false);
            int compactLoot = AtlasEliteHud.height(encounter, showName, true);
            int inset = serverCard == null ? 0 : width - serverCard.left();
            Layout layout = chooseInColumn(width, height, state, effects, navigation, regularLoot, compactLoot,
                    serverCard, inset);
            return layout != null || encounter == null ? layout
                    : chooseInColumn(width, height, state, effects, navigation, 0, 0, serverCard, inset);
        }

        private static Layout chooseInColumn(int width, int height, MapState state, boolean effects, boolean navigation,
                                             int regularLoot, int compactLoot, AtlasMarkers.Rect card, int inset) {
            Layout layout = fit(width, height, state, effects, navigation, regularLoot, false, 0);
            if (layout != null && layout.clearOf(card)) {
                return layout;
            }
            if (compactLoot > 0) {
                layout = fit(width, height, state, effects, navigation, compactLoot, true, 0);
                if (layout != null && layout.clearOf(card)) {
                    return layout;
                }
            }
            if (inset == 0) {
                return null;
            }
            layout = fit(width, height, state, effects, navigation, regularLoot, false, inset);
            return layout != null || compactLoot == 0 ? layout
                    : fit(width, height, state, effects, navigation, compactLoot, true, inset);
        }

        private static Layout fit(int width, int height, MapState state, boolean effects, boolean navigation,
                                  int eliteHeight, boolean panelsBesideMap, int rightInset) {
            String anchor = state.hudPosition();
            boolean right = anchor.endsWith("right");
            boolean bottom = anchor.startsWith("bottom");
            int panelHeight = (navigation ? NAVIGATION_HEIGHT + PANEL_GAP : 0)
                    + (eliteHeight > 0 ? eliteHeight + PANEL_GAP : 0);
            int fixedHeight = HEADER + FOOTER + (panelsBesideMap ? 0 : panelHeight);
            int desired = Math.min(state.hudSize().width(), Math.min(width / 3, height * 56 / 100));
            int distanceFromEdge = MARGIN + desired + FRAME * 2 + (right ? rightInset : 0);
            boolean overlapsHotbar = distanceFromEdge > width / 2 - HOTBAR_HALF_WIDTH;
            boolean reserveHotbar = (bottom && panelsBesideMap)
                    || (overlapsHotbar && (bottom || (eliteHeight > 0 && !panelsBesideMap)));
            int lowerInset = reserveHotbar ? HOTBAR_CLEARANCE : 0;
            int upperInset = !bottom && right && effects && height >= 240 ? 48 : 0;
            int room = height - MARGIN * 2 - lowerInset - upperInset;
            int usableWidth = width - rightInset;
            int chartSpace = usableWidth - 2 * (MARGIN + FRAME);
            int minimumSize = panelsBesideMap ? COMPACT_MAP_SIZE : MINIMUM_MAP_SIZE;
            int panelWidth = 0;
            if (panelsBesideMap) {
                panelWidth = Math.min(Math.min(SIDE_PANEL_WIDTH, width / 3), chartSpace - PANEL_GAP - minimumSize);
                if (panelWidth < MINIMUM_MAP_SIZE) {
                    return null;
                }
                chartSpace -= panelWidth + PANEL_GAP;
            }
            int size = Math.min(desired, Math.min(room - fixedHeight, chartSpace));
            if (size < minimumSize || (panelsBesideMap && panelHeight > room)) {
                return null;
            }
            int mapWidth = size + FRAME * 2;
            int left = right ? usableWidth - MARGIN - mapWidth : MARGIN;
            int contentHeight = panelsBesideMap ? Math.max(fixedHeight + size, panelHeight) : fixedHeight + size;
            int top = bottom ? height - MARGIN - lowerInset - contentHeight : MARGIN + upperInset;
            int panelLeft = left;
            int panelTop = top + HEADER + size + FOOTER + PANEL_GAP;
            if (panelsBesideMap) {
                panelLeft = right ? left - panelWidth - PANEL_GAP : left + mapWidth + PANEL_GAP;
                panelTop = top;
            } else {
                panelWidth = mapWidth;
            }
            return new Layout(left, top, size, panelLeft, panelTop, panelWidth, panelHeight,
                    panelsBesideMap, eliteHeight > 0);
        }

        private boolean clearOf(AtlasMarkers.Rect card) {
            if (card == null) {
                return true;
            }
            AtlasMarkers.Rect chart = AtlasMarkers.Rect.size(left, top, width(), HEADER + size + FOOTER);
            AtlasMarkers.Rect panels = AtlasMarkers.Rect.size(panelLeft, panelTop, panelWidth, panelHeight);
            return !chart.expand(2).intersects(card) && (panelHeight == 0 || !panels.expand(2).intersects(card));
        }

        int width() {
            return size + FRAME * 2;
        }
    }
}
