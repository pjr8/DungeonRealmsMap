package net.dungeonrealms.map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Coordinates a map session, including preview selection and live world matching. */
final class MapController implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(MapController.class);
    private static final double COVERAGE_MARGIN = 96.0;

    record PlayerPosition(double x, double y, double z, float yaw) {}

    private record WorldContext(String address, String save, ResourceKey<Level> dimension, boolean lobby) {
        boolean matches(String nextAddress, String nextSave, ResourceKey<Level> nextDimension, boolean nextLobby) {
            return lobby == nextLobby && dimension.equals(nextDimension)
                    && Objects.equals(address, nextAddress) && Objects.equals(save, nextSave);
        }
    }

    private record LiveCandidate(MapPack pack, List<MapPack.Layer> layers) {}

    private final Path packsDirectory;
    private final MapState state;
    private final MapRenderer renderer = new MapRenderer();
    private final Map<String, String> highlightedRoutes = new HashMap<>();
    private final Map<String, AtlasViewport.Camera> atlasCameras = new HashMap<>();
    private final ExecutorService loader = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("DungeonRealms map pack loader").factory());

    private List<MapPack> packs = List.of();
    private Map<String, MapPack> packsById = Map.of();
    private WorldContext worldContext;
    private List<LiveCandidate> liveCandidates = List.of();
    private double lastPlayerX;
    private double lastPlayerZ;
    private MapPack pack;
    private MapPack.Layer layer;
    private MapPack livePack;
    private MapPack.Layer liveLayer;
    private boolean followLive = true;
    private boolean loading;
    private boolean closed;
    private String status;
    private long statusUntil;

    MapController(Path configDirectory) {
        packsDirectory = configDirectory.resolve("packs");
        state = new MapState(configDirectory.resolve("state.json"));
    }

    List<MapPack> packs() {
        return packs;
    }

    MapPack pack() {
        return pack;
    }

    MapPack.Layer layer() {
        return layer;
    }

    MapPack livePack() {
        return livePack;
    }

    MapPack.Layer liveLayer() {
        return liveLayer;
    }

    MapState state() {
        return state;
    }

    MapRenderer renderer() {
        return renderer;
    }

    String status() {
        if (status == null || System.currentTimeMillis() < statusUntil) {
            return status;
        }
        return null;
    }

    void selectPack(String id) {
        MapPack candidate = id == null ? null : packsById.get(id);
        if (candidate != null) {
            followLive = false;
            if (candidate != pack) {
                pack = candidate;
                layer = candidate.maps().getFirst();
            }
        }
    }

    void selectLayer(String id) {
        if (pack != null) {
            MapPack.Layer selected = pack.map(id);
            if (selected != null) {
                followLive = false;
                layer = selected;
            }
        }
    }

    AtlasViewport.Camera atlasCamera(MapPack.Layer mapLayer) {
        return atlasCameras.get(mapLayer.preferenceKey());
    }

    void setAtlasCamera(MapPack.Layer mapLayer, AtlasViewport.Camera camera) {
        atlasCameras.put(mapLayer.preferenceKey(), camera);
    }

    String highlightedRoute() {
        return highlightedRoute(layer);
    }

    String highlightedRoute(MapPack.Layer mapLayer) {
        return mapLayer == null ? null : highlightedRoutes.get(mapLayer.preferenceKey());
    }

    void setHighlightedRoute(String id) {
        if (layer != null) {
            if (id == null) {
                highlightedRoutes.remove(layer.preferenceKey());
            } else if (layer.route(id) != null) {
                highlightedRoutes.put(layer.preferenceKey(), id);
            }
        }
    }

    void focusLiveMap() {
        if (liveLayer != null) {
            followLive = true;
            pack = livePack;
            layer = liveLayer;
        }
    }

    PlayerPosition player() {
        var player = Minecraft.getInstance().player;
        if (player == null || liveLayer == null) {
            return null;
        }
        return new PlayerPosition(player.getX(), player.getY(), player.getZ(), player.getYRot());
    }

    void reload() {
        if (loading || closed) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        loading = true;
        showStatus("Loading map packs...", Long.MAX_VALUE);
        loader.execute(() -> {
            try {
                List<String> problems = new ArrayList<>();
                List<MapPack> loaded = MapPackLoader.load(packsDirectory, problems::add);
                var indexes = MapRenderer.preparePacks(loaded);
                for (String problem : problems) {
                    LOGGER.warn("{}", problem);
                }
                client.execute(() -> installPacks(loaded, indexes, problems));
            } catch (RuntimeException ex) {
                LOGGER.error("Could not load DungeonRealms map packs", ex);
                client.execute(() -> {
                    if (closed) {
                        return;
                    }
                    loading = false;
                    showStatus("Map packs could not load. See latest.log.", Long.MAX_VALUE);
                });
            }
        });
    }

    private void installPacks(List<MapPack> loaded, Map<MapPack.Layer, AtlasGeometry.LayerIndex> indexes,
                              List<String> problems) {
        if (closed) {
            return;
        }
        if (loaded.isEmpty()) {
            loading = false;
            showStatus("No valid map packs found. See latest.log.", Long.MAX_VALUE);
            return;
        }
        String previousPack = pack == null ? null : pack.id();
        String previousLayer = layer == null ? null : layer.id();
        packs = loaded;
        Map<String, MapPack> byId = new HashMap<>();
        for (MapPack candidate : loaded) {
            byId.put(candidate.id(), candidate);
        }
        packsById = Map.copyOf(byId);
        worldContext = null;
        state.migrateAvalonWaypoints(loaded);
        pack = previousPack == null ? packs.getFirst() : packsById.getOrDefault(previousPack, packs.getFirst());
        layer = pack.map(previousLayer);
        if (layer == null) {
            layer = pack.maps().getFirst();
        }
        renderer.installPackIndexes(indexes);
        removeStaleLayerState();
        loading = false;
        if (problems.isEmpty()) {
            showStatus("Map packs ready", System.currentTimeMillis() + 3500);
        } else {
            showStatus("Some map packs could not load. See latest.log.", System.currentTimeMillis() + 10000);
        }
        updateWorld(Minecraft.getInstance());
    }

    private void removeStaleLayerState() {
        Map<String, MapPack.Layer> available = new HashMap<>();
        for (MapPack mapPack : packs) {
            for (MapPack.Layer mapLayer : mapPack.maps()) {
                available.put(mapLayer.preferenceKey(), mapLayer);
            }
        }
        atlasCameras.keySet().retainAll(available.keySet());
        highlightedRoutes.entrySet().removeIf(entry -> {
            MapPack.Layer mapLayer = available.get(entry.getKey());
            return mapLayer == null || mapLayer.route(entry.getValue()) == null;
        });
    }

    private void showStatus(String message, long until) {
        status = message;
        statusUntil = until;
    }

    void tick(Minecraft client) {
        renderer.trimTextures();
        state.flushPending();
        updateWorld(client);
    }

    private void updateWorld(Minecraft client) {
        if (client.level == null || client.player == null) {
            worldContext = null;
            liveCandidates = List.of();
            livePack = null;
            liveLayer = null;
            return;
        }

        ServerData server = client.getCurrentServer();
        IntegratedServer singleplayer = client.getSingleplayerServer();
        String save = singleplayer == null ? null : singleplayer.getWorldData().getLevelName();
        String address = server == null ? null : server.ip;
        ResourceKey<Level> dimension = client.level.dimension();
        boolean lobby = server != null && client.level.getScoreboard().getPlayerTeam("ghost") != null;
        double x = client.player.getX();
        double z = client.player.getZ();
        if (worldContext == null || !worldContext.matches(address, save, dimension, lobby)) {
            worldContext = new WorldContext(address, save, dimension, lobby);
            liveCandidates = matchWorld(worldContext);
        } else if (x == lastPlayerX && z == lastPlayerZ) {
            return;
        }
        lastPlayerX = x;
        lastPlayerZ = z;

        livePack = null;
        liveLayer = null;
        for (LiveCandidate candidate : liveCandidates) {
            MapPack.Layer matching = nearestLayer(candidate.layers(), x, z);
            if (matching != null) {
                livePack = candidate.pack();
                liveLayer = matching;
                break;
            }
        }
        if (followLive && liveLayer != null) {
            pack = livePack;
            layer = liveLayer;
        }
    }

    private List<LiveCandidate> matchWorld(WorldContext world) {
        MapPack.Host host = MapPack.Host.tryParse(world.address());
        String save = MapPack.normalizeSaveName(world.save());
        String dimension = world.dimension().identifier().toString();
        MapPack bundled = packsById.get(MapPack.BUNDLED_ID);
        if (bundled != null && bundled.supportsLocation(host, save)) {
            // Local previews cannot replace live navigation on the bundled map's worlds.
            List<MapPack.Layer> layers = bundled.layersFor(dimension);
            return world.lobby() || layers.isEmpty() ? List.of() : List.of(new LiveCandidate(bundled, layers));
        }

        List<LiveCandidate> matching = new ArrayList<>();
        for (MapPack candidate : packs) {
            List<MapPack.Layer> layers = candidate.layersFor(dimension);
            if (!layers.isEmpty() && candidate.supportsLocation(host, save)) {
                matching.add(new LiveCandidate(candidate, layers));
            }
        }
        return List.copyOf(matching);
    }

    private static MapPack.Layer nearestLayer(List<MapPack.Layer> candidates, double x, double z) {
        MapPack.Layer best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (MapPack.Layer candidate : candidates) {
            MapPack.Bounds bounds = candidate.bounds();
            if (bounds.contains(x, z)) {
                return candidate;
            }
            double dx = x - Math.clamp(x, bounds.minX(), bounds.maxX());
            double dz = z - Math.clamp(z, bounds.minZ(), bounds.maxZ());
            double distance = dx * dx + dz * dz;
            if (distance < bestDistance) {
                best = candidate;
                bestDistance = distance;
            }
        }
        return bestDistance <= COVERAGE_MARGIN * COVERAGE_MARGIN ? best : null;
    }

    @Override
    public void close() {
        closed = true;
        loader.shutdownNow();
        renderer.close();
        state.close();
    }
}
