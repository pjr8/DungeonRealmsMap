package net.dungeonrealms.map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Stores client preferences and player-created map data outside the content packs. */
final class MapState implements AutoCloseable {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Gson STATE_READER = GSON.newBuilder()
            .registerTypeAdapter(Waypoint.class, (JsonDeserializer<Waypoint>) (value, type, context) -> {
                try {
                    return GSON.fromJson(value, Waypoint.class);
                } catch (RuntimeException invalidWaypoint) {
                    return null;
                }
            }).create();
    private static final long SAVE_DELAY_NANOS = TimeUnit.MILLISECONDS.toNanos(150);
    private static final int AVALON_WAYPOINT_REVISION = 1;
    private static final String WAYPOINT_PREFIX = "poi:";
    private static final String TEMPORARY_PREFIX = "temporary:";
    private static final String DEATH_WAYPOINT_ID = "death:latest";
    private static final String IMPA = "avalon.elite.impa-the-impaler";
    private static final String THRONE = "avalon.named.impa-s-throne";
    private static final String MAINLAND_ENTRANCE_PREFIX = "mainland.dungeon_entrances.";
    private static final Map<String, LegacyPosition> LEGACY_MAINLAND_POSITIONS = Map.of(
            MAINLAND_ENTRANCE_PREFIX + "the-bandit-trove", new LegacyPosition(-977, 62, 742),
            MAINLAND_ENTRANCE_PREFIX + "the-conjurer-s-chapel", new LegacyPosition(-1076, 72, 1001.5),
            MAINLAND_ENTRANCE_PREFIX + "varenglade", new LegacyPosition(-817.5, 59, 1400.5),
            MAINLAND_ENTRANCE_PREFIX + "the-infernal-abyss", new LegacyPosition(-281.5, 28, -478),
            MAINLAND_ENTRANCE_PREFIX + "towers-of-the-crystalline-void", new LegacyPosition(938.5, 42, 1054.5),
            "mainland.banks.tripoli", new LegacyPosition(-1344.5, 96, 336.5),
            "mainland.anvils.tripoli", new LegacyPosition(-1316.5, 96, 331.5),
            "mainland.elite.old-wheat-farmer", new LegacyPosition(-915, 60, 939),
            "mainland.elite.azemar-the-great-knight", new LegacyPosition(849, 62, 1313));
    private static final Logger LOGGER = LoggerFactory.getLogger(MapState.class);
    private static final Set<String> HUD_POSITIONS = Set.of(
            "top_right", "top_left", "bottom_right", "bottom_left");

    record Waypoint(String id, String name, double x, Integer y, double z, String icon, int color) {
        Waypoint {
            Objects.requireNonNull(id);
            Objects.requireNonNull(name);
            if (!Double.isFinite(x) || !Double.isFinite(z) || id.isBlank() || name.isBlank()) {
                throw new IllegalArgumentException("Invalid waypoint");
            }
            icon = icon == null || icon.isBlank() ? "waypoint" : icon;
        }
    }

    private record LegacyPosition(double x, int y, double z) {
        boolean matches(Waypoint waypoint) {
            return waypoint != null && waypoint.x() == x && Objects.equals(waypoint.y(), y) && waypoint.z() == z;
        }
    }

    enum HudSize {
        COMPACT("Compact", 94), STANDARD("Standard", 126), LARGE("Large", 160);

        private final String label;
        private final int width;

        HudSize(String label, int width) {
            this.label = label;
            this.width = width;
        }

        String label() {
            return label;
        }

        int width() {
            return width;
        }

        HudSize next() {
            return switch (this) {
                case COMPACT -> STANDARD;
                case STANDARD -> LARGE;
                case LARGE -> COMPACT;
            };
        }
    }

    private static final class Preferences {
        boolean minimap = true;
        boolean rotate;
        boolean showBeacon = true;
        boolean labels = true;
        boolean routeVisible = true;
        int routeColor = 0x69ded3;
        int routeOpacity = 85;
        int routeWidth = 2;
        double minimapZoom = 0.75;
        String hudPosition = "top_right";
        HudSize hudSize = HudSize.STANDARD;
        Map<String, LayerPreferences> layers = new HashMap<>();
    }

    private static final class LayerPreferences {
        Map<String, Boolean> visibility = new HashMap<>();
        Set<String> favorites = new HashSet<>();
        Set<String> completed = new HashSet<>();
        Map<String, Waypoint> waypoints = new LinkedHashMap<>();
        String active;
        int waypointRevision;
        transient Waypoint temporary;
        transient Set<String> readyHandIns = Set.of();
        transient Set<String> confirmedHandIns = new HashSet<>();
        private transient List<Waypoint> waypointSnapshot;

        List<Waypoint> waypointSnapshot() {
            if (waypointSnapshot == null) {
                if (temporary == null) {
                    waypointSnapshot = List.copyOf(waypoints.values());
                } else {
                    List<Waypoint> pins = new ArrayList<>(waypoints.values());
                    pins.add(temporary);
                    waypointSnapshot = List.copyOf(pins);
                }
            }
            return waypointSnapshot;
        }

        void invalidateWaypoints() {
            waypointSnapshot = null;
        }
    }

    private final Path file;
    private final Preferences data;
    private final Map<String, LayerPreferences> dungeonLayers = new HashMap<>();
    private final ExecutorService disk = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("DungeonRealms map preferences").factory());
    private final Object writeLock = new Object();
    private String queuedSnapshot;
    private boolean writerRunning;
    private long layoutRevision;
    private long lastChange;
    private boolean dirty;

    MapState(Path file) {
        this.file = file;
        data = read(file);
    }

    private static Preferences read(Path file) {
        if (!Files.isRegularFile(file)) {
            return new Preferences();
        }
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Preferences preferences = STATE_READER.fromJson(reader, Preferences.class);
            if (preferences == null) {
                return new Preferences();
            }
            if (!HUD_POSITIONS.contains(Objects.toString(preferences.hudPosition, ""))) {
                preferences.hudPosition = "top_right";
            }
            if (preferences.hudSize == null) {
                preferences.hudSize = HudSize.STANDARD;
            }
            preferences.minimapZoom = clampZoom(preferences.minimapZoom);
            preferences.routeColor &= 0xffffff;
            preferences.routeOpacity = Math.clamp(preferences.routeOpacity, 10, 100);
            preferences.routeWidth = Math.clamp(preferences.routeWidth, 1, 6);
            if (preferences.layers == null) {
                preferences.layers = new HashMap<>();
            }
            preferences.layers.values().removeIf(layer -> layer == null || layer.visibility == null
                    || layer.favorites == null || layer.completed == null || layer.waypoints == null);
            preferences.layers.values().forEach(layer -> layer.waypoints.entrySet().removeIf(entry ->
                    entry.getValue() == null || isTemporary(entry.getKey()) || isTemporary(entry.getValue().id())));
            return preferences;
        } catch (IOException | RuntimeException ex) {
            LOGGER.warn("Could not load map preferences from {}", file, ex);
            return new Preferences();
        }
    }

    private static double clampZoom(double zoom) {
        return Double.isFinite(zoom) ? Math.clamp(zoom, 0.2, 3.0) : 0.75;
    }

    private LayerPreferences findPreferences(MapPack.Layer layer) {
        return layerPreferences(layer).get(layer.preferenceKey());
    }

    private LayerPreferences editPreferences(MapPack.Layer layer) {
        return layerPreferences(layer).computeIfAbsent(layer.preferenceKey(), key -> new LayerPreferences());
    }

    private Map<String, LayerPreferences> layerPreferences(MapPack.Layer layer) {
        return layer.isDungeonInstance() ? dungeonLayers : data.layers;
    }

    void discardDungeon(MapPack.Layer layer) {
        if (dungeonLayers.remove(layer.preferenceKey()) != null) {
            layoutRevision++;
        }
    }

    long layoutRevision() {
        return layoutRevision;
    }

    boolean visible(MapPack.Layer layer, String category) {
        return visible(layer, category, false);
    }

    boolean visible(MapPack.Layer layer, String category, boolean minimap) {
        LayerPreferences saved = findPreferences(layer);
        if (saved != null) {
            Boolean override = saved.visibility.get(category);
            if (override != null) {
                return override;
            }
        }
        MapPack.Category definition = layer.category(category);
        return definition == null || definition.defaultEnabled() || (!minimap && layer.isPublicTerritoryCategory(category));
    }

    void setVisible(MapPack.Layer layer, String category, boolean visible) {
        if (visible(layer, category) != visible) {
            editPreferences(layer).visibility.put(category, visible);
            markChanged();
        }
    }

    boolean favorite(MapPack.Layer layer, String id) {
        LayerPreferences saved = findPreferences(layer);
        return saved != null && saved.favorites.contains(id);
    }

    void toggleFavorite(MapPack.Layer layer, String id) {
        toggle(editPreferences(layer).favorites, id);
        markChanged();
    }

    boolean completed(MapPack.Layer layer, String id) {
        LayerPreferences saved = findPreferences(layer);
        return saved != null && (saved.completed.contains(id) || saved.confirmedHandIns.contains(id));
    }

    void toggleCompleted(MapPack.Layer layer, String id) {
        toggle(editPreferences(layer).completed, id);
        markChanged();
    }

    boolean handInReady(MapPack.Layer layer, String id) {
        LayerPreferences saved = findPreferences(layer);
        return saved != null && saved.readyHandIns.contains(id) && !completed(layer, id);
    }

    void setReadyHandIns(MapPack.Layer layer, Set<String> ready) {
        LayerPreferences saved = ready.isEmpty() ? findPreferences(layer) : editPreferences(layer);
        if (saved != null && !saved.readyHandIns.equals(ready)) {
            saved.readyHandIns = Set.copyOf(ready);
            layoutRevision++;
        }
    }

    boolean handInConfirmed(MapPack.Layer layer, String id) {
        LayerPreferences saved = findPreferences(layer);
        return saved != null && saved.confirmedHandIns.contains(id);
    }

    void confirmHandIn(MapPack.Layer layer, String id) {
        if (editPreferences(layer).confirmedHandIns.add(id)) {
            layoutRevision++;
        }
    }

    private static void toggle(Set<String> values, String id) {
        if (!values.add(id)) {
            values.remove(id);
        }
    }

    List<Waypoint> waypoints(MapPack.Layer layer) {
        LayerPreferences saved = findPreferences(layer);
        return saved == null ? List.of() : saved.waypointSnapshot();
    }

    Waypoint activeWaypoint(MapPack.Layer layer) {
        LayerPreferences saved = findPreferences(layer);
        if (saved == null) {
            return null;
        }
        return saved.temporary == null ? saved.waypoints.get(saved.active) : saved.temporary;
    }

    Waypoint savedWaypoint(MapPack.Layer layer, String id) {
        LayerPreferences saved = findPreferences(layer);
        return saved == null ? null : saved.waypoints.get(id);
    }

    static String featureWaypointId(String featureId) {
        return WAYPOINT_PREFIX + featureId;
    }

    static String waypointFeatureId(Waypoint waypoint) {
        return waypoint.id().startsWith(WAYPOINT_PREFIX) ? waypoint.id().substring(WAYPOINT_PREFIX.length()) : null;
    }

    static boolean isTemporary(String id) {
        return id != null && id.startsWith(TEMPORARY_PREFIX);
    }

    static boolean isDeathWaypoint(String id) {
        return DEATH_WAYPOINT_ID.equals(id);
    }

    boolean putDeathWaypoint(MapPack.Layer layer, double x, int y, double z) {
        LayerPreferences saved = editPreferences(layer);
        Waypoint waypoint = new Waypoint(DEATH_WAYPOINT_ID, "Last death", x, y, z, "death", 0xfff28983);
        if (waypoint.equals(saved.waypoints.get(DEATH_WAYPOINT_ID))) {
            return false;
        }
        saved.waypoints.remove(DEATH_WAYPOINT_ID);
        saved.waypoints.put(DEATH_WAYPOINT_ID, waypoint);
        saved.invalidateWaypoints();
        markChanged();
        return true;
    }

    Waypoint setTemporaryWaypoint(MapPack.Layer layer, double x, Integer y, double z) {
        LayerPreferences saved = editPreferences(layer);
        Waypoint waypoint = new Waypoint(TEMPORARY_PREFIX + UUID.randomUUID(), "Temporary waypoint",
                x, y, z, "waypoint", 0xff69ded3);
        saved.temporary = waypoint;
        saved.invalidateWaypoints();
        layoutRevision++;
        return waypoint;
    }

    void clearTemporaryWaypoints() {
        data.layers.values().forEach(this::clearTemporary);
    }

    private boolean clearTemporary(LayerPreferences saved) {
        if (saved.temporary == null) {
            return false;
        }
        saved.temporary = null;
        saved.invalidateWaypoints();
        layoutRevision++;
        return true;
    }

    void putWaypoint(MapPack.Layer layer, Waypoint waypoint, boolean append) {
        if (isTemporary(waypoint.id())) {
            return;
        }
        LayerPreferences saved = editPreferences(layer);
        clearTemporary(saved);
        boolean changed = false;
        if (!append && waypoint.id().startsWith(WAYPOINT_PREFIX)) {
            changed = saved.waypoints.keySet().removeIf(id ->
                    id.startsWith(WAYPOINT_PREFIX) && !id.equals(waypoint.id()));
        }
        if (!waypoint.equals(saved.waypoints.get(waypoint.id()))) {
            saved.waypoints.put(waypoint.id(), waypoint);
            changed = true;
        }
        if (changed) {
            saved.invalidateWaypoints();
        }
        if (changed || !Objects.equals(saved.active, waypoint.id())) {
            saved.active = waypoint.id();
            markChanged();
        }
    }

    void updateWaypoint(MapPack.Layer layer, Waypoint waypoint) {
        LayerPreferences saved = findPreferences(layer);
        if (saved != null) {
            Waypoint previous = saved.waypoints.get(waypoint.id());
            if (previous != null && !previous.equals(waypoint)) {
                saved.waypoints.put(waypoint.id(), waypoint);
                saved.invalidateWaypoints();
                markChanged();
            }
        }
    }

    void migrateAvalonWaypoints(List<MapPack> packs) {
        for (MapPack pack : packs) {
            if (MapPack.BUNDLED_ID.equals(pack.id())) {
                migrateAvalonWaypoints(pack.map("avalon"));
                return;
            }
        }
    }

    void migrateMainlandWaypoints(List<MapPack> packs) {
        for (MapPack pack : packs) {
            if (MapPack.BUNDLED_ID.equals(pack.id())) {
                migrateMainlandWaypoints(pack.map("mainland"));
                return;
            }
        }
    }

    private void migrateMainlandWaypoints(MapPack.Layer mainland) {
        LayerPreferences saved = mainland == null ? null : findPreferences(mainland);
        if (saved == null) {
            return;
        }

        boolean changed = false;
        for (var location : LEGACY_MAINLAND_POSITIONS.entrySet()) {
            String featureId = location.getKey();
            String waypointId = featureWaypointId(featureId);
            Waypoint old = saved.waypoints.get(waypointId);
            MapPack.Point target = mainland.point(featureId);
            // Only the old generated coordinates are replaced. The editor retains the POI ID for custom positions.
            if (location.getValue().matches(old) && waypointId.equals(old.id()) && target != null) {
                changed |= relocateWaypoint(saved, waypointId, target);
            }
        }

        if (changed) {
            saved.invalidateWaypoints();
            markChanged();
        }
    }

    private void migrateAvalonWaypoints(MapPack.Layer avalon) {
        if (avalon == null) {
            return;
        }
        LayerPreferences saved = findPreferences(avalon);
        MapPack.Point impa = avalon.point(IMPA);
        if (saved == null || impa == null || saved.waypointRevision >= AVALON_WAYPOINT_REVISION) {
            return;
        }

        String impaPin = featureWaypointId(IMPA);
        String thronePin = featureWaypointId(THRONE);
        if (!saved.waypoints.containsKey(impaPin) && !saved.waypoints.containsKey(thronePin)) {
            return;
        }

        // Recover generated pins by stable ID without storing retired map positions.
        MapPack.Point throne = avalon.point(THRONE);
        relocateWaypoint(saved, impaPin, impa);
        relocateWaypoint(saved, thronePin, throne == null ? impa : throne);
        saved.waypointRevision = AVALON_WAYPOINT_REVISION;
        saved.invalidateWaypoints();
        markChanged();
    }

    private static boolean relocateWaypoint(LayerPreferences saved, String id, MapPack.Point target) {
        Waypoint old = saved.waypoints.get(id);
        if (old == null) {
            return false;
        }
        Integer y = target.y() == null ? null : (int) Math.floor(target.y());
        if (old.x() == target.x() && Objects.equals(old.y(), y) && old.z() == target.z()) {
            return false;
        }
        saved.waypoints.put(id, new Waypoint(id, old.name(), target.x(), y, target.z(), old.icon(), old.color()));
        return true;
    }

    void selectWaypoint(MapPack.Layer layer, String id) {
        LayerPreferences saved = findPreferences(layer);
        if (saved == null || !saved.waypoints.containsKey(id)) {
            return;
        }
        clearTemporary(saved);
        if (!Objects.equals(saved.active, id)) {
            saved.active = id;
            markChanged();
        }
    }

    void removeWaypoint(MapPack.Layer layer, String id) {
        LayerPreferences saved = findPreferences(layer);
        if (saved == null) {
            return;
        }
        if (saved.temporary != null && saved.temporary.id().equals(id)) {
            clearTemporary(saved);
        } else if (saved.waypoints.remove(id) != null) {
            if (Objects.equals(id, saved.active)) {
                saved.active = null;
            }
            saved.invalidateWaypoints();
            markChanged();
        }
    }

    void clearActive(MapPack.Layer layer) {
        LayerPreferences saved = findPreferences(layer);
        if (saved != null && !clearTemporary(saved) && saved.active != null) {
            saved.active = null;
            markChanged();
        }
    }

    boolean routeVisible() {
        return data.routeVisible;
    }

    void setRouteVisible(boolean value) {
        if (data.routeVisible != value) {
            data.routeVisible = value;
            markChanged();
        }
    }

    int routeColor() {
        return data.routeColor;
    }

    void setRouteColor(int rgb) {
        int value = rgb & 0xffffff;
        if (data.routeColor != value) {
            data.routeColor = value;
            markChanged();
        }
    }

    int routeOpacity() {
        return data.routeOpacity;
    }

    void setRouteOpacity(int percent) {
        int value = Math.clamp(percent, 10, 100);
        if (data.routeOpacity != value) {
            data.routeOpacity = value;
            markChanged();
        }
    }

    int routeWidth() {
        return data.routeWidth;
    }

    void setRouteWidth(int pixels) {
        int value = Math.clamp(pixels, 1, 6);
        if (data.routeWidth != value) {
            data.routeWidth = value;
            markChanged();
        }
    }

    boolean minimap() {
        return data.minimap;
    }

    void setMinimap(boolean value) {
        if (data.minimap != value) {
            data.minimap = value;
            markChanged();
        }
    }

    boolean rotate() {
        return data.rotate;
    }

    void setRotate(boolean value) {
        if (data.rotate != value) {
            data.rotate = value;
            markChanged();
        }
    }

    boolean showBeacon() {
        return data.showBeacon;
    }

    void setShowBeacon(boolean value) {
        if (data.showBeacon != value) {
            data.showBeacon = value;
            markChanged();
        }
    }

    boolean labels() {
        return data.labels;
    }

    void setLabels(boolean value) {
        if (data.labels != value) {
            data.labels = value;
            markChanged();
        }
    }

    HudSize hudSize() {
        return data.hudSize;
    }

    void setHudSize(HudSize value) {
        if (data.hudSize != Objects.requireNonNull(value)) {
            data.hudSize = value;
            markChanged();
        }
    }

    double minimapZoom() {
        return data.minimapZoom;
    }

    void setMinimapZoom(double value) {
        double zoom = clampZoom(value);
        if (data.minimapZoom != zoom) {
            data.minimapZoom = zoom;
            markChanged();
        }
    }

    String hudPosition() {
        return data.hudPosition;
    }

    void setHudPosition(String value) {
        if (value != null && !value.equals(data.hudPosition) && HUD_POSITIONS.contains(value)) {
            data.hudPosition = value;
            markChanged();
        }
    }

    private void markChanged() {
        dirty = true;
        lastChange = System.nanoTime();
        layoutRevision++;
    }

    void flushPending() {
        if (dirty && System.nanoTime() - lastChange >= SAVE_DELAY_NANOS) {
            queueSnapshot();
        }
    }

    private void queueSnapshot() {
        if (!dirty || disk.isShutdown()) {
            return;
        }
        String snapshot = GSON.toJson(data);
        dirty = false;
        synchronized (writeLock) {
            queuedSnapshot = snapshot;
            if (!writerRunning) {
                writerRunning = true;
                disk.execute(this::writeSnapshots);
            }
        }
    }

    private void writeSnapshots() {
        while (true) {
            String next;
            synchronized (writeLock) {
                next = queuedSnapshot;
                queuedSnapshot = null;
                if (next == null) {
                    writerRunning = false;
                    return;
                }
            }
            write(next);
        }
    }

    private void write(String snapshot) {
        try {
            Files.createDirectories(file.getParent());
            Path temporary = Files.createTempFile(file.getParent(), "map-state-", ".tmp");
            try {
                Files.writeString(temporary, snapshot, StandardCharsets.UTF_8);
                try {
                    Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException ex) {
            LOGGER.warn("Could not save map preferences to {}", file, ex);
        }
    }

    @Override
    public void close() {
        queueSnapshot();
        disk.shutdown();
        try {
            disk.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
