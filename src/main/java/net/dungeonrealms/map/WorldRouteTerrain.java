package net.dungeonrealms.map;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.List;

/** Resolves walkable foot positions using the collision shapes in chunks the client already has. */
final class WorldRouteTerrain {
    static final int FLOOR_UNITS = 16;
    static final int GRID_UNITS = 2;
    private static final double EPSILON = 1.0e-5;
    private static final int MAX_ASCENT = FLOOR_UNITS;
    private static final int MAX_DESCENT = 3 * FLOOR_UNITS;
    private static final double MIN_PLATFORM_WIDTH = 0.42;

    private static final Cell AIR = new Cell(false, List.of());
    private static final Cell BLOCKED = new Cell(true, List.of());

    private final ClientLevel level;
    private final double halfWidth;
    private final double height;
    private final int stride;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final Long2ObjectOpenHashMap<Cell> cells = new Long2ObjectOpenHashMap<>();
    private final IntArrayList floors = new IntArrayList();

    WorldRouteTerrain(ClientLevel level, double halfWidth, double height, boolean mounted) {
        this.level = level;
        this.halfWidth = halfWidth;
        this.height = height;
        this.stride = mounted ? 1 : GRID_UNITS;
    }

    int stride() {
        return stride;
    }

    record Step(int x, int floor, int z) {
        double worldX() {
            return (double) x / GRID_UNITS;
        }

        double y() {
            return (double) floor / FLOOR_UNITS;
        }

        double worldZ() {
            return (double) z / GRID_UNITS;
        }

        Vec3 point() {
            return new Vec3(worldX(), y(), worldZ());
        }
    }

    static boolean loaded(ClientLevel level, int blockX, int blockZ) {
        return level.getChunkSource().getChunk(blockX >> 4, blockZ >> 4, ChunkStatus.FULL, false) != null;
    }

    Step start(Vec3 player) {
        boolean mounted = stride == 1;
        int originX = mounted ? gridCoordinate(player.x) : gridCenter(player.x);
        int originZ = mounted ? gridCoordinate(player.z) : gridCenter(player.z);
        int top = (int) Math.floor(player.y * FLOOR_UNITS + 0.5);
        int radius = mounted ? 1 : 0;
        int closestHeight = Integer.MAX_VALUE;
        double closestHorizontal = Double.POSITIVE_INFINITY;
        Step best = null;
        // A short descent lets a normal jump keep its route without projecting the player to another story.
        for (int x = originX - radius; x <= originX + radius; x++) {
            for (int z = originZ - radius; z <= originZ + radius; z++) {
                findFloors(x, z, top - 2 * FLOOR_UNITS, top + 2);
                for (int i = 0; i < floors.size(); i++) {
                    int floor = floors.getInt(i);
                    int heightDifference = Math.abs(floor - top);
                    if (heightDifference > closestHeight) {
                        continue;
                    }
                    Step candidate = new Step(x, floor, z);
                    double dx = player.x - candidate.worldX();
                    double dz = player.z - candidate.worldZ();
                    double horizontal = dx * dx + dz * dz;
                    if ((heightDifference < closestHeight || horizontal < closestHorizontal) && spaceAt(candidate)) {
                        closestHeight = heightDifference;
                        closestHorizontal = horizontal;
                        best = candidate;
                    }
                }
            }
        }
        return best;
    }

    void neighbors(Step from, int x, int z, List<Step> steps, boolean elevationOnly) {
        if (!loaded(level, gridBlock(x), gridBlock(z))) {
            return;
        }
        boolean diagonal = x != from.x && z != from.z;
        findFloors(x, z, from.floor - MAX_DESCENT, from.floor + MAX_ASCENT);
        for (int i = 0; i < floors.size(); i++) {
            int floor = floors.getInt(i);
            if ((diagonal && floor != from.floor) || (elevationOnly && floor == from.floor)) {
                continue;
            }
            Step to = new Step(x, floor, z);
            if (canTraverse(from, to)) {
                steps.add(to);
            }
        }
    }

    /** Collects safe supporting surfaces directly under a grid point, including shared block edges. */
    private void findFloors(int x, int z, int min, int max) {
        floors.clear();
        double worldX = (double) x / GRID_UNITS;
        double worldZ = (double) z / GRID_UNITS;
        for (int blockX = gridBlock(x - 1); blockX <= gridBlock(x); blockX++) {
            for (int blockZ = gridBlock(z - 1); blockZ <= gridBlock(z); blockZ++) {
                double localX = worldX - blockX;
                double localZ = worldZ - blockZ;
                for (int y = (min >> 4) - 2; y <= (max >> 4); y++) {
                    Cell cell = cell(blockX, y, blockZ);
                    if (cell.hazard) {
                        continue;
                    }
                    for (AABB box : cell.boxes) {
                        int floor = surface(y, box);
                        if (floor >= min && floor <= max && supportsPoint(box, localX, localZ)
                                && !floors.contains(floor)) {
                            floors.add(floor);
                        }
                    }
                }
            }
        }
    }

    /** Rechecks both support and clearance as terrain changes under a displayed route. */
    boolean supports(Step step) {
        findFloors(step.x, step.z, step.floor, step.floor);
        return !floors.isEmpty() && spaceAt(step);
    }

    boolean canTraverse(Step from, Step to) {
        double fromX = from.worldX();
        double fromZ = from.worldZ();
        double toX = to.worldX();
        double toZ = to.worldZ();
        double low = Math.min(from.y(), to.y());
        double high = Math.max(from.y(), to.y());
        double gap = high - low;
        // A rise above the ordinary step height requires space to jump as well as to stand at the top.
        double extra = to.floor - from.floor > 9 ? Math.max(0.0, 1.25 - gap) : 0.0;
        if (gap > EPSILON) {
            boolean ascending = to.floor > from.floor;
            double verticalX = ascending ? fromX : toX;
            double verticalZ = ascending ? fromZ : toZ;
            if (!clear(verticalX - halfWidth, low, verticalZ - halfWidth,
                    verticalX + halfWidth, high + height + extra, verticalZ + halfWidth)) {
                return false;
            }
        }
        // The swept footprint covers both orthogonal corners of a diagonal, so it cannot cut the corner.
        return clear(Math.min(fromX, toX) - halfWidth, high, Math.min(fromZ, toZ) - halfWidth,
                Math.max(fromX, toX) + halfWidth, high + height + extra, Math.max(fromZ, toZ) + halfWidth);
    }

    private boolean spaceAt(Step step) {
        double x = step.worldX();
        double z = step.worldZ();
        return clear(x - halfWidth, step.y(), z - halfWidth, x + halfWidth, step.y() + height, z + halfWidth);
    }

    private boolean clear(double left, double bottom, double front, double right, double top, double back) {
        if (bottom < level.getMinY() || top > level.getMaxY() + 1) {
            return false;
        }
        for (int x = floor(left + EPSILON); x <= floor(right - EPSILON); x++) {
            for (int z = floor(front + EPSILON); z <= floor(back - EPSILON); z++) {
                // Vertical overhangs such as fences may start in the block just below the player's feet.
                for (int y = floor(bottom + EPSILON) - 1; y <= floor(top - EPSILON); y++) {
                    Cell cell = cell(x, y, z);
                    if (cell.hazard && bottom < y + 1 - EPSILON && top > y + EPSILON) {
                        return false;
                    }
                    for (AABB box : cell.boxes) {
                        if (right > x + box.minX + EPSILON && left < x + box.maxX - EPSILON
                                && top > y + box.minY + EPSILON && bottom < y + box.maxY - EPSILON
                                && back > z + box.minZ + EPSILON && front < z + box.maxZ - EPSILON) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private Cell cell(int x, int y, int z) {
        if (y < level.getMinY() || y > level.getMaxY()) {
            return BLOCKED;
        }
        long key = BlockPos.asLong(x, y, z);
        Cell cached = cells.get(key);
        if (cached != null) {
            return cached;
        }
        LevelChunk chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (chunk == null) {
            cells.put(key, BLOCKED);
            return BLOCKED;
        }
        BlockPos pos = cursor.set(x, y, z);
        BlockState state = chunk.getBlockState(pos);
        Cell result;
        if (state.isAir()) {
            result = AIR;
        } else {
            var shape = state.getCollisionShape(level, pos, CollisionContext.empty());
            boolean hazard = hazardous(state);
            result = shape.isEmpty() ? (hazard ? BLOCKED : AIR) : new Cell(hazard, shape.toAabbs());
        }
        cells.put(key, result);
        return result;
    }

    private static boolean hazardous(BlockState state) {
        return !state.getFluidState().isEmpty() || state.is(BlockTags.FIRE) || state.is(Blocks.CACTUS)
                || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.POINTED_DRIPSTONE)
                || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE)
                || state.is(Blocks.COBWEB) || state.is(Blocks.NETHER_PORTAL) || state.is(Blocks.LAVA_CAULDRON);
    }

    private static boolean supportsPoint(AABB box, double x, double z) {
        return box.minX <= x && box.maxX >= x && box.minZ <= z && box.maxZ >= z
                && box.maxX - box.minX >= MIN_PLATFORM_WIDTH && box.maxZ - box.minZ >= MIN_PLATFORM_WIDTH;
    }

    static int gridBlock(int position) {
        return Math.floorDiv(position, GRID_UNITS);
    }

    static int gridCenter(double position) {
        return floor(position) * GRID_UNITS + 1;
    }

    static int gridCoordinate(double position) {
        return floor(position * GRID_UNITS + 0.5);
    }

    private static int floor(double position) {
        return (int) Math.floor(position);
    }

    private static int surface(int blockY, AABB box) {
        return blockY * FLOOR_UNITS + (int) Math.round(box.maxY * FLOOR_UNITS);
    }

    private record Cell(boolean hazard, List<AABB> boxes) {}
}
