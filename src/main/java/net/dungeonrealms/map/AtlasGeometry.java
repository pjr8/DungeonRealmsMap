package net.dungeonrealms.map;

import java.util.List;

/** Hit testing for the fullscreen atlas at the same zoom and icon anchors as rendering. */
final class AtlasGeometry {
    private static final double ROUTE_PICK_RADIUS = 5.0;

    private AtlasGeometry() {
    }

    static MapState.Waypoint hitPin(MapPack.Layer layer, List<MapState.Waypoint> waypoints,
                                    MapView view, double x, double y) {
        for (int i = waypoints.size() - 1; i >= 0; i--) {
            MapState.Waypoint pin = waypoints.get(i);
            if (MapRenderer.iconHit(layer, pin.icon(), view.screenX(pin.x(), pin.z()),
                    view.screenY(pin.x(), pin.z()), x, y)) {
                return pin;
            }
        }
        return null;
    }

    static MapPack.Feature hitFeature(MapPack.Layer layer, LayerIndex index, MapState state, MapView view,
                                      double x, double y) {
        MapPack.Point closest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (MapPack.Point point : index.points(ShapeBounds.of(view.worldBounds(AtlasMarkers.MAX_MARKER_PADDING)))) {
            if (!visible(point, layer, state, view)) {
                continue;
            }
            double px = view.screenX(point.x(), point.z());
            double py = view.screenY(point.x(), point.z());
            double candidate = distanceSquared(px, py, x, y);
            if (candidate < distance && MapRenderer.iconHit(layer, point.icon(), px, py, x, y)) {
                distance = candidate;
                closest = point;
            }
        }
        if (closest != null) {
            return closest;
        }

        return hitShape(layer, index, state, view, x, y, null, null);
    }

    static MapPack.Feature hitShape(MapPack.Layer layer, LayerIndex index, MapState state, MapView view, double x, double y,
                                    String selectedId, String highlightedRouteId) {
        if (!view.contains(x, y)) {
            return null;
        }
        double worldX = view.worldX(x, y);
        double worldZ = view.worldZ(x, y);
        double radius = ROUTE_PICK_RADIUS / view.zoom();
        ShapeBounds routeBounds = new ShapeBounds(worldX - radius, worldZ - radius, worldX + radius, worldZ + radius);
        for (MapPack.Route route : index.routes(routeBounds)) {
            if (!route.id().equals(selectedId) && !route.id().equals(highlightedRouteId)
                    && !visible(route, layer, state, view)) {
                continue;
            }
            List<MapPack.Vertex> vertices = route.vertices();
            for (int i = 1; i < vertices.size(); i++) {
                MapPack.Vertex a = vertices.get(i - 1);
                MapPack.Vertex b = vertices.get(i);
                if (nearSegment(x, y, view.screenX(a.x(), a.z()), view.screenY(a.x(), a.z()),
                        view.screenX(b.x(), b.z()), view.screenY(b.x(), b.z()))) {
                    return route;
                }
            }
        }

        List<MapPack.Region> regions = index.regions(ShapeBounds.at(worldX, worldZ));
        for (int i = regions.size() - 1; i >= 0; i--) {
            MapPack.Region region = regions.get(i);
            if ((region.id().equals(selectedId) || visible(region, layer, state, view))
                    && contains(region.vertices(), worldX, worldZ)) {
                return region;
            }
        }
        return null;
    }

    private static boolean visible(MapPack.Feature feature, MapPack.Layer layer, MapState state, MapView view) {
        return MapRenderer.visible(layer, state, feature.category(), view.zoom(), false);
    }

    static boolean contains(List<MapPack.Vertex> vertices, double x, double z) {
        if (vertices.isEmpty()) {
            return false;
        }
        boolean inside = false;
        MapPack.Vertex previous = vertices.getLast();
        for (MapPack.Vertex next : vertices) {
            if ((next.z() > z) != (previous.z() > z)
                    && x < (previous.x() - next.x()) * (z - next.z()) / (previous.z() - next.z()) + next.x()) {
                inside = !inside;
            }
            previous = next;
        }
        return inside;
    }

    private static double distanceSquared(double x1, double y1, double x2, double y2) {
        double dx = x1 - x2;
        double dy = y1 - y2;
        return dx * dx + dy * dy;
    }

    private static boolean nearSegment(double x, double y, double ax, double ay, double bx, double by) {
        double length = distanceSquared(ax, ay, bx, by);
        if (length == 0) {
            return distanceSquared(x, y, ax, ay) <= ROUTE_PICK_RADIUS * ROUTE_PICK_RADIUS;
        }
        double t = Math.clamp(((x - ax) * (bx - ax) + (y - ay) * (by - ay)) / length, 0.0, 1.0);
        return distanceSquared(x, y, ax + t * (bx - ax), ay + t * (by - ay)) <= ROUTE_PICK_RADIUS * ROUTE_PICK_RADIUS;
    }

    static final class LayerIndex {
        private final AtlasBoundsIndex<MapPack.Tile> terrain;
        private final AtlasBoundsIndex<MapPack.Point> points;
        private final AtlasBoundsIndex<MapPack.Region> regions;
        private final AtlasBoundsIndex<MapPack.Route> routes;
        private final AtlasBoundsIndex<MapPack.Label> labels;

        LayerIndex(MapPack.Layer layer) {
            terrain = new AtlasBoundsIndex<>(layer.terrain(), tile -> ShapeBounds.of(tile.bounds()));
            points = new AtlasBoundsIndex<>(layer.points(), point -> ShapeBounds.at(point.x(), point.z()));
            regions = new AtlasBoundsIndex<>(layer.regions(), region -> ShapeBounds.of(region.vertices()));
            routes = new AtlasBoundsIndex<>(layer.routes(), route -> ShapeBounds.of(route.vertices()));
            labels = new AtlasBoundsIndex<>(layer.labels(), label -> ShapeBounds.at(label.x(), label.z()));
        }

        List<MapPack.Tile> terrain(ShapeBounds bounds) {
            return terrain.intersecting(bounds);
        }

        List<MapPack.Point> points(ShapeBounds bounds) {
            return points.intersecting(bounds);
        }

        List<MapPack.Region> regions(ShapeBounds bounds) {
            return regions.intersecting(bounds);
        }

        List<MapPack.Route> routes(ShapeBounds bounds) {
            return routes.intersecting(bounds);
        }

        List<MapPack.Label> labels(ShapeBounds bounds) {
            return labels.intersecting(bounds);
        }
    }


    record ShapeBounds(double minX, double minZ, double maxX, double maxZ) {
        static ShapeBounds of(MapPack.Bounds bounds) {
            return new ShapeBounds(bounds.minX(), bounds.minZ(), bounds.maxX(), bounds.maxZ());
        }

        static ShapeBounds at(double x, double z) {
            return new ShapeBounds(x, z, x, z);
        }

        boolean intersects(ShapeBounds other) {
            return minX <= other.maxX && maxX >= other.minX && minZ <= other.maxZ && maxZ >= other.minZ;
        }

        boolean contains(ShapeBounds other) {
            return minX <= other.minX && maxX >= other.maxX && minZ <= other.minZ && maxZ >= other.maxZ;
        }

        ShapeBounds union(ShapeBounds other) {
            return new ShapeBounds(Math.min(minX, other.minX), Math.min(minZ, other.minZ),
                    Math.max(maxX, other.maxX), Math.max(maxZ, other.maxZ));
        }

        double width() {
            return maxX - minX;
        }

        double height() {
            return maxZ - minZ;
        }


        static ShapeBounds of(List<MapPack.Vertex> vertices) {
            MapPack.Vertex first = vertices.getFirst();
            double minX = first.x();
            double minZ = first.z();
            double maxX = first.x();
            double maxZ = first.z();
            for (MapPack.Vertex vertex : vertices) {
                minX = Math.min(minX, vertex.x());
                minZ = Math.min(minZ, vertex.z());
                maxX = Math.max(maxX, vertex.x());
                maxZ = Math.max(maxZ, vertex.z());
            }
            return new ShapeBounds(minX, minZ, maxX, maxZ);
        }

        double centerX() {
            return (minX + maxX) / 2.0;
        }

        double centerZ() {
            return (minZ + maxZ) / 2.0;
        }
    }
}
