package net.dungeonrealms.map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.dungeonrealms.map.mixin.BossHealthOverlayAccessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** Coordinates a map session, including preview selection and live world matching. */
final class MapController implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(MapController.class);
    private static final double COVERAGE_MARGIN = 96.0;
    private static final int DUNGEON_VIEW_RADIUS = 384;
    private static final int RECENT_DUNGEON_NAMES = 32;
    private static final String DUNGEON_TITLE = "Dungeon";
    private static final Pattern DUNGEON_WORLD = Pattern.compile("dungeon_[0-9]{1,19}_[0-9]{1,4}");

    record PlayerPosition(double x, double y, double z, float yaw) {}

    private record WorldContext(String address, String save, ResourceKey<Level> dimension, boolean lobby) {
        boolean matches(String nextAddress, String nextSave, ResourceKey<Level> nextDimension, boolean nextLobby) {
            return lobby == nextLobby && dimension.equals(nextDimension)
                    && Objects.equals(address, nextAddress) && Objects.equals(save, nextSave);
        }
    }

    private record LiveCandidate(MapPack pack, List<MapPack.Layer> layers) {}

    private record DungeonSession(ClientLevel world, String instance, MapPack.Bounds fallbackBounds,
                                  String name, MapPack catalogue, MapPack pack) {
        MapPack.Layer layer() {
            return pack.maps().getFirst();
        }
    }

    private final Path packsDirectory;
    private final MapState state;
    private final DungeonObjectives dungeonObjectives;
    private final MapRenderer renderer = new MapRenderer();
    private final WorldRoute routing = new WorldRoute();
    private final AtlasDeathWaypoint deathWaypoint = new AtlasDeathWaypoint();
    private final Map<String, String> highlightedRoutes = new HashMap<>();
    private final Map<String, AtlasViewport.Camera> atlasCameras = new HashMap<>();
    private final Map<String, String> dungeonNames = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<UUID, Component> previousDungeonBars = new HashMap<>();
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
    private DungeonSession dungeon;
    private Map<UUID, Component> staleDungeonBars = Map.of();
    private long nextDungeonId;
    private boolean followLive = true;
    private boolean manualDungeonFloor;
    private boolean loading;
    private boolean closed;
    private String status;
    private long statusUntil;

    MapController(Path configDirectory) {
        packsDirectory = configDirectory.resolve("packs");
        state = new MapState(configDirectory.resolve("state.json"));
        dungeonObjectives = new DungeonObjectives(state);
    }

    List<MapPack> packs() {
        if (dungeon == null) {
            return packs;
        }
        List<MapPack> available = new ArrayList<>(packs);
        available.add(dungeon.pack());
        return available;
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

    DungeonObjectives dungeonObjectives() {
        return dungeonObjectives;
    }

    MapPack.Layer setSharedWaypoint(AtlasSearch.Coordinates coordinates) {
        if (liveLayer == null) {
            return null;
        }
        MapPack.Layer target = livePack.layerAt(liveLayer, coordinates.x(), coordinates.z());
        state.setTemporaryWaypoint(target, coordinates.x(), coordinates.y(), coordinates.z());
        return target;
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
        MapPack candidate = availablePack(id);
        if (candidate != null) {
            followLive = false;
            if (candidate != pack) {
                pack = candidate;
                layer = candidate == livePack && dungeon != null ? liveLayer : candidate.maps().getFirst();
                manualDungeonFloor = false;
            }
        }
    }

    private MapPack availablePack(String id) {
        if (MapPack.DUNGEON_ID.equals(id)) {
            return dungeon == null ? null : dungeon.pack();
        }
        return id == null ? null : packsById.get(id);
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

    void selectDungeonView(String layerId) {
        MapPack.Layer selected = pack == null ? null : pack.map(layerId);
        if (selected != null && selected.dungeonView() != null && layer != null && layer.dungeonView() != null
                && selected.dungeonView().id().equals(layer.dungeonView().id())) {
            selectLayer(layerId);
            manualDungeonFloor = pack == livePack;
        }
    }

    void followDungeonFloor() {
        if (dungeon != null && pack == livePack) {
            manualDungeonFloor = false;
            layer = liveLayer;
        }
    }

    boolean followingDungeonFloor() {
        return dungeon != null && pack == livePack && !manualDungeonFloor;
    }

    AtlasViewport.Camera atlasCamera(MapPack.Layer mapLayer) {
        return atlasCameras.get(mapLayer.preferenceKey());
    }

    void setAtlasCamera(MapPack.Layer mapLayer, AtlasViewport.Camera camera) {
        if (!mapLayer.isDungeonInstance()
                || dungeon != null && dungeon.layer().preferenceKey().equals(mapLayer.preferenceKey())) {
            atlasCameras.put(mapLayer.preferenceKey(), camera);
        }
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
            manualDungeonFloor = false;
            pack = livePack;
            layer = liveLayer;
        }
    }

    void suspendLiveMapFollow() {
        followLive = false;
    }

    PlayerPosition player() {
        var player = Minecraft.getInstance().player;
        if (player == null || liveLayer == null) {
            return null;
        }
        return new PlayerPosition(player.getX(), player.getY(), player.getZ(), player.getYRot());
    }

    List<Vec3> worldNavigationPath() {
        WorldRoute.Result route = matchingNavigation(liveLayer);
        return route == null ? List.of() : route.points();
    }

    WorldRoute.Status navigationStatus(MapPack.Layer mapLayer) {
        if (mapLayer == null || mapLayer != liveLayer || !state.routeVisible() || state.activeWaypoint(mapLayer) == null) {
            return WorldRoute.Status.INACTIVE;
        }
        WorldRoute.Result route = matchingNavigation(mapLayer);
        return route == null ? WorldRoute.Status.PENDING : route.status();
    }

    private WorldRoute.Result matchingNavigation(MapPack.Layer mapLayer) {
        if (mapLayer == null || mapLayer != liveLayer || !state.routeVisible()) {
            return null;
        }
        WorldRoute.Result result = routing.result();
        return result.level() == Minecraft.getInstance().level && result.waypoint() != null
                && result.waypoint().equals(state.activeWaypoint(mapLayer)) ? result : null;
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
        state.migrateMainlandWaypoints(loaded);
        pack = Objects.requireNonNullElse(availablePack(previousPack), packs.getFirst());
        layer = pack.map(previousLayer);
        if (layer == null) {
            layer = pack.maps().getFirst();
        }
        renderer.installPackIndexes(indexes);
        routing.clear();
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
        if (dungeon != null) {
            available.put(dungeon.layer().preferenceKey(), dungeon.layer());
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
        deathWaypoint.tick(client, this);
        updateNavigation(client);
    }

    void onDisconnect() {
        deathWaypoint.reset();
        routing.clear();
        leaveDungeon();
        dungeonNames.clear();
        previousDungeonBars.clear();
        staleDungeonBars = Map.of();
        state.clearTemporaryWaypoints();
    }

    void observeDungeonName(Minecraft client, String name) {
        if (name != null && client.level != null && isDungeonWorld(client.level.dimension())) {
            ServerData server = client.getCurrentServer();
            IntegratedServer singleplayer = client.getSingleplayerServer();
            String save = singleplayer == null ? null : singleplayer.getWorldData().getLevelName();
            if (supportsDungeonWorld(server == null ? null : server.ip, save)) {
                rememberDungeonName(client.level.dimension().identifier().toString(), name);
            }
        }
    }

    void onDeathAnnouncement(Minecraft client, String text) {
        if (client.getCurrentServer() != null && client.getSingleplayerServer() == null
                && liveLayer != null && MapPack.BUNDLED_ID.equals(liveLayer.packId())) {
            // The server announces genuine losses before putting the player in ghost mode.
            deathWaypoint.observeAnnouncement(client, text);
        }
    }

    boolean recordDeathLocation(ResourceKey<Level> dimension, double x, int y, double z) {
        if (worldContext == null) {
            return false;
        }
        if (isDungeonWorld(dimension) && supportsDungeonWorld(worldContext.address(), worldContext.save())) {
            if (dungeon == null || !dimension.equals(dungeon.world().dimension())) {
                return false;
            }
            state.putDeathWaypoint(dungeon.layer(), x, y, z);
            showStatus("Death waypoint saved", System.currentTimeMillis() + 5000);
            return true;
        }
        List<LiveCandidate> candidates = dimension.equals(worldContext.dimension()) ? liveCandidates
                : matchWorld(new WorldContext(worldContext.address(), worldContext.save(), dimension,
                        worldContext.lobby()));
        for (LiveCandidate candidate : candidates) {
            MapPack.Layer destination = nearestLayer(candidate.layers(), x, z);
            if (destination != null) {
                state.putDeathWaypoint(destination, x, y, z);
                showStatus("Death waypoint saved", System.currentTimeMillis() + 5000);
                return true;
            }
        }
        return false;
    }

    private void updateNavigation(Minecraft client) {
        if (liveLayer != null && client.level != null && client.player != null && state.routeVisible()) {
            MapState.Waypoint target = state.activeWaypoint(liveLayer);
            if (target != null) {
                routing.update(client.level, client.player, target);
                return;
            }
        }
        routing.clear();
    }

    private void updateWorld(Minecraft client) {
        if (client.level == null || client.player == null) {
            if (worldContext != null) {
                state.clearTemporaryWaypoints();
            }
            leaveDungeon();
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
        if (!lobby && isDungeonWorld(dimension) && supportsDungeonWorld(address, save)) {
            if (worldContext == null || !worldContext.matches(address, save, dimension, false)) {
                worldContext = new WorldContext(address, save, dimension, false);
                liveCandidates = List.of();
            }
            updateDungeon(client);
            return;
        }
        leaveDungeon();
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

    private static boolean isDungeonWorld(ResourceKey<Level> dimension) {
        var key = dimension.identifier();
        return "minecraft".equals(key.getNamespace()) && DUNGEON_WORLD.matcher(key.getPath()).matches();
    }

    private boolean supportsDungeonWorld(String address, String save) {
        MapPack bundled = packsById.get(MapPack.BUNDLED_ID);
        return bundled != null && bundled.supportsLocation(MapPack.Host.tryParse(address), MapPack.normalizeSaveName(save));
    }

    private void rememberDungeonName(String world, String name) {
        dungeonNames.put(world, name);
        if (dungeonNames.size() > RECENT_DUNGEON_NAMES) {
            dungeonNames.remove(dungeonNames.keySet().iterator().next());
        }
    }

    private void updateDungeon(Minecraft client) {
        ClientLevel world = client.level;
        String dimension = world.dimension().identifier().toString();
        if (dungeon == null || dungeon.world() != world) {
            leaveDungeon();
            staleDungeonBars = Map.copyOf(previousDungeonBars);
            int x = client.player.getBlockX();
            int z = client.player.getBlockZ();
            MapPack.Bounds bounds = new MapPack.Bounds(x - DUNGEON_VIEW_RADIUS, z - DUNGEON_VIEW_RADIUS,
                    x + DUNGEON_VIEW_RADIUS, z + DUNGEON_VIEW_RADIUS);
            String name = dungeonNames.getOrDefault(dimension, DUNGEON_TITLE);
            dungeon = openDungeon(world, "instance-" + nextDungeonId++, bounds, name,
                    packsById.get(MapPack.DUNGEON_ATLAS_ID));
            followLive = true;
        }

        String name = dungeonNames.get(dimension);
        if (name == null) {
            name = DungeonNames.fromBossBars(client, staleDungeonBars);
            if (name != null) {
                rememberDungeonName(dimension, name);
            }
        }
        MapPack prior = dungeon.pack();
        name = name == null ? DUNGEON_TITLE : name;
        MapPack catalogue = packsById.get(MapPack.DUNGEON_ATLAS_ID);
        if (!name.equals(dungeon.name()) || catalogue != dungeon.catalogue()) {
            renderer.forgetDungeonLayers(prior.maps());
            dungeon = openDungeon(world, dungeon.instance(), dungeon.fallbackBounds(), name, catalogue);
        }
        livePack = dungeon.pack();
        liveLayer = livePack.dungeonFloor(client.player.getBlockY());
        if (followLive || pack == prior && !manualDungeonFloor) {
            pack = livePack;
            layer = liveLayer;
        } else if (pack == prior && pack != livePack) {
            pack = livePack;
            MapPack.Layer selected = pack.map(layer.id());
            layer = selected == null ? liveLayer : selected;
            manualDungeonFloor &= selected != null;
        }

        var overlay = (BossHealthOverlayAccessor) client.gui.hud.getBossOverlay();
        previousDungeonBars.clear();
        overlay.dungeonrealmsmap$events().forEach((id, bar) -> previousDungeonBars.put(id, bar.getName()));
        renderer.updateDungeon(liveLayer, world, client.player);
        dungeonObjectives.tick(world, client.player, livePack, liveLayer);
    }

    private static DungeonSession openDungeon(ClientLevel world, String instance, MapPack.Bounds bounds,
                                              String name, MapPack catalogue) {
        String dimension = world.dimension().identifier().toString();
        MapPack rendered = catalogue == null ? null : catalogue.forDungeon(DungeonNames.idForTitle(name), instance,
                dimension);
        MapPack local = rendered == null ? dungeonPack(instance, name, dimension, bounds) : rendered;
        return new DungeonSession(world, instance, bounds, name, catalogue, local);
    }

    private static MapPack dungeonPack(String id, String name, String dimension, MapPack.Bounds bounds) {
        MapPack.Layer layer = new MapPack.Layer(MapPack.DUNGEON_ID, id, name, dimension, Set.of(dimension), bounds,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        return new MapPack(MapPack.DUNGEON_ID, "Live dungeon", List.of(), Set.of(), List.of(layer), path -> null);
    }

    private void leaveDungeon() {
        if (dungeon == null) {
            return;
        }
        MapPack.Layer previous = dungeon.layer();
        dungeonObjectives.clear();
        state.discardDungeon(previous);
        atlasCameras.remove(previous.preferenceKey());
        highlightedRoutes.remove(previous.preferenceKey());
        renderer.forgetDungeonLayers(dungeon.pack().maps());
        routing.clear();
        dungeon = null;
        livePack = null;
        liveLayer = null;
        if (pack != null && MapPack.DUNGEON_ID.equals(pack.id())) {
            pack = packsById.get(MapPack.BUNDLED_ID);
            layer = pack == null ? null : pack.maps().getFirst();
        }
        followLive = true;
        manualDungeonFloor = false;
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
        routing.clear();
        state.close();
    }
}
