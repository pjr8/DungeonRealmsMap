package net.dungeonrealms.map;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Immutable catalogue of terrain, navigation features, and the worlds where they apply. */
public final class MapPack {
    static final String BUNDLED_ID = "dungeonrealms";
    static final String DUNGEON_ID = "@dungeon";
    static final String DUNGEON_ATLAS_ID = "dungeon-atlas";

    private final String id;
    private final String name;
    private final List<Host> servers;
    private final Set<String> saves;
    private final List<Layer> maps;
    private final Map<String, Layer> mapsById;
    private final Map<String, List<Layer>> mapsByDimension;
    private final Assets assets;
    private final MapPack assetOwner;

    MapPack(String id, String name, List<Host> servers, Set<String> saves, List<Layer> maps, Assets assets) {
        this(id, name, servers, saves, maps, assets, null);
    }

    private MapPack(String id, String name, List<Host> servers, Set<String> saves, List<Layer> maps, Assets assets,
                    MapPack assetOwner) {
        this.id = id;
        this.name = name;
        this.servers = List.copyOf(servers);
        this.saves = Set.copyOf(saves);
        this.maps = List.copyOf(maps);
        this.mapsById = index(this.maps, Layer::id);
        Map<String, List<Layer>> dimensions = new HashMap<>();
        for (Layer layer : this.maps) {
            for (String dimension : layer.dimensions()) {
                dimensions.computeIfAbsent(dimension, ignored -> new ArrayList<>()).add(layer);
            }
        }
        dimensions.replaceAll((dimension, layers) -> List.copyOf(layers));
        this.mapsByDimension = Map.copyOf(dimensions);
        this.assets = assets;
        this.assetOwner = assetOwner == null ? this : assetOwner;
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public List<Layer> maps() {
        return maps;
    }

    public Layer map(String id) {
        return id == null ? null : mapsById.get(id);
    }

    MapPack assetOwner() {
        return assetOwner;
    }

    MapPack forDungeon(String dungeonId, String instance, String dimension) {
        if (dungeonId == null) {
            return null;
        }
        List<Layer> views = maps.stream()
                .filter(layer -> layer.dungeonView != null && dungeonId.equals(layer.dungeonView.id())
                        && !layer.dungeonView.archived())
                .map(layer -> layer.forDungeon(instance, dimension)).toList();
        return views.isEmpty() ? null
                : new MapPack(DUNGEON_ID, "Live dungeon", List.of(), Set.of(), views, assets, assetOwner);
    }

    Layer dungeonFloor(int y) {
        Layer defaultLayer = maps.getFirst();
        for (Layer candidate : maps) {
            DungeonView view = candidate.dungeonView;
            if (view == null) {
                continue;
            }
            if (view.contains(y)) {
                return candidate;
            }
            if (view.defaultView()) {
                defaultLayer = candidate;
            }
        }
        return defaultLayer;
    }

    Layer layerAt(Layer preferred, double x, double z) {
        if (preferred.dungeonView() == null && !preferred.bounds().contains(x, z)) {
            for (Layer candidate : maps) {
                if (candidate.bounds().contains(x, z)) {
                    return candidate;
                }
            }
        }
        return preferred;
    }

    public Layer layer(String dimension) {
        List<Layer> candidates = layersFor(dimension);
        return candidates.isEmpty() ? null : candidates.getFirst();
    }

    List<Layer> layersFor(String dimension) {
        return dimension == null ? List.of() : mapsByDimension.getOrDefault(dimension, List.of());
    }

    public boolean supportsServer(String address) {
        return supportsHost(Host.tryParse(address));
    }

    public boolean supportsSave(String saveName) {
        return supportsLocation(null, normalizeSaveName(saveName));
    }

    static String normalizeSaveName(String saveName) {
        return saveName == null ? null : saveName.strip().toLowerCase(Locale.ROOT);
    }

    boolean supportsLocation(Host host, String normalizedSaveName) {
        return (normalizedSaveName != null && saves.contains(normalizedSaveName)) || supportsHost(host);
    }

    private boolean supportsHost(Host host) {
        if (host != null) {
            for (Host pattern : servers) {
                if (pattern.matches(host)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static <T> Map<String, T> index(List<T> values, Function<T, String> id) {
        Map<String, T> entries = new HashMap<>();
        for (T value : values) {
            entries.put(id.apply(value), value);
        }
        return Map.copyOf(entries);
    }

    /** Opens a pack-relative asset. The caller owns the returned stream. */
    public InputStream open(String path) throws IOException {
        return MapPackLoader.openAsset(assets, MapPackLoader.requireRelativePath(path));
    }

    @FunctionalInterface
    interface Assets {
        InputStream open(String path) throws IOException;
    }

    record Host(String host, int port, boolean wildcard) {
        private static final Pattern DNS = Pattern.compile(
                "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)*[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
        private static final Pattern IPV6 = Pattern.compile("\\[([0-9a-f:.]+)](?::([0-9]{1,5}))?");

        static Host tryParse(String address) {
            if (address == null || address.isBlank()) {
                return null;
            }
            try {
                return parse(address, false);
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }

        static Host parse(String address, boolean allowWildcard) {
            String input = address.strip().toLowerCase(Locale.ROOT);
            boolean wildcard = input.startsWith("*.");
            if (wildcard) {
                if (!allowWildcard) {
                    throw new IllegalArgumentException("wildcard in server address");
                }
                input = input.substring(2);
            }

            String host;
            int port = -1;
            if (input.startsWith("[")) {
                Matcher matcher = IPV6.matcher(input);
                if (wildcard || !matcher.matches() || !matcher.group(1).contains(":")) {
                    throw new IllegalArgumentException("invalid IPv6 server address");
                }
                host = matcher.group(1);
                if (matcher.group(2) != null) {
                    port = parsePort(matcher.group(2));
                }
            } else if (!wildcard && input.indexOf(':') != input.lastIndexOf(':')) {
                if (!input.matches("[0-9a-f:.]+")) {
                    throw new IllegalArgumentException("invalid IPv6 server address");
                }
                host = input;
            } else {
                int colon = input.indexOf(':');
                if (colon >= 0) {
                    port = parsePort(input.substring(colon + 1));
                    input = input.substring(0, colon);
                }
                host = input.endsWith(".") ? input.substring(0, input.length() - 1) : input;
                if (host.length() > 253 || !DNS.matcher(host).matches()) {
                    throw new IllegalArgumentException("invalid server hostname");
                }
            }
            return new Host(host, port, wildcard);
        }

        private static int parsePort(String value) {
            if (!value.matches("[0-9]{1,5}")) {
                throw new IllegalArgumentException("invalid server port");
            }
            int port = Integer.parseInt(value);
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("invalid server port");
            }
            return port;
        }

        boolean matches(Host target) {
            int targetPort = target.port == -1 ? 25565 : target.port;
            if (port != -1 && targetPort != port) {
                return false;
            }
            return wildcard ? target.host.endsWith("." + host) : host.equals(target.host);
        }
    }

    /** Coverage or one tile's world rectangle. Maximum coordinates are exclusive. */
    public record Bounds(int minX, int minZ, int maxX, int maxZ) {
        public int width() {
            return maxX - minX;
        }

        public int height() {
            return maxZ - minZ;
        }

        public double centerX() {
            return (minX + (double) maxX) / 2;
        }

        public double centerZ() {
            return (minZ + (double) maxZ) / 2;
        }

        public boolean contains(double x, double z) {
            return x >= minX && x < maxX && z >= minZ && z < maxZ;
        }

        public boolean contains(Bounds other) {
            return other.minX >= minX && other.minZ >= minZ && other.maxX <= maxX && other.maxZ <= maxZ;
        }

        public boolean intersects(double left, double top, double right, double bottom) {
            return maxX > left && maxZ > top && minX < right && minZ < bottom;
        }
    }

    /** One north-up image placed in world coordinates. */
    public record Tile(String path, Bounds bounds, int width, int height) {}

    /** A named view of a dungeon, with an optional elevation range for automatic selection. */
    record DungeonView(String id, String view, String label, boolean defaultView, boolean archived,
                       Integer minY, Integer maxY) {
        boolean contains(int y) {
            return minY != null && maxY != null && y >= minY && y < maxY;
        }
    }

    /** Visibility defaults and appearance for a group of map features. */
    public record Category(String id, String name, String icon, int color, double minZoom, boolean fullscreen,
                           boolean minimap, boolean defaultEnabled) {}

    /** A fallback glyph and optional image, drawn at a normalized anchor point. */
    public record Icon(String id, String glyph, String path, int width, int height, double anchorX, double anchorY) {}

    /** An X/Z point in world space. */
    public record Vertex(double x, double z) {}

    /** Fields common to selectable map content. */
    public sealed interface Feature permits Point, Region, Route {
        String id();

        String name();

        String category();

        String icon();

        String description();

        String action();
    }

    /** A named drop and its authored preview at the set level. */
    public record GearDrop(String name, String slot, int tier, String icon, List<String> stats) {
        public GearDrop {
            stats = List.copyOf(stats);
        }
    }

    enum HandInTrigger { HOPPER, PEDESTAL }

    /** Accepted server item IDs and the block state that confirms a hand-in. */
    record HandIn(Set<String> items, HandInTrigger trigger) {
        HandIn {
            items = Set.copyOf(items);
        }
    }

    /** A location with optional elevation, equipment drops, and a configurable selection action. */
    public record Point(String id, String name, String category, String icon, double x, Double y, double z,
                        String description, String action, String labelStyle, List<GearDrop> gear,
                        List<String> otherLoot, HandIn handIn) implements Feature {
        public Point {
            gear = List.copyOf(gear);
            otherLoot = List.copyOf(otherLoot);
        }

        public Point(String id, String name, String category, String icon, double x, Double y, double z,
                     String description, String action, String labelStyle, List<GearDrop> gear, List<String> otherLoot) {
            this(id, name, category, icon, x, y, z, description, action, labelStyle, gear, otherLoot, null);
        }

        public Point(String id, String name, String category, String icon, double x, Double y, double z,
                     String description, String action, String labelStyle) {
            this(id, name, category, icon, x, y, z, description, action, labelStyle, List.of(), List.of(), null);
        }

        public Point(String id, String name, String category, String icon, double x, Double y, double z,
                     String description, String action) {
            this(id, name, category, icon, x, y, z, description, action, "");
        }
    }

    /** An optional cartographic caption at a curated position. */
    public record Label(String id, String name, double x, double z, String style) {}

    /** A selectable closed polygon. */
    public record Region(String id, String name, String category, String icon, List<Vertex> vertices,
                         String description, String action, int color, Vertex anchor, Double y) implements Feature {
        public Region {
            vertices = List.copyOf(vertices);
        }
    }

    /** A selectable open polyline. */
    public record Route(String id, String name, String category, String icon, List<Vertex> vertices,
                        String description, String action, int color) implements Feature {
        public Route {
            vertices = List.copyOf(vertices);
        }
    }

    /** One named set of terrain and features with a dimension and optional aliases. */
    public static final class Layer {
        private final String packId;
        private final String preferenceKey;
        private final String id;
        private final String name;
        private final String dimension;
        private final Set<String> dimensions;
        private final Bounds bounds;
        private final List<Tile> terrain;
        private final List<Category> categories;
        private final List<Icon> icons;
        private final List<Point> points;
        private final List<Region> regions;
        private final List<Route> routes;
        private final List<Label> labels;
        private final DungeonView dungeonView;
        private final Map<String, Category> categoryIndex;
        private final Map<String, Icon> iconIndex;
        private final Map<String, Point> pointIndex;
        private final Map<String, Route> routeIndex;

        Layer(String packId, String id, String name, String dimension, Set<String> dimensions, Bounds bounds,
              List<Tile> terrain, List<Category> categories, List<Icon> icons, List<Point> points,
              List<Region> regions, List<Route> routes, List<Label> labels) {
            this(packId, id, name, dimension, dimensions, bounds, terrain, categories, icons, points, regions,
                    routes, labels, null, packId + "/" + id);
        }

        Layer(String packId, String id, String name, String dimension, Set<String> dimensions, Bounds bounds,
              List<Tile> terrain, List<Category> categories, List<Icon> icons, List<Point> points,
              List<Region> regions, List<Route> routes, List<Label> labels, DungeonView dungeonView) {
            this(packId, id, name, dimension, dimensions, bounds, terrain, categories, icons, points, regions,
                    routes, labels, dungeonView, packId + "/" + (dungeonView == null ? id : dungeonView.id()));
        }

        private Layer(String packId, String id, String name, String dimension, Set<String> dimensions, Bounds bounds,
                      List<Tile> terrain, List<Category> categories, List<Icon> icons, List<Point> points,
                      List<Region> regions, List<Route> routes, List<Label> labels, DungeonView dungeonView,
                      String preferenceKey) {
            this.packId = packId;
            this.preferenceKey = preferenceKey;
            this.id = id;
            this.name = name;
            this.dimension = dimension;
            this.dimensions = Set.copyOf(dimensions);
            this.bounds = bounds;
            this.terrain = List.copyOf(terrain);
            this.categories = List.copyOf(categories);
            this.icons = List.copyOf(icons);
            this.points = List.copyOf(points);
            this.regions = List.copyOf(regions);
            this.routes = List.copyOf(routes);
            this.labels = List.copyOf(labels);
            this.dungeonView = dungeonView;
            this.categoryIndex = index(categories, Category::id);
            this.iconIndex = index(icons, Icon::id);
            this.pointIndex = index(points, Point::id);
            this.routeIndex = index(routes, Route::id);
        }

        String preferenceKey() {
            return preferenceKey;
        }

        DungeonView dungeonView() {
            return dungeonView;
        }

        private Layer forDungeon(String instance, String dimension) {
            return new Layer(DUNGEON_ID, id, name, dimension, Set.of(dimension), bounds, terrain, categories,
                    icons, points, regions, routes, labels, dungeonView, DUNGEON_ID + "/" + instance);
        }

        boolean isDungeonInstance() {
            return DUNGEON_ID.equals(packId);
        }

        boolean isPublicTerritoryCategory(String category) {
            return BUNDLED_ID.equals(packId) && "territory".equals(category);
        }

        Point point(String id) {
            return pointIndex.get(id);
        }

        Route route(String id) {
            return routeIndex.get(id);
        }

        public String packId() {
            return packId;
        }

        public String id() {
            return id;
        }

        public String name() {
            return name;
        }

        public String dimension() {
            return dimension;
        }

        public Set<String> dimensions() {
            return dimensions;
        }

        public boolean matchesDimension(String dimension) {
            return dimension != null && dimensions.contains(dimension);
        }

        public Bounds bounds() {
            return bounds;
        }

        public List<Tile> terrain() {
            return terrain;
        }

        public List<Category> categories() {
            return categories;
        }

        public Category category(String id) {
            return id == null ? null : categoryIndex.get(id);
        }

        public List<Icon> icons() {
            return icons;
        }

        public Icon icon(String id) {
            return id == null ? null : iconIndex.get(id);
        }

        public List<Point> points() {
            return points;
        }

        public List<Region> regions() {
            return regions;
        }

        public List<Label> labels() {
            return labels;
        }

        public List<Route> routes() {
            return routes;
        }
    }
}
