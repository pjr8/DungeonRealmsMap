package net.dungeonrealms.map;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Maps exposed floors in the current dungeon from chunks already present on the client. */
final class DungeonTerrain {
    private static final int TILE_SIDE = 16;
    private static final int SAMPLE_RADIUS = 2;
    private static final int TILES_PER_TICK = 2;
    private static final int MAX_FLOORS = 4;
    private static final int MAX_TILES_PER_FLOOR = 128;
    private static final int FLOOR_TOLERANCE = 2;
    private static final int[] FLOOR_OFFSETS = {0, -1, 1, -2, 2};
    private static final List<ChunkPos> SAMPLE_ORDER = sampleOrder();

    private final LinkedHashMap<Integer, Floor> floors = new LinkedHashMap<>(8, 0.75f, true);
    private final int[] sampled = new int[TILE_SIDE * TILE_SIDE];
    private final BlockPos.MutableBlockPos block = new BlockPos.MutableBlockPos();
    private ClientLevel level;
    private String layerKey;
    private Floor floor;
    private int observedY;
    private int stableTicks;
    private long centerChunk;
    private int nextSample;
    private long nextTexture;

    private record Floor(int y, LinkedHashMap<Long, Tile> tiles) {}

    private record Tile(MapPack.Bounds bounds, Identifier id, DynamicTexture texture, int[] pixels) {}

    void update(String key, ClientLevel nextLevel, LocalPlayer player) {
        if (level != nextLevel || !Objects.equals(layerKey, key)) {
            clear();
            level = nextLevel;
            layerKey = key;
        }
        int feetY = player.blockPosition().getY();
        if (observedY != feetY) {
            observedY = feetY;
            stableTicks = 0;
        } else if (stableTicks < 6) {
            stableTicks++;
        }
        if (floor == null || Math.abs(floor.y() - feetY) > FLOOR_TOLERANCE
                && (player.onGround() || stableTicks == 6)) {
            selectFloor(feetY);
        }

        ChunkPos playerChunk = player.chunkPosition();
        if (centerChunk != playerChunk.pack()) {
            centerChunk = playerChunk.pack();
            nextSample = 0;
        }
        for (int i = 0; i < TILES_PER_TICK; i++) {
            ChunkPos offset = SAMPLE_ORDER.get(nextSample);
            nextSample = (nextSample + 1) % SAMPLE_ORDER.size();
            int chunkX = playerChunk.x() + offset.x();
            int chunkZ = playerChunk.z() + offset.z();
            LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
            if (chunk != null) {
                capture(chunk, chunkX, chunkZ);
            }
        }
    }

    private void selectFloor(int y) {
        int best = y;
        int distance = FLOOR_TOLERANCE + 1;
        for (int candidate : floors.keySet()) {
            int difference = Math.abs(candidate - y);
            if (difference < distance) {
                best = candidate;
                distance = difference;
            }
        }
        floor = floors.computeIfAbsent(best, height -> new Floor(height, new LinkedHashMap<>(128, 0.75f, true)));
        if (floors.size() > MAX_FLOORS) {
            release(floors.pollFirstEntry().getValue());
        }
        nextSample = 0;
    }

    private void capture(LevelChunk chunk, int chunkX, int chunkZ) {
        int minX = chunkX * TILE_SIDE;
        int minZ = chunkZ * TILE_SIDE;
        int colored = 0;
        for (int z = 0; z < TILE_SIDE; z++) {
            for (int x = 0; x < TILE_SIDE; x++) {
                int color = floorColor(chunk, minX + x, minZ + z);
                sampled[z * TILE_SIDE + x] = color;
                colored |= color;
            }
        }

        long position = ChunkPos.pack(chunkX, chunkZ);
        Tile existing = floor.tiles().get(position);
        if (colored == 0) {
            if (existing != null) {
                floor.tiles().remove(position);
                textures().release(existing.id());
            }
        } else if (existing == null) {
            putTile(position, minX, minZ);
        } else if (!Arrays.equals(sampled, existing.pixels())) {
            System.arraycopy(sampled, 0, existing.pixels(), 0, sampled.length);
            writePixels(existing.texture().getPixels());
            existing.texture().upload();
        }
    }

    private int floorColor(LevelChunk chunk, int x, int z) {
        for (int offset : FLOOR_OFFSETS) {
            int y = floor.y() - 1 + offset;
            if (y < level.getMinY() || y + 2 > level.getMaxY()) {
                continue;
            }
            BlockState surface = chunk.getBlockState(block.set(x, y, z));
            if (surface.isAir()) {
                continue;
            }
            MapColor color = surface.getMapColor(level, block);
            if (color == MapColor.NONE) {
                continue;
            }
            VoxelShape shape = surface.getCollisionShape(level, block);
            boolean liquid = shape.isEmpty() && !surface.getFluidState().isEmpty();
            if (!liquid && (shape.isEmpty() || shape.max(Direction.Axis.Y, 0.5, 0.5) <= 0
                    || shape.max(Direction.Axis.Y) > 1)) {
                continue;
            }
            if (openAt(chunk, x, y + 1, z) && openAt(chunk, x, y + 2, z)) {
                MapColor.Brightness brightness = offset == 0 ? MapColor.Brightness.NORMAL
                        : offset < 0 ? MapColor.Brightness.LOW : MapColor.Brightness.HIGH;
                return color.calculateARGBColor(brightness);
            }
        }
        return 0;
    }

    private boolean openAt(LevelChunk chunk, int x, int y, int z) {
        BlockState state = chunk.getBlockState(block.set(x, y, z));
        return state.isAir() || state.getCollisionShape(level, block).isEmpty();
    }

    private void putTile(long position, int minX, int minZ) {
        Identifier id = Identifier.fromNamespaceAndPath(DungeonRealmsMapClient.ID,
                "runtime/dungeon/" + nextTexture++);
        NativeImage image = new NativeImage(TILE_SIDE, TILE_SIDE, false);
        writePixels(image);
        DynamicTexture texture = new DynamicTexture(id::toString, image);
        TextureManager textures = textures();
        textures.register(id, texture);
        floor.tiles().put(position, new Tile(new MapPack.Bounds(minX, minZ, minX + TILE_SIDE, minZ + TILE_SIDE),
                id, texture, sampled.clone()));
        if (floor.tiles().size() > MAX_TILES_PER_FLOOR) {
            textures.release(floor.tiles().pollFirstEntry().getValue().id());
        }
    }

    private void writePixels(NativeImage image) {
        for (int z = 0; z < TILE_SIDE; z++) {
            for (int x = 0; x < TILE_SIDE; x++) {
                image.setPixel(x, z, sampled[z * TILE_SIDE + x]);
            }
        }
    }

    void draw(GuiGraphicsExtractor graphics, MapPack.Bounds visible) {
        if (floor == null) {
            return;
        }
        for (Tile tile : floor.tiles().values()) {
            MapPack.Bounds bounds = tile.bounds();
            if (bounds.intersects(visible.minX(), visible.minZ(), visible.maxX(), visible.maxZ())) {
                graphics.blit(tile.id(), bounds.minX(), bounds.minZ(), bounds.maxX(), bounds.maxZ(), 0, 1, 0, 1);
            }
        }
    }

    MapPack.Bounds exploredBounds() {
        if (floor == null || floor.tiles().isEmpty()) {
            return null;
        }
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (Tile tile : floor.tiles().values()) {
            MapPack.Bounds bounds = tile.bounds();
            minX = Math.min(minX, bounds.minX());
            minZ = Math.min(minZ, bounds.minZ());
            maxX = Math.max(maxX, bounds.maxX());
            maxZ = Math.max(maxZ, bounds.maxZ());
        }
        return new MapPack.Bounds(minX, minZ, maxX, maxZ);
    }

    void clear() {
        for (Floor cached : floors.values()) {
            release(cached);
        }
        floors.clear();
        floor = null;
        level = null;
        layerKey = null;
        stableTicks = 0;
    }

    private static void release(Floor floor) {
        TextureManager manager = textures();
        for (Tile tile : floor.tiles().values()) {
            manager.release(tile.id());
        }
    }

    private static TextureManager textures() {
        return Minecraft.getInstance().getTextureManager();
    }

    private static List<ChunkPos> sampleOrder() {
        List<ChunkPos> offsets = new ArrayList<>();
        for (int z = -SAMPLE_RADIUS; z <= SAMPLE_RADIUS; z++) {
            for (int x = -SAMPLE_RADIUS; x <= SAMPLE_RADIUS; x++) {
                offsets.add(new ChunkPos(x, z));
            }
        }
        offsets.sort(Comparator.comparingInt(chunk -> chunk.x() * chunk.x() + chunk.z() * chunk.z()));
        return List.copyOf(offsets);
    }
}
