package net.dungeonrealms.map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.locale.Language;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import net.dungeonrealms.map.AtlasGeometry.LayerIndex;
import net.dungeonrealms.map.AtlasGeometry.ShapeBounds;

/** Draws the same terrain, geometry, and markers in the atlas and the HUD. */
final class MapRenderer implements AutoCloseable {
    private static final int COMPLETE = 0xffa9e7c0;
    private static final int LABEL_BACKDROP = 0xd00b151d;

    private final MapTextures textures = new MapTextures();
    private final Map<MapPack.Layer, LayerIndex> layerIndexes = new IdentityHashMap<>();
    private final Matrix3x2f lineTransform = new Matrix3x2f();
    private Plan fullscreenPlan;
    private Plan minimapPlan;
    private Hover fullscreenHover;
    private PolygonFill polygonFill;

    static Map<MapPack.Layer, LayerIndex> preparePacks(List<MapPack> packs) {
        Map<MapPack.Layer, LayerIndex> result = new IdentityHashMap<>();
        for (MapPack pack : packs) {
            for (MapPack.Layer layer : pack.maps()) {
                result.put(layer, new LayerIndex(layer));
            }
        }
        return Map.copyOf(result);
    }

    void installPackIndexes(Map<MapPack.Layer, LayerIndex> indexes) {
        reset();
        layerIndexes.putAll(indexes);
    }

    private LayerIndex index(MapPack.Layer layer) {
        return layerIndexes.computeIfAbsent(layer, LayerIndex::new);
    }

    private Plan plan(MapPack.Layer layer, LayerIndex index, MapState state, MapView view, boolean minimap,
                      boolean showLabels, String selection, String route, Font font, int windowScale,
                      boolean unicodeFont, List<AtlasMarkers.Rect> occlusions) {
        long revision = state.layoutRevision();
        // The font object survives resource reloads, while Minecraft installs a fresh client language.
        Language language = Language.getInstance();
        Plan previous = minimap ? minimapPlan : fullscreenPlan;
        if (previous != null && previous.layer == layer && previous.view.equals(view)
                && previous.revision == revision && previous.font == font && previous.windowScale == windowScale
                && previous.language == language && previous.unicodeFont == unicodeFont
                && previous.showLabels == showLabels && Objects.equals(previous.selection, selection)
                && Objects.equals(previous.route, route) && previous.occlusions.equals(occlusions)) {
            return previous;
        }

        MapPack.Bounds bounds = view.worldBounds();
        ShapeBounds visible = ShapeBounds.of(bounds);
        List<MapPack.Tile> terrain = index.terrain(visible);
        double deviceScale = view.zoom() * windowScale;
        Plan next = new Plan(layer, view, revision, font, language, windowScale, unicodeFont, showLabels,
                selection, route, List.copyOf(occlusions),
                AtlasMarkers.layout(layer, index, state, view, minimap, showLabels, selection, route, font, occlusions),
                terrain, index.regions(visible), index.routes(visible), bounds,
                MapTextures.terrainMipBias(terrain, deviceScale));
        if (minimap) {
            minimapPlan = next;
        } else {
            fullscreenPlan = next;
        }
        return next;
    }

    String areaName(MapPack.Layer layer, MapState state, double worldX, double worldZ) {
        List<MapPack.Region> nearby = minimapPlan != null && minimapPlan.layer == layer
                && minimapPlan.bounds.contains(worldX, worldZ) ? minimapPlan.regions
                : index(layer).regions(ShapeBounds.at(worldX, worldZ));
        for (MapPack.Region region : nearby) {
            if (state.visible(layer, region.category()) && AtlasGeometry.contains(region.vertices(), worldX, worldZ)) {
                return region.name();
            }
        }
        return layer.name();
    }

    void render(GuiGraphicsExtractor graphics, MapPack pack, MapPack.Layer layer, MapState state, MapView view,
                boolean minimap, String selectedId, String highlightedRouteId) {
        render(graphics, pack, layer, state, view, minimap, selectedId, highlightedRouteId,
                !minimap, Double.NaN, Double.NaN);
    }

    void render(GuiGraphicsExtractor graphics, MapPack pack, MapPack.Layer layer, MapState state, MapView view,
                boolean minimap, String selectedId, String highlightedRouteId, boolean showLabels,
                double mouseX, double mouseY) {
        render(graphics, pack, layer, state, view, minimap, selectedId, highlightedRouteId,
                showLabels, mouseX, mouseY, List.of());
    }

    void render(GuiGraphicsExtractor graphics, MapPack pack, MapPack.Layer layer, MapState state, MapView view,
                boolean minimap, String selectedId, String highlightedRouteId, boolean showLabels,
                double mouseX, double mouseY, List<AtlasMarkers.Rect> occlusions) {
        if (view.width() <= 0 || view.height() <= 0) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        Font font = client.font;
        LayerIndex index = index(layer);
        int windowScale = client.getWindow().getGuiScale();
        Plan plan = plan(layer, index, state, view, minimap, showLabels, selectedId, highlightedRouteId,
                font, windowScale, client.options.forceUnicodeFont().get(), occlusions);
        AtlasMarkers.Layout layout = plan.layout;
        AtlasMarkers.Marker hoveredMarker = layout.hitMarker(mouseX, mouseY);
        MapPack.Feature hoveredShape = null;
        if (hoveredMarker == null && view.contains(mouseX, mouseY)) {
            hoveredShape = layout.hitShapeCaption(mouseX, mouseY);
            if (hoveredShape == null) {
                hoveredShape = AtlasGeometry.hitShape(layer, index, state, view, mouseX, mouseY,
                        selectedId, highlightedRouteId);
            }
        }
        if (!minimap) {
            fullscreenHover = new Hover(mouseX, mouseY, hoveredMarker, hoveredShape);
        }

        MapPack.Bounds visibleBounds = plan.bounds;
        graphics.enableScissor(view.left(), view.top(), view.right(), view.bottom());
        try {
            graphics.fill(view.left(), view.top(), view.right(), view.bottom(), AtlasTheme.VOID);
            drawTerrain(graphics, pack, plan);

            graphics.nextStratum();
            if (!minimap && layer.terrain().isEmpty()) {
                drawGrid(graphics, view, visibleBounds);
            }
            for (MapPack.Region region : plan.regions) {
                drawRegion(graphics, layer, state, view, minimap, region,
                        region.id().equals(selectedId), region == hoveredShape);
            }
            for (MapPack.Route route : plan.routes) {
                drawRoute(graphics, layer, state, view, minimap, route,
                        route.id().equals(selectedId), route.id().equals(highlightedRouteId), route == hoveredShape);
            }

            graphics.nextStratum();
            for (AtlasMarkers.Marker marker : layout.markers()) {
                drawMarker(graphics, pack, font, marker, marker == hoveredMarker);
            }
            if (!layout.captions().isEmpty()) {
                graphics.nextStratum();
                for (AtlasMarkers.Caption caption : layout.captions()) {
                    int color = caption.marker() != null && caption.marker() == hoveredMarker
                            ? AtlasTheme.GOLD : caption.color();
                    drawReadableText(graphics, font, caption.text(), caption.bounds().left(),
                            caption.bounds().top(), caption.bounds().width(), color);
                }
            }
        } finally {
            graphics.disableScissor();
        }
    }

    MapState.Waypoint hitPin(MapPack.Layer layer, MapState state, MapView view, double x, double y) {
        if (!usesFullscreenLayout(layer, view)) {
            return AtlasGeometry.hitPin(layer, state.waypoints(layer), view, x, y);
        }
        AtlasMarkers.Marker marker = fullscreenHover.matches(x, y)
                ? fullscreenHover.marker : fullscreenPlan.layout.hitMarker(x, y);
        return marker == null ? null : marker.waypoint();
    }

    MapPack.Feature hitFeature(MapPack.Layer layer, MapState state, MapView view, double x, double y) {
        LayerIndex index = index(layer);
        if (!usesFullscreenLayout(layer, view)) {
            return AtlasGeometry.hitFeature(layer, index, state, view, x, y);
        }
        if (fullscreenHover.matches(x, y)) {
            return fullscreenHover.marker == null ? fullscreenHover.shape : fullscreenHover.marker.point();
        }
        AtlasMarkers.Marker marker = fullscreenPlan.layout.hitMarker(x, y);
        if (marker != null) {
            return marker.point();
        }
        MapPack.Feature caption = fullscreenPlan.layout.hitShapeCaption(x, y);
        return caption == null
                ? AtlasGeometry.hitShape(layer, index, state, view, x, y, fullscreenPlan.selection, fullscreenPlan.route)
                : caption;
    }

    boolean hasVisibleCaption(MapPack.Feature feature) {
        if (fullscreenPlan != null && feature != null) {
            for (AtlasMarkers.Caption caption : fullscreenPlan.layout.captions()) {
                AtlasMarkers.Marker marker = caption.marker();
                if (caption.feature() == feature || marker != null && marker.point() == feature) {
                    return true;
                }
            }
        }
        return false;
    }

    boolean hasVisibleCaption(MapState.Waypoint waypoint) {
        if (fullscreenPlan != null && waypoint != null) {
            for (AtlasMarkers.Caption caption : fullscreenPlan.layout.captions()) {
                AtlasMarkers.Marker marker = caption.marker();
                if (marker != null && marker.waypoint() == waypoint) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean usesFullscreenLayout(MapPack.Layer layer, MapView view) {
        return fullscreenPlan != null && fullscreenPlan.layer == layer
                && fullscreenPlan.view.equals(view);
    }

    void drawLegendIcon(GuiGraphicsExtractor graphics, MapPack pack, MapPack.Layer layer, String iconId, int color,
                        int centerX, int centerY, int size) {
        AtlasMarkers.Appearance appearance = AtlasMarkers.appearance(layer, iconId, false, false);
        double fit = Math.min(1.0, (double) size / Math.max(appearance.width(), appearance.height()));
        int width = Math.max(1, round(appearance.width() * fit));
        int height = Math.max(1, round(appearance.height() * fit));
        AtlasMarkers.Rect bounds = AtlasMarkers.Rect.size(centerX - width / 2, centerY - height / 2, width, height);
        paintIcon(graphics, pack, Minecraft.getInstance().font, appearance, bounds, color, false);
    }

    private void drawTerrain(GuiGraphicsExtractor graphics, MapPack pack, Plan plan) {
        MapView view = plan.view;
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate((float) view.centerScreenX(), (float) view.centerScreenY());
        pose.rotate((float) view.rotationRadians());
        pose.scale((float) view.zoom());
        pose.translate((float) -view.centerX(), (float) -view.centerZ());
        double deviceScale = view.zoom() * plan.windowScale;
        for (MapPack.Tile tile : plan.terrain) {
            MapPack.Bounds bounds = tile.bounds();
            if (!bounds.intersects(plan.bounds.minX(), plan.bounds.minZ(), plan.bounds.maxX(), plan.bounds.maxZ())) {
                continue;
            }
            Identifier image = textures.getTile(pack, tile, deviceScale, plan.mipBias);
            if (image != null) {
                graphics.blit(image, bounds.minX(), bounds.minZ(), bounds.maxX(), bounds.maxZ(), 0, 1, 0, 1);
            }
        }
        pose.popMatrix();
    }

    private static void drawGrid(GuiGraphicsExtractor graphics, MapView view, MapPack.Bounds visibleBounds) {
        if (view.rotationRadians() != 0) {
            return;
        }
        double scale = view.zoom();
        int step = Math.max(16, Integer.highestOneBit((int) Math.min(1 << 27, 144 / scale)));
        int color = 0x266e8c8b;
        for (long x = Math.floorDiv((long) visibleBounds.minX(), step) * step;
             x < visibleBounds.maxX(); x += step) {
            if (view.screenX(x, 0) >= view.left()) {
                graphics.verticalLine(round(view.screenX(x, 0)), view.top(), view.bottom() - 1, color);
            }
        }
        for (long z = Math.floorDiv((long) visibleBounds.minZ(), step) * step;
             z < visibleBounds.maxZ(); z += step) {
            if (view.screenY(0, z) >= view.top()) {
                graphics.horizontalLine(view.left(), view.right() - 1, round(view.screenY(0, z)), color);
            }
        }
    }

    private void drawRegion(GuiGraphicsExtractor graphics, MapPack.Layer layer, MapState state, MapView view,
                            boolean minimap, MapPack.Region region, boolean selected,
                            boolean hovered) {
        if (!selected && !visible(layer, state, region.category(), view.zoom(), minimap)) {
            return;
        }
        boolean emphasized = selected || hovered;
        int color = selected ? AtlasTheme.GOLD : region.color();
        if (selected && !minimap) {
            drawPolygonFill(graphics, view, region, alpha(color, 45));
        }
        if (emphasized) {
            drawPath(graphics, view, region.vertices(), true, 4, 0xda0b151d);
        }
        drawPath(graphics, view, region.vertices(), true, emphasized ? 2 : 1,
                alpha(color, selected ? 242 : hovered ? 205 : 108));
    }

    private void drawRoute(GuiGraphicsExtractor graphics, MapPack.Layer layer, MapState state, MapView view,
                           boolean minimap, MapPack.Route route, boolean selected,
                           boolean tracked, boolean hovered) {
        MapPack.Category category = layer.category(route.category());
        if ((minimap && category != null && !category.minimap())
                || (!selected && !tracked && !visible(layer, state, route.category(), view.zoom(), minimap))) {
            return;
        }
        if (tracked) {
            drawPath(graphics, view, route.vertices(), false, 5, 0xe00b151d);
            drawPath(graphics, view, route.vertices(), false, 3, AtlasTheme.GOLD);
        } else if (selected || hovered) {
            drawPath(graphics, view, route.vertices(), false, 4, 0xb80b151d);
            drawPath(graphics, view, route.vertices(), false, 2, alpha(route.color(), 215));
        } else {
            drawPath(graphics, view, route.vertices(), false, 1, alpha(route.color(), 164));
        }
    }

    private void drawPath(GuiGraphicsExtractor graphics, MapView view, List<MapPack.Vertex> vertices,
                          boolean closed, int weight, int color) {
        MapPack.Vertex first = closed ? vertices.getLast() : vertices.getFirst();
        double x = view.screenX(first.x(), first.z());
        double y = view.screenY(first.x(), first.z());
        for (int index = closed ? 0 : 1; index < vertices.size(); index++) {
            MapPack.Vertex next = vertices.get(index);
            double nx = view.screenX(next.x(), next.z());
            double ny = view.screenY(next.x(), next.z());
            if (Math.max(x, nx) >= view.left() && Math.min(x, nx) <= view.right()
                    && Math.max(y, ny) >= view.top() && Math.min(y, ny) <= view.bottom()) {
                drawLine(graphics, x, y, nx, ny, weight, color);
            }
            x = nx;
            y = ny;
        }
    }

    private void drawLine(GuiGraphicsExtractor graphics, double x, double y, double endX, double endY,
                          int weight, int color) {
        double dx = endX - x;
        double dy = endY - y;
        double lengthSquared = dx * dx + dy * dy;
        if (lengthSquared < 0.0625) {
            return;
        }

        double normalScale = weight / Math.sqrt(lengthSquared);
        double normalX = -dy * normalScale;
        double normalY = dx * normalScale;
        lineTransform.set((float) dx, (float) dy, (float) normalX, (float) normalY,
                (float) (x - normalX * 0.5), (float) (y - normalY * 0.5));
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.mul(lineTransform);
            graphics.fill(0, 0, 1, 1, color);
        } finally {
            pose.popMatrix();
        }
    }

    private void drawPolygonFill(GuiGraphicsExtractor graphics, MapView view, MapPack.Region region, int color) {
        if (polygonFill == null || polygonFill.region != region || !polygonFill.view.equals(view)) {
            polygonFill = new PolygonFill(region, view, polygonSpans(view, region.vertices()));
        }
        for (AtlasMarkers.Rect span : polygonFill.spans) {
            graphics.fill(span.left(), span.top(), span.right(), span.bottom(), color);
        }
    }

    private static List<AtlasMarkers.Rect> polygonSpans(MapView view, List<MapPack.Vertex> vertices) {
        List<AtlasMarkers.Rect> spans = new ArrayList<>();
        int count = vertices.size();
        double[] xs = new double[count];
        double[] ys = new double[count];
        double minY = Double.POSITIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            MapPack.Vertex vertex = vertices.get(i);
            xs[i] = view.screenX(vertex.x(), vertex.z());
            ys[i] = view.screenY(vertex.x(), vertex.z());
            minY = Math.min(minY, ys[i]);
            maxY = Math.max(maxY, ys[i]);
        }
        double[] crossings = new double[count];
        int top = Math.max(view.top(), (int) Math.floor(minY));
        int bottom = Math.min(view.bottom(), (int) Math.ceil(maxY));
        for (int y = top; y < bottom; y++) {
            int found = 0;
            double sample = y + 0.5;
            for (int i = 0, j = count - 1; i < count; j = i++) {
                if ((ys[i] > sample) != (ys[j] > sample)) {
                    crossings[found++] = xs[i] + (xs[j] - xs[i]) * (sample - ys[i]) / (ys[j] - ys[i]);
                }
            }
            Arrays.sort(crossings, 0, found);
            for (int i = 1; i < found; i += 2) {
                int left = Math.max(view.left(), round(crossings[i - 1]));
                int right = Math.min(view.right(), round(crossings[i]));
                if (right > left) {
                    AtlasMarkers.Rect previous = spans.isEmpty() ? null : spans.getLast();
                    if (previous != null && previous.left() == left && previous.right() == right
                            && previous.bottom() == y) {
                        spans.set(spans.size() - 1, new AtlasMarkers.Rect(left, previous.top(), right, y + 1));
                    } else {
                        spans.add(new AtlasMarkers.Rect(left, y, right, y + 1));
                    }
                }
            }
        }
        return spans;
    }

    private void drawMarker(GuiGraphicsExtractor graphics, MapPack pack, Font font, AtlasMarkers.Marker marker,
                            boolean hovered) {
        boolean emphasized = marker.active() || marker.selected() || hovered;
        AtlasMarkers.Rect bounds = marker.bounds();
        if (emphasized) {
            drawFocusCorners(graphics, bounds, hovered && !marker.active() && !marker.selected()
                    ? AtlasTheme.FOCUS : AtlasTheme.GOLD);
        }
        paintIcon(graphics, pack, font, marker.art(), bounds, marker.color(), emphasized);
        if (marker.favorite() || marker.completed()) {
            int x = bounds.right() - 1;
            int y = bounds.top() + 1;
            int color = marker.favorite() ? AtlasTheme.GOLD : COMPLETE;
            graphics.fill(x - 2, y - 2, x + 3, y + 3, AtlasTheme.INK);
            graphics.fill(x, y - 2, x + 1, y + 3, color);
            graphics.fill(x - 2, y, x + 3, y + 1, color);
        }
    }

    private void paintIcon(GuiGraphicsExtractor graphics, MapPack pack, Font font,
                           AtlasMarkers.Appearance appearance, AtlasMarkers.Rect bounds, int color,
                           boolean emphasized) {
        if (appearance.symbol() != null) {
            AtlasMarkerArt.draw(graphics, appearance.symbol(), bounds.left(), bounds.top(), bounds.width(),
                    bounds.height(), color, emphasized);
            return;
        }
        MapPack.Icon icon = appearance.icon();
        int displayPixels = Math.max(bounds.width(), bounds.height())
                * Minecraft.getInstance().getWindow().getGuiScale();
        Identifier image = icon == null || icon.path().isEmpty()
                ? null : textures.getIcon(pack, icon.path(), displayPixels);
        if (image != null) {
            graphics.blit(image, bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), 0, 1, 0, 1);
        } else {
            String glyph = icon == null || icon.glyph().isBlank() ? "+" : icon.glyph();
            glyph = font.plainSubstrByWidth(glyph, bounds.width());
            if (glyph.isEmpty()) {
                glyph = "+";
            }
            int width = font.width(glyph);
            drawReadableText(graphics, font, glyph, bounds.centerX() - width / 2,
                    bounds.centerY() - (font.lineHeight - 1) / 2, width, 0xff000000 | color);
        }
    }

    private static void drawFocusCorners(GuiGraphicsExtractor graphics, AtlasMarkers.Rect bounds, int color) {
        int left = bounds.left() - 2;
        int top = bounds.top() - 2;
        int right = bounds.right() + 1;
        int bottom = bounds.bottom() + 1;
        corner(graphics, left, top, 1, 1, color);
        corner(graphics, right, top, -1, 1, color);
        corner(graphics, left, bottom, 1, -1, color);
        corner(graphics, right, bottom, -1, -1, color);
    }

    private static void corner(GuiGraphicsExtractor graphics, int x, int y, int dx, int dy, int color) {
        int horizontal = x + 3 * dx;
        int vertical = y + 3 * dy;
        graphics.fill(Math.min(x, horizontal) - 1, y - 1, Math.max(x, horizontal) + 2, y + 2, AtlasTheme.INK);
        graphics.fill(x - 1, Math.min(y, vertical), x + 2, Math.max(y, vertical) + 1, AtlasTheme.INK);
        graphics.horizontalLine(Math.min(x, horizontal), Math.max(x, horizontal), y, color);
        graphics.verticalLine(x, Math.min(y, vertical), Math.max(y, vertical), color);
    }

    private static void drawReadableText(GuiGraphicsExtractor graphics, Font font, String text, int x, int y,
                                         int width, int color) {
        int left = x - 2;
        int right = x + width + 2;
        int top = y - 1;
        int bottom = y + font.lineHeight + 1;
        graphics.fill(left + 1, top, right - 1, top + 1, LABEL_BACKDROP);
        graphics.fill(left, top + 1, right, bottom - 1, LABEL_BACKDROP);
        graphics.fill(left + 1, bottom - 1, right - 1, bottom, LABEL_BACKDROP);

        // Keep glyph batches local even when a client-side renderer merges GUI text.
        graphics.enableScissor(left, top, right, bottom);
        try {
            graphics.text(font, text, x, y, color, false);
        } finally {
            graphics.disableScissor();
        }
    }

    static boolean visible(MapPack.Layer layer, MapState state, String categoryId, double zoom, boolean minimap) {
        MapPack.Category category = layer.category(categoryId);
        return state.visible(layer, categoryId) && (category == null
                || (zoom >= category.minZoom() && (minimap ? category.minimap() : category.fullscreen())));
    }

    static boolean iconHit(MapPack.Layer layer, String iconId, double centerX, double centerY,
                           double mouseX, double mouseY) {
        return AtlasMarkers.appearance(layer, iconId, false, false)
                .position(centerX, centerY).contains(mouseX, mouseY, 2);
    }

    static void drawPlayer(GuiGraphicsExtractor graphics, MapView view, MapController.PlayerPosition player) {
        double x = view.screenX(player.x(), player.z());
        double y = view.screenY(player.x(), player.z());
        if (!view.contains(x, y)) {
            return;
        }
        graphics.enableScissor(view.left(), view.top(), view.right(), view.bottom());
        graphics.nextStratum();
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.translate((float) x, (float) y)
                    .rotate((float) (Math.toRadians(player.yaw() + 180.0) + view.rotationRadians()));
            AtlasMarkerArt.draw(graphics, AtlasMarkerArt.Symbol.PLAYER, -8, -9, 17, 17, AtlasTheme.CYAN, false);
        } finally {
            pose.popMatrix();
            graphics.disableScissor();
        }
    }

    private static int alpha(int color, int alpha) {
        int opacity = ((color >>> 24) * alpha + 127) / 255;
        return (color & 0x00ffffff) | (opacity << 24);
    }

    private static int round(double value) {
        return (int) Math.round(value);
    }

    private record Plan(MapPack.Layer layer, MapView view, long revision, Font font, Language language,
                        int windowScale, boolean unicodeFont, boolean showLabels,
                        String selection, String route, List<AtlasMarkers.Rect> occlusions, AtlasMarkers.Layout layout,
                        List<MapPack.Tile> terrain, List<MapPack.Region> regions, List<MapPack.Route> routes,
                        MapPack.Bounds bounds, int mipBias) {}

    private record Hover(double x, double y, AtlasMarkers.Marker marker, MapPack.Feature shape) {
        boolean matches(double mouseX, double mouseY) {
            return x == mouseX && y == mouseY;
        }
    }

    private record PolygonFill(MapPack.Region region, MapView view, List<AtlasMarkers.Rect> spans) {}

    void trimTextures() {
        textures.uploadReady();
    }

    void reset() {
        layerIndexes.clear();
        fullscreenPlan = null;
        minimapPlan = null;
        fullscreenHover = null;
        polygonFill = null;
        textures.reset();
    }

    @Override
    public void close() {
        textures.close();
    }
}
