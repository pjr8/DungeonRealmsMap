package net.dungeonrealms.map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;

import java.io.DataInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Loads bundled and optional local map packs without extracting archives. */
public final class MapPackLoader {
    private static final System.Logger LOGGER = System.getLogger(MapPackLoader.class.getName());
    private static final Gson GSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final String RESOURCES = "/assets/dungeonrealmsmap/map/";
    private static final String MANIFEST = "pack.json";
    private static final int ASSET_LIMIT = 16 * 1024 * 1024;
    private static final int JSON_LIMIT = 8 * 1024 * 1024;
    private static final int WORLD_LIMIT = 30_000_000;
    private static final int PNG_LIMIT = 2048;
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_.-]{0,127}");
    private static final Pattern DIMENSION = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern PATH_SEGMENT = Pattern.compile("[a-zA-Z0-9_.-]+");
    private static final Set<String> GEAR_SLOTS = Set.of("head", "chest", "legs", "feet", "hand", "offhand");
    private static final Set<String> ACTIONS = Set.of(
            "setWaypoint", "openDetails", "toggleCompleted", "toggleFavorite", "highlightRoute");

    private MapPackLoader() {}

    /** Loads bundled content first, followed by valid packs in the given directory. */
    public static List<MapPack> load(Path packsDirectory) {
        return load(packsDirectory, message -> LOGGER.log(System.Logger.Level.WARNING, message));
    }

    /** Loads packs and sends human-readable diagnostics for invalid entries to the given consumer. */
    public static List<MapPack> load(Path packsDirectory, Consumer<String> warning) {
        List<MapPack> packs = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        MapPack.Assets bundled = path -> {
            InputStream asset = MapPackLoader.class.getResourceAsStream(RESOURCES + path);
            if (asset == null) {
                throw new IOException("Missing " + path);
            }
            return asset;
        };
        try {
            MapPack pack = readPack(bundled, bundled);
            if (!MapPack.BUNDLED_ID.equals(pack.id())) {
                throw new IllegalArgumentException("Unexpected bundled map pack ID");
            }
            addPack(pack, packs, ids);
        } catch (IOException | IllegalArgumentException invalid) {
            warning.accept("Bundled map pack: " + invalid.getMessage());
        }

        ids.add(MapPack.BUNDLED_ID);
        try {
            Files.createDirectories(packsDirectory);
            List<Path> entries;
            try (var children = Files.list(packsDirectory)) {
                entries = children.sorted().toList();
            }
            for (Path entry : entries) {
                try {
                    if (Files.isDirectory(entry) && Files.exists(entry.resolve(MANIFEST))) {
                        Path root = entry.toRealPath();
                        MapPack.Assets directory = path -> openDirectory(root, path);
                        addPack(readPack(directory, directory), packs, ids);
                    } else if (Files.isRegularFile(entry) && entry.getFileName().toString()
                            .toLowerCase(Locale.ROOT).endsWith(".zip")) {
                        Path file = entry.toRealPath();
                        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
                            addPack(readPack(path -> openZipEntry(zip, path), path -> openZip(file, path)), packs, ids);
                        }
                    }
                } catch (IOException | IllegalArgumentException invalid) {
                    warning.accept(entry.getFileName() + ": " + invalid.getMessage());
                }
            }
        } catch (IOException invalid) {
            warning.accept("Map pack directory: " + invalid.getMessage());
        }
        return List.copyOf(packs);
    }

    private static void addPack(MapPack pack, List<MapPack> packs, Set<String> ids) {
        if (!ids.add(pack.id())) {
            throw new IllegalArgumentException("Duplicate pack ID " + pack.id());
        }
        packs.add(pack);
    }

    private static MapPack readPack(MapPack.Assets reader, MapPack.Assets runtime) throws IOException {
        JsonObject manifest = readJson(reader, MANIFEST);
        if (integer(manifest, "schemaVersion", 0, 1) != 1) {
            throw new IllegalArgumentException("Unsupported map pack schema");
        }
        String packId = id(manifest, "id");
        String name = name(manifest, null, 100);
        List<MapPack.Host> servers = new ArrayList<>();
        for (JsonElement item : array(manifest, "servers", 128)) {
            servers.add(MapPack.Host.parse(string(item, "server", 270), true));
        }
        Set<String> saves = new HashSet<>();
        for (JsonElement item : array(manifest, "saves", 128)) {
            saves.add(string(item, "save", 100).strip().toLowerCase(Locale.ROOT));
        }

        JsonObject terrain = readJson(reader, text(manifest, "terrain", "terrain.json", 300));
        JsonObject features = readJson(reader, text(manifest, "features", "features.json", 300));
        List<JsonObject> maps = objects(terrain, "maps", 128);
        if (maps.isEmpty()) {
            throw new IllegalArgumentException("At least one map layer is required");
        }
        Map<String, FeatureContent> content = new HashMap<>();
        for (JsonObject map : maps) {
            String mapId = id(map, "id");
            if (content.putIfAbsent(mapId, new FeatureContent()) != null) {
                throw new IllegalArgumentException("Duplicate map layer ID " + mapId);
            }
        }

        List<MapPack.Icon> icons = readIcons(features, reader);
        Map<String, MapPack.Category> categories = readCategories(features);
        String primaryMap = id(maps.getFirst(), "id");
        readFeatures(features, primaryMap, content, categories);
        readLabels(features, primaryMap, content);

        List<MapPack.Layer> layers = new ArrayList<>();
        for (JsonObject map : maps) {
            String mapId = id(map, "id");
            String dimension = checkedDimension(text(map, "dimension", "minecraft:overworld", 128));
            Set<String> dimensions = new HashSet<>();
            dimensions.add(dimension);
            for (JsonElement item : array(map, "dimensions", 128)) {
                dimensions.add(checkedDimension(string(item, "dimension", 128)));
            }
            MapPack.Bounds bounds = bounds(object(map.get("bounds"), "bounds"));
            List<MapPack.Tile> tiles = readTiles(map, bounds, reader);
            FeatureContent layerContent = content.get(mapId);
            layers.add(new MapPack.Layer(packId, mapId, name(map, mapId, 100), dimension, dimensions,
                    bounds, tiles, List.copyOf(categories.values()), icons,
                    layerContent.points, layerContent.regions, layerContent.routes, layerContent.labels));
        }
        return new MapPack(packId, name, servers, saves, layers, runtime);
    }

    private static List<MapPack.Tile> readTiles(JsonObject layer, MapPack.Bounds bounds, MapPack.Assets reader)
            throws IOException {
        List<MapPack.Tile> tiles = new ArrayList<>();
        for (JsonObject item : objects(layer, "tiles", 16384)) {
            MapPack.Bounds tile = bounds(item);
            if (!bounds.contains(tile)) {
                throw new IllegalArgumentException("Tile extends outside map bounds");
            }
            String path = requireRelativePath(text(item, "path", null, 300));
            int width = integer(item, "width", 1, PNG_LIMIT);
            int height = integer(item, "height", 1, PNG_LIMIT);
            validatePng(reader, path, width, height, PNG_LIMIT);
            tiles.add(new MapPack.Tile(path, tile, width, height));
        }
        return tiles;
    }

    private static List<MapPack.Icon> readIcons(JsonObject data, MapPack.Assets reader)
            throws IOException {
        List<MapPack.Icon> icons = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonObject item : objects(data, "icons", 256)) {
            String iconId = id(item, "id");
            if (!ids.add(iconId)) {
                throw new IllegalArgumentException("Duplicate icon ID " + iconId);
            }
            String path = text(item, "path", "", 300);
            if (!path.isEmpty()) {
                path = requireRelativePath(path);
                validatePng(reader, path, 0, 0, 512);
            }
            icons.add(new MapPack.Icon(iconId, text(item, "glyph", "?", 16), path,
                    optionalInteger(item, "width", 14, 1, 64), optionalInteger(item, "height", 14, 1, 64),
                    number(item, "anchorX", 0.5, 0, 1), number(item, "anchorY", 0.5, 0, 1)));
        }
        return icons;
    }

    private static Map<String, MapPack.Category> readCategories(JsonObject data) {
        Map<String, MapPack.Category> categories = new LinkedHashMap<>();
        for (JsonObject item : objects(data, "categories", 256)) {
            String id = id(item, "id");
            MapPack.Category category = new MapPack.Category(id, name(item, id, 100),
                    optionalId(item, "icon", id), color(item, 0xFFFFFFFF),
                    number(item, "minZoom", 0.0, 0, 128), bool(item, "fullscreen", true),
                    bool(item, "minimap", true), bool(item, "defaultEnabled", true));
            if (categories.putIfAbsent(id, category) != null) {
                throw new IllegalArgumentException("Duplicate category ID " + id);
            }
        }
        return categories;
    }

    private static void readFeatures(JsonObject data, String defaultMap, Map<String, FeatureContent> content,
                                     Map<String, MapPack.Category> categories) {
        for (JsonObject item : objects(data, "points", 30000)) {
            FeatureHeader header = readFeature(item, defaultMap, content, categories, "setWaypoint");
            header.content.points.add(new MapPack.Point(header.id, header.name, header.category.id(), header.icon,
                    coordinate(item, "x"), optionalY(item), coordinate(item, "z"), header.description, header.action,
                    text(item, "labelStyle", "", 32), readGear(item), readLootLines(item, "otherLoot", 40, 160)));
        }
        for (JsonObject item : objects(data, "regions", 5000)) {
            FeatureHeader header = readFeature(item, defaultMap, content, categories, "openDetails");
            List<MapPack.Vertex> vertices = vertices(item, 3);
            MapPack.Vertex anchor = has(item, "x") || has(item, "z")
                    ? new MapPack.Vertex(coordinate(item, "x"), coordinate(item, "z")) : center(vertices);
            header.content.regions.add(new MapPack.Region(header.id, header.name, header.category.id(), header.icon,
                    vertices, header.description, header.action, color(item, header.category.color()),
                    anchor, optionalY(item)));
        }
        for (JsonObject item : objects(data, "routes", 5000)) {
            FeatureHeader header = readFeature(item, defaultMap, content, categories, "highlightRoute");
            header.content.routes.add(new MapPack.Route(header.id, header.name, header.category.id(), header.icon,
                    vertices(item, 2), header.description, header.action, color(item, header.category.color())));
        }
    }

    private static List<MapPack.GearDrop> readGear(JsonObject point) {
        List<MapPack.GearDrop> gear = new ArrayList<>();
        for (JsonObject item : objects(point, "gear", 6)) {
            String slot = text(item, "slot", null, 12);
            if (!GEAR_SLOTS.contains(slot)) {
                throw new IllegalArgumentException("Invalid gear slot " + slot);
            }
            String icon = text(item, "icon", null, 128);
            if (!DIMENSION.matcher(icon.contains(":") ? icon : "minecraft:" + icon).matches()) {
                throw new IllegalArgumentException("Invalid gear item ID " + icon);
            }
            gear.add(new MapPack.GearDrop(name(item, null, 160), slot, integer(item, "tier", 1, 5), icon,
                    readLootLines(item, "stats", 40, 240)));
        }
        return gear;
    }

    private static List<String> readLootLines(JsonObject item, String key, int count, int length) {
        List<String> lines = new ArrayList<>();
        for (JsonElement entry : array(item, key, count)) {
            String line = string(entry, key + " entry", length).strip();
            if (line.isEmpty()) {
                throw new IllegalArgumentException(key + " entries must not be blank");
            }
            lines.add(line);
        }
        return lines;
    }

    private static void readLabels(JsonObject data, String defaultMap, Map<String, FeatureContent> maps) {
        for (JsonObject item : objects(data, "labels", 4096)) {
            String labelId = id(item, "id");
            String mapId = optionalId(item, "mapId", defaultMap);
            FeatureContent content = maps.get(mapId);
            if (content == null || !content.ids.add(labelId)) {
                throw new IllegalArgumentException("Invalid map or duplicate ID for label " + labelId);
            }
            content.labels.add(new MapPack.Label(labelId, name(item, null, 150), coordinate(item, "x"),
                    coordinate(item, "z"), text(item, "style", "region", 32)));
        }
    }

    private static FeatureHeader readFeature(JsonObject item, String defaultMap, Map<String, FeatureContent> maps,
                                             Map<String, MapPack.Category> categories, String defaultAction) {
        String featureId = id(item, "id");
        String mapId = optionalId(item, "mapId", defaultMap);
        FeatureContent content = maps.get(mapId);
        if (content == null) {
            throw new IllegalArgumentException(featureId + " refers to unknown map " + mapId);
        }
        if (!content.ids.add(featureId)) {
            throw new IllegalArgumentException("Duplicate feature ID " + featureId + " in " + mapId);
        }
        String categoryId = id(item, "category");
        MapPack.Category category = categories.get(categoryId);
        if (category == null) {
            throw new IllegalArgumentException(featureId + " refers to unknown category " + categoryId);
        }
        String action = text(item, "action", defaultAction, 64);
        if (!ACTIONS.contains(action)) {
            throw new IllegalArgumentException(featureId + " has unsupported action " + action);
        }
        return new FeatureHeader(content, featureId, name(item, null, 150), category,
                optionalId(item, "icon", category.icon()), text(item, "description", "", 4096), action);
    }

    private record FeatureHeader(FeatureContent content, String id, String name, MapPack.Category category,
                                 String icon, String description, String action) {}

    private static final class FeatureContent {
        private final Set<String> ids = new HashSet<>();
        private final List<MapPack.Point> points = new ArrayList<>();
        private final List<MapPack.Region> regions = new ArrayList<>();
        private final List<MapPack.Route> routes = new ArrayList<>();
        private final List<MapPack.Label> labels = new ArrayList<>();
    }

    private static List<MapPack.Vertex> vertices(JsonObject feature, int minimum) {
        List<MapPack.Vertex> vertices = new ArrayList<>();
        for (JsonObject item : objects(feature, "vertices", 4096)) {
            vertices.add(new MapPack.Vertex(coordinate(item, "x"), coordinate(item, "z")));
        }
        if (new HashSet<>(vertices).size() < minimum) {
            throw new IllegalArgumentException("Not enough distinct vertices in " + id(feature, "id"));
        }
        return vertices;
    }

    private static MapPack.Vertex center(List<MapPack.Vertex> vertices) {
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (MapPack.Vertex vertex : vertices) {
            minX = Math.min(minX, vertex.x());
            maxX = Math.max(maxX, vertex.x());
            minZ = Math.min(minZ, vertex.z());
            maxZ = Math.max(maxZ, vertex.z());
        }
        return new MapPack.Vertex((minX + maxX) / 2, (minZ + maxZ) / 2);
    }

    private static MapPack.Bounds bounds(JsonObject data) {
        int x1 = integer(data, "x1", -WORLD_LIMIT, WORLD_LIMIT);
        int z1 = integer(data, "z1", -WORLD_LIMIT, WORLD_LIMIT);
        int x2 = integer(data, "x2", -WORLD_LIMIT, WORLD_LIMIT);
        int z2 = integer(data, "z2", -WORLD_LIMIT, WORLD_LIMIT);
        if (x2 <= x1 || z2 <= z1) {
            throw new IllegalArgumentException("Map bounds must have positive width and height");
        }
        return new MapPack.Bounds(x1, z1, x2, z2);
    }

    private static double coordinate(JsonObject data, String key) {
        return number(data, key, null, -WORLD_LIMIT, WORLD_LIMIT);
    }

    private static Double optionalY(JsonObject data) {
        return has(data, "y") ? coordinate(data, "y") : null;
    }

    private static String checkedDimension(String value) {
        if (!DIMENSION.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid dimension " + value);
        }
        return value;
    }

    private static String id(JsonObject data, String key) {
        return optionalId(data, key, null);
    }

    private static String optionalId(JsonObject data, String key, String fallback) {
        String value = text(data, key, fallback, 128);
        if (!ID.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid ID in " + key + ": " + value);
        }
        return value;
    }

    private static int color(JsonObject data, int fallback) {
        if (!has(data, "color")) {
            return fallback;
        }
        String value = text(data, "color", null, 9);
        if (!value.matches("#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})")) {
            throw new IllegalArgumentException("Color must use #RRGGBB or #AARRGGBB");
        }
        int color = Integer.parseUnsignedInt(value.substring(1), 16);
        return value.length() == 7 ? 0xFF000000 | color : color;
    }

    private static boolean bool(JsonObject data, String key, boolean fallback) {
        if (!has(data, key)) {
            return fallback;
        }
        JsonElement item = data.get(key);
        if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException(key + " must be a boolean");
        }
        return item.getAsBoolean();
    }

    private static int optionalInteger(JsonObject data, String key, int fallback, int min, int max) {
        return has(data, key) ? integer(data, key, min, max) : fallback;
    }

    private static int integer(JsonObject data, String key, int min, int max) {
        double value = number(data, key, null, min, max);
        if (value != Math.rint(value)) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        return (int) value;
    }

    private static double number(JsonObject data, String key, Double fallback, double min, double max) {
        if (!has(data, key) && fallback != null) {
            return fallback;
        }
        JsonElement item = data.get(key);
        if (item == null || !item.isJsonPrimitive() || !item.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(key + " must be a number");
        }
        double value = item.getAsDouble();
        if (!Double.isFinite(value) || value < min || value > max) {
            throw new IllegalArgumentException(key + " is out of range");
        }
        return value;
    }

    private static String name(JsonObject data, String fallback, int maxLength) {
        String value = text(data, "name", fallback, maxLength).strip();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Name must not be blank");
        }
        return value;
    }

    private static String text(JsonObject data, String key, String fallback, int maxLength) {
        return !has(data, key) && fallback != null ? fallback : string(data.get(key), key, maxLength);
    }

    private static String string(JsonElement item, String key, int maxLength) {
        if (item == null || !item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(key + " must be a string");
        }
        String value = item.getAsString();
        if (value.length() > maxLength) {
            throw new IllegalArgumentException(key + " exceeds " + maxLength + " characters");
        }
        return value;
    }

    private static boolean has(JsonObject data, String key) {
        return data.has(key) && !data.get(key).isJsonNull();
    }

    private static List<JsonObject> objects(JsonObject data, String key, int maximum) {
        List<JsonObject> objects = new ArrayList<>();
        for (JsonElement item : array(data, key, maximum)) {
            objects.add(object(item, key + " item"));
        }
        return objects;
    }

    private static JsonArray array(JsonObject data, String key, int maximum) {
        if (!has(data, key)) {
            return new JsonArray();
        }
        JsonElement item = data.get(key);
        if (!item.isJsonArray() || item.getAsJsonArray().size() > maximum) {
            throw new IllegalArgumentException(key + " must be an array with at most " + maximum + " items");
        }
        return item.getAsJsonArray();
    }

    private static JsonObject object(JsonElement data, String key) {
        if (data == null || !data.isJsonObject()) {
            throw new IllegalArgumentException(key + " must be an object");
        }
        return data.getAsJsonObject();
    }

    private static JsonObject readJson(MapPack.Assets reader, String file) throws IOException {
        String path = requireRelativePath(file);
        try (InputStream raw = reader.open(path)) {
            byte[] bytes = raw.readNBytes(JSON_LIMIT + 1);
            if (bytes.length > JSON_LIMIT) {
                throw new IOException(path + " exceeds the JSON size limit");
            }
            return object(GSON.fromJson(new String(bytes, StandardCharsets.UTF_8), JsonElement.class), path);
        } catch (JsonParseException invalid) {
            throw new IOException("Invalid JSON in " + path + ": " + invalid.getMessage(), invalid);
        }
    }

    private static void validatePng(MapPack.Assets reader, String path, int width, int height, int max)
            throws IOException {
        if (!path.toLowerCase(Locale.ROOT).endsWith(".png")) {
            throw new IllegalArgumentException("Expected a PNG asset: " + path);
        }
        try (DataInputStream image = new DataInputStream(reader.open(path))) {
            checkPngHeader(image, path, width, height, max);
        }
    }

    private static void checkPngHeader(DataInputStream image, String path, int width, int height, int max)
            throws IOException {
        if (image.readLong() != 0x89504E470D0A1A0AL || image.readInt() != 13 || image.readInt() != 0x49484452) {
            throw new IOException("Invalid PNG header in " + path);
        }
        int actualWidth = image.readInt();
        int actualHeight = image.readInt();
        if (actualWidth < 1 || actualHeight < 1 || actualWidth > max || actualHeight > max
                || (width != 0 && actualWidth != width) || (height != 0 && actualHeight != height)) {
            throw new IOException("Unexpected PNG dimensions in " + path);
        }
    }

    static InputStream openAsset(MapPack.Assets assets, String path) throws IOException {
        return new AssetStream(assets.open(path), path);
    }

    /** Caps the actual bytes read, including from ZIP entries that misstate their uncompressed size. */
    private static final class AssetStream extends FilterInputStream {
        private final String path;
        private int remaining = ASSET_LIMIT;

        private AssetStream(InputStream input, String path) {
            super(input);
            this.path = path;
        }

        @Override
        public int read() throws IOException {
            int value = in.read();
            if (value >= 0) {
                if (remaining == 0) {
                    throw new IOException(path + " exceeds the asset size limit");
                }
                remaining--;
            }
            return value;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            if (remaining == 0 && length > 0) {
                return read();
            }
            int count = in.read(bytes, offset, Math.min(length, remaining));
            if (count > 0) {
                remaining -= count;
            }
            return count;
        }

        @Override
        public long skip(long amount) throws IOException {
            long count = in.skip(Math.min(amount, remaining));
            remaining -= (int) count;
            return count;
        }

        @Override
        public int available() throws IOException {
            return Math.min(in.available(), remaining);
        }

        @Override
        public boolean markSupported() {
            return false;
        }

        @Override
        public void reset() throws IOException {
            throw new IOException("Mark/reset unsupported");
        }
    }


    static String requireRelativePath(String path) {
        if (path == null || path.isEmpty() || path.length() > 300) {
            throw new IllegalArgumentException("Invalid map asset path");
        }
        for (String component : path.split("/", -1)) {
            if (!PATH_SEGMENT.matcher(component).matches() || component.equals(".") || component.equals("..")
                    || component.endsWith(".")) {
                throw new IllegalArgumentException("Invalid map asset path: " + path);
            }
        }
        return path;
    }

    private static InputStream openDirectory(Path root, String path) throws IOException {
        Path file = root.resolve(path).toRealPath();
        if (!file.startsWith(root) || !Files.isRegularFile(file) || Files.size(file) > ASSET_LIMIT) {
            throw new IOException("Invalid asset " + path);
        }
        return Files.newInputStream(file);
    }

    private static InputStream openZipEntry(ZipFile zip, String path) throws IOException {
        ZipEntry entry = zip.getEntry(path);
        if (entry == null || entry.isDirectory() || entry.getSize() < 0 || entry.getSize() > ASSET_LIMIT) {
            throw new IOException("Invalid ZIP asset " + path);
        }
        return zip.getInputStream(entry);
    }

    private static InputStream openZip(Path file, String path) throws IOException {
        ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8);
        InputStream asset;
        try {
            asset = openZipEntry(zip, path);
        } catch (IOException | RuntimeException failure) {
            zip.close();
            throw failure;
        }
        return new FilterInputStream(asset) {
            @Override
            public void close() throws IOException {
                try {
                    super.close();
                } finally {
                    zip.close();
                }
            }
        };
    }
}
