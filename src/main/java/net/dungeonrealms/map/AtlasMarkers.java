package net.dungeonrealms.map;

import net.minecraft.client.gui.Font;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Places prioritized symbols and terrain captions in screen space. */
final class AtlasMarkers {
    // Pack icon display dimensions are limited to 64. Leave room for their outline and pick border.
    static final int MAX_MARKER_PADDING = 66;
    private static final int DEFAULT_SIZE = 13;
    private static final int PICK_PADDING = 2;
    private static final int ATLAS_SHIFT_LIMIT = 36;
    private static final int MINIMAP_SHIFT_LIMIT = 20;
    private static final int SHIFT_STEP = 4;
    private static final int CAPTION_WIDTH_LIMIT = 142;
    private static final int CARTOGRAPHIC_CAPTION = 0xffc7d6cb;
    private static final int COMPLETE = 0xffa9e7c0;
    private static final int PIN_COLOR = 0xfff4cb77;
    private static final Comparator<Marker> MARKER_ORDER = Comparator.comparingInt(Marker::priority).reversed()
            .thenComparing(Marker::id);
    private static final List<Offset> MARKER_OFFSETS = markerOffsets();

    private AtlasMarkers() {}

    static Layout layout(MapPack.Layer layer, AtlasGeometry.LayerIndex index, MapState state, MapView view,
                         boolean minimap, boolean showLabels,
                         String selectedId, String routeId, Font font, List<Rect> occlusions) {
        List<Marker> candidates = new ArrayList<>();
        MapState.Waypoint active = state.activeWaypoint(layer);
        for (MapState.Waypoint waypoint : state.waypoints(layer)) {
            String featureId = MapState.waypointFeatureId(waypoint);
            MapPack.Point point = featureId == null ? null : layer.point(featureId);
            if (represents(point, waypoint) && (featureId.equals(selectedId)
                    || point.handIn() != null && MapRenderer.visible(layer, state, point.category(), view.zoom(), minimap))) {
                continue;
            }
            boolean selected = waypoint.id().equals(selectedId);
            boolean isActive = waypoint == active;
            boolean death = MapState.isDeathWaypoint(waypoint.id());
            addMarker(candidates, layer, view, minimap, null, waypoint, waypoint.icon(),
                    waypoint.x(), waypoint.z(), waypoint.color() == 0 ? PIN_COLOR : waypoint.color(),
                    selected, isActive, false, false, false, false, false, isActive ? 100 : death ? 91 : 85);
        }
        AtlasGeometry.ShapeBounds pointBounds = AtlasGeometry.ShapeBounds.of(view.worldBounds(MAX_MARKER_PADDING));
        for (MapPack.Point point : index.points(pointBounds)) {
            boolean selected = point.id().equals(selectedId);
            if (selected || MapRenderer.visible(layer, state, point.category(), view.zoom(), minimap)) {
                MapState.Waypoint saved = state.savedWaypoint(layer, MapState.featureWaypointId(point.id()));
                boolean represented = represents(point, saved);
                if (!selected && represented && point.handIn() == null) {
                    continue;
                }
                MapPack.Category category = layer.category(point.category());
                boolean settlement = "settlement".equals(point.labelStyle());
                boolean landmark = settlement || "landmark".equals(point.labelStyle())
                        || "named".equals(point.category());
                boolean favorite = state.favorite(layer, point.id());
                boolean ready = state.handInReady(layer, point.id());
                boolean completed = state.completed(layer, point.id());
                boolean tracking = represented && saved == active;
                int priority = pointPriority(point.category(), landmark, settlement, favorite);
                if (completed && point.handIn() != null) {
                    priority = Math.max(priority, 88);
                }
                addMarker(candidates, layer, view, minimap, point, null, point.icon(), point.x(), point.z(),
                        category == null ? AtlasTheme.GOLD : category.color(), selected, tracking,
                        favorite, completed, landmark, settlement, ready,
                        tracking ? 100 : ready ? 95 : priority);
            }
        }
        candidates.sort(MARKER_ORDER);
        List<MapPack.Label> nearbyLabels = !minimap && showLabels && view.zoom() <= 0.52
                ? index.labels(AtlasGeometry.ShapeBounds.of(view.worldBounds())) : List.of();
        Occupancy occupied = new Occupancy(view,
                candidates.size() + occlusions.size() + nearbyLabels.size());
        occlusions.forEach(occupied::add);
        List<Marker> markers = placeMarkers(candidates, view, minimap, occupied, occlusions);

        List<Caption> captions = new ArrayList<>();
        if (!minimap && showLabels) {
            for (Marker marker : markers) {
                boolean label = marker.selected || marker.active || marker.landmark || marker.favorite
                        || marker.waypoint != null && MapState.isDeathWaypoint(marker.waypoint.id())
                        || view.zoom() >= 0.65
                        || view.zoom() >= 0.29 && marker.point != null
                        && "dungeon_entrances".equals(marker.point.category());
                if (label) {
                    int color = marker.selected || marker.active || marker.settlement
                            ? AtlasTheme.GOLD : marker.completed ? COMPLETE : AtlasTheme.TEXT;
                    placeCaption(view, font, captions, occupied, marker.name(), color, marker.bounds,
                            marker, null, false);
                }
            }
            addSelectionCaptions(layer, view, selectedId, routeId, font, captions, occupied);
        }
        for (MapPack.Label label : nearbyLabels) {
            int x = round(view.screenX(label.x(), label.z()));
            int y = round(view.screenY(label.x(), label.z()));
            if (view.contains(x, y)) {
                String caption = "region".equals(label.style()) ? label.name().toUpperCase(Locale.ROOT) : label.name();
                placeCaption(view, font, captions, occupied, caption, CARTOGRAPHIC_CAPTION,
                        Rect.point(x, y), null, null, true);
            }
        }
        return new Layout(view, markers, captions);
    }

    private static boolean represents(MapPack.Point point, MapState.Waypoint waypoint) {
        if (point == null || waypoint == null || point.x() != waypoint.x() || point.z() != waypoint.z()) {
            return false;
        }
        Integer y = point.y() == null ? null : (int) Math.floor(point.y());
        return Objects.equals(y, waypoint.y());
    }

    private static List<Marker> placeMarkers(List<Marker> candidates, MapView view, boolean minimap,
                                             Occupancy occupied, List<Rect> occlusions) {
        Rect[] positions = new Rect[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            Rect natural = candidates.get(i).naturalBounds();
            Rect slot = natural.expand(PICK_PADDING);
            if (occupied.isFree(slot)) {
                positions[i] = natural;
                occupied.add(slot);
            }
        }

        // Reserve natural positions first so a displaced marker doesn't push unrelated icons out of place.
        List<Marker> markers = new ArrayList<>(candidates.size());
        int shiftLimit = minimap ? MINIMAP_SHIFT_LIMIT : ATLAS_SHIFT_LIMIT;
        for (int i = 0; i < candidates.size(); i++) {
            Marker marker = candidates.get(i);
            Rect natural = marker.naturalBounds();
            Rect bounds = positions[i];
            if (bounds == null) {
                bounds = displacedBounds(view, occupied, natural, shiftLimit);
                // In tightly packed views paint in priority order, without putting any icons under the controls.
                if (bounds == null && !Occupancy.intersects(natural.expand(PICK_PADDING), occlusions)) {
                    bounds = natural;
                }
                if (bounds != null) {
                    occupied.add(bounds.expand(PICK_PADDING));
                }
            }
            if (bounds != null) {
                markers.add(bounds == natural ? marker : marker.moveTo(bounds));
            }
        }
        return markers;
    }

    private static Rect displacedBounds(MapView view, Occupancy occupied, Rect natural, int limit) {
        int limitSquared = limit * limit;
        for (Offset offset : MARKER_OFFSETS) {
            if (offset.distanceSquared() > limitSquared) {
                break;
            }
            Rect bounds = natural.translate(offset.x(), offset.y());
            if (bounds.within(view, 1) && occupied.isFree(bounds.expand(PICK_PADDING))) {
                return bounds;
            }
        }
        return null;
    }

    private static List<Offset> markerOffsets() {
        List<Offset> offsets = new ArrayList<>();
        for (int radius = SHIFT_STEP; radius <= ATLAS_SHIFT_LIMIT; radius += SHIFT_STEP) {
            offsets.add(new Offset(0, -radius));
            offsets.add(new Offset(radius, 0));
            offsets.add(new Offset(-radius, 0));
            offsets.add(new Offset(0, radius));
            offsets.add(new Offset(radius, -radius));
            offsets.add(new Offset(-radius, -radius));
            offsets.add(new Offset(radius, radius));
            offsets.add(new Offset(-radius, radius));
        }
        offsets.sort(Comparator.comparingInt(Offset::distanceSquared));
        return List.copyOf(offsets);
    }

    private static void addSelectionCaptions(MapPack.Layer layer, MapView view, String selectedId, String routeId,
                                             Font font, List<Caption> captions, Occupancy occupied) {
        if (selectedId != null) {
            for (MapPack.Region region : layer.regions()) {
                if (selectedId.equals(region.id())) {
                    placeShapeCaption(view, font, captions, occupied, region, region.anchor());
                    break;
                }
            }
        }
        if (selectedId != null || routeId != null) {
            for (MapPack.Route route : layer.routes()) {
                if (route.id().equals(selectedId) || route.id().equals(routeId)) {
                    placeShapeCaption(view, font, captions, occupied, route,
                            route.vertices().get(route.vertices().size() / 2));
                }
            }
        }
    }

    private static void placeShapeCaption(MapView view, Font font, List<Caption> captions, Occupancy occupied,
                                          MapPack.Feature feature, MapPack.Vertex anchor) {
        int x = round(view.screenX(anchor.x(), anchor.z()));
        int y = round(view.screenY(anchor.x(), anchor.z()));
        if (view.contains(x, y)) {
            placeCaption(view, font, captions, occupied, feature.name(), AtlasTheme.GOLD, Rect.point(x, y),
                    null, feature, true);
        }
    }

    private static void addMarker(List<Marker> markers, MapPack.Layer layer, MapView view, boolean minimap,
                                  MapPack.Point point, MapState.Waypoint waypoint, String iconId, double worldX,
                                  double worldZ, int color, boolean selected, boolean active, boolean favorite,
                                  boolean completed, boolean landmark, boolean settlement, boolean ready, int priority) {
        Appearance art = appearance(layer, iconId, settlement, minimap);
        Rect bounds = art.position(view.screenX(worldX, worldZ), view.screenY(worldX, worldZ));
        if (bounds.intersects(view)) {
            markers.add(new Marker(point, waypoint, art, bounds, bounds, color, selected ? 110 : priority,
                    selected, active, favorite, completed, landmark, settlement, ready));
        }
    }

    static Appearance appearance(MapPack.Layer layer, String iconId, boolean settlement, boolean minimap) {
        MapPack.Icon icon = layer.icon(iconId);
        AtlasMarkerArt.Symbol symbol = AtlasMarkerArt.forIcon(layer.packId(), icon, iconId, settlement);
        if (symbol != null) {
            int size = minimap ? Math.max(10, symbol.markerSize() - 3) : symbol.markerSize();
            return new Appearance(icon, symbol, size, size, symbol.anchorX(), symbol.anchorY());
        }
        if (icon != null) {
            return new Appearance(icon, null, icon.width(), icon.height(), icon.anchorX(), icon.anchorY());
        }
        return new Appearance(null, null, DEFAULT_SIZE, DEFAULT_SIZE, 0.5, 0.5);
    }

    private static int pointPriority(String category, boolean landmark, boolean settlement, boolean favorite) {
        int priority = switch (category) {
            case "banks" -> 84;
            case "anvils", "dungeoneers" -> 83;
            case "npcs" -> 82;
            case "dungeon_entrances" -> 76;
            case "altar" -> 54;
            case "markets" -> 48;
            case "elite" -> 39;
            default -> 44;
        };
        if (settlement) {
            return Math.max(priority, 81);
        }
        if (favorite) {
            return Math.max(priority, 80);
        }
        return landmark ? Math.max(priority, 69) : priority;
    }

    private static void placeCaption(MapView view, Font font, List<Caption> captions, Occupancy occupied,
                                     String name, int color, Rect anchor, Marker marker, MapPack.Feature feature,
                                     boolean centered) {
        int maxWidth = Math.min(CAPTION_WIDTH_LIMIT, view.width() - 14);
        if (maxWidth < 18 || name.isBlank()) {
            return;
        }
        int width = font.width(name);
        String text = name;
        if (width > maxWidth) {
            text = font.plainSubstrByWidth(name, maxWidth - font.width("…")) + "…";
            width = font.width(text);
        }
        boolean favorAbove = marker != null && (marker.settlement || marker.landmark);
        Rect slot = reserveCaption(view, occupied, anchor, width, font.lineHeight, centered, favorAbove);
        if (slot != null) {
            captions.add(new Caption(text, slot, color, marker, feature));
        }
    }

    private static Rect reserveCaption(MapView view, Occupancy occupied, Rect anchor, int width, int height,
                                       boolean centered, boolean favorAbove) {
        int labelX = anchor.centerX() - width / 2;
        int labelY = anchor.centerY() - height / 2;
        Rect above = Rect.size(labelX, anchor.top - height - 4, width, height);
        Rect below = Rect.size(labelX, anchor.bottom + 4, width, height);
        Rect right = Rect.size(anchor.right + 4, labelY, width, height);
        Rect left = Rect.size(anchor.left - width - 4, labelY, width, height);
        Rect[] slots = centered
                ? new Rect[]{Rect.size(labelX, labelY, width, height), above, below, right, left}
                : favorAbove ? new Rect[]{above, right, left, below} : new Rect[]{right, left, above, below};
        for (Rect slot : slots) {
            Rect padded = slot.expand(2);
            if (padded.within(view, 3) && occupied.isFree(padded)) {
                occupied.add(padded);
                return slot;
            }
        }
        return null;
    }

    /** Only dense views need buckets; ordinary maps use a short list of occupied rectangles. */
    private static final class Occupancy {
        private static final int CELL_SIZE = 32;
        private static final int GRID_THRESHOLD = 96;

        private final MapView view;
        private final List<Rect> simple;
        private final List<List<Rect>> cells;
        private final int columns;
        private final int rows;

        private Occupancy(MapView view, int capacity) {
            this.view = view;
            columns = 1 + (view.width() - 1) / CELL_SIZE;
            rows = 1 + (view.height() - 1) / CELL_SIZE;
            if (capacity >= GRID_THRESHOLD) {
                simple = null;
                cells = new ArrayList<>(Collections.nCopies(columns * rows, null));
            } else {
                simple = new ArrayList<>(capacity);
                cells = null;
            }
        }

        boolean isFree(Rect rect) {
            if (cells == null) {
                return !intersects(rect, simple);
            }
            int left = column(rect.left);
            int right = column(rect.right - 1);
            int bottom = row(rect.bottom - 1);
            for (int y = row(rect.top); y <= bottom; y++) {
                for (int x = left; x <= right; x++) {
                    if (intersects(rect, cells.get(y * columns + x))) {
                        return false;
                    }
                }
            }
            return true;
        }

        void add(Rect rect) {
            if (cells == null) {
                simple.add(rect);
                return;
            }
            int left = column(rect.left);
            int right = column(rect.right - 1);
            int bottom = row(rect.bottom - 1);
            for (int y = row(rect.top); y <= bottom; y++) {
                for (int x = left; x <= right; x++) {
                    int index = y * columns + x;
                    List<Rect> bucket = cells.get(index);
                    if (bucket == null) {
                        bucket = new ArrayList<>(4);
                        cells.set(index, bucket);
                    }
                    bucket.add(rect);
                }
            }
        }

        private static boolean intersects(Rect bounds, List<Rect> occupants) {
            if (occupants != null) {
                for (Rect rect : occupants) {
                    if (bounds.intersects(rect)) {
                        return true;
                    }
                }
            }
            return false;
        }

        private int column(int x) {
            return Math.clamp((x - view.left()) / CELL_SIZE, 0, columns - 1);
        }

        private int row(int y) {
            return Math.clamp((y - view.top()) / CELL_SIZE, 0, rows - 1);
        }
    }

    record Appearance(MapPack.Icon icon, AtlasMarkerArt.Symbol symbol, int width, int height,
                      double anchorX, double anchorY) {
        Rect position(double x, double y) {
            return Rect.size(round(x - width * anchorX), round(y - height * anchorY), width, height);
        }
    }

    record Marker(MapPack.Point point, MapState.Waypoint waypoint, Appearance art, Rect naturalBounds, Rect bounds, int color,
                  int priority, boolean selected, boolean active, boolean favorite, boolean completed,
                  boolean landmark, boolean settlement, boolean ready) {
        String id() {
            return point == null ? waypoint.id() : point.id();
        }

        String name() {
            return point == null ? waypoint.name() : point.name();
        }

        Marker moveTo(Rect displayed) {
            return new Marker(point, waypoint, art, naturalBounds, displayed, color, priority,
                    selected, active, favorite, completed, landmark, settlement, ready);
        }
    }

    private record Offset(int x, int y) {
        int distanceSquared() {
            return x * x + y * y;
        }
    }

    record Caption(String text, Rect bounds, int color, Marker marker, MapPack.Feature feature) {}

    record Layout(MapView view, List<Marker> markers, List<Caption> captions) {
        Marker hitMarker(double x, double y) {
            if (!view.contains(x, y)) {
                return null;
            }
            for (Marker marker : markers) {
                if (marker.bounds.contains(x, y, 0)) {
                    return marker;
                }
            }
            for (Caption caption : captions) {
                if (caption.marker != null && caption.bounds.contains(x, y, PICK_PADDING)) {
                    return caption.marker;
                }
            }
            for (Marker marker : markers) {
                if (marker.bounds.contains(x, y, PICK_PADDING)) {
                    return marker;
                }
            }
            return null;
        }

        MapPack.Feature hitShapeCaption(double x, double y) {
            for (Caption caption : captions) {
                if (caption.feature != null && caption.bounds.contains(x, y, 2)) {
                    return caption.feature;
                }
            }
            return null;
        }
    }

    record Rect(int left, int top, int right, int bottom) {
        static Rect point(int x, int y) {
            return new Rect(x, y, x, y);
        }

        static Rect size(int left, int top, int width, int height) {
            return new Rect(left, top, left + width, top + height);
        }

        int width() {
            return right - left;
        }

        int height() {
            return bottom - top;
        }

        int centerX() {
            return left + width() / 2;
        }

        int centerY() {
            return top + height() / 2;
        }

        Rect expand(int pixels) {
            return new Rect(left - pixels, top - pixels, right + pixels, bottom + pixels);
        }

        Rect translate(int x, int y) {
            return new Rect(left + x, top + y, right + x, bottom + y);
        }

        boolean within(MapView view, int margin) {
            return left >= view.left() + margin && right <= view.right() - margin
                    && top >= view.top() + margin && bottom <= view.bottom() - margin;
        }

        boolean intersects(Rect other) {
            return left < other.right && right > other.left && top < other.bottom && bottom > other.top;
        }

        boolean intersects(MapView view) {
            return left < view.right() && right > view.left() && top < view.bottom() && bottom > view.top();
        }

        boolean contains(double x, double y, int padding) {
            return x >= left - padding && x < right + padding && y >= top - padding && y < bottom + padding;
        }
    }

    private static int round(double value) {
        return (int) Math.round(value);
    }
}
