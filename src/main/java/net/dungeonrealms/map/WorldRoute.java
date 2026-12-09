package net.dungeonrealms.map;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.TimeUnit;

import net.dungeonrealms.map.WorldRouteTerrain.Step;

import static net.dungeonrealms.map.WorldRouteTerrain.GRID_UNITS;

/** Maintains a bounded walking route on the client thread as loaded terrain and the player change. */
final class WorldRoute {
    static final int RANGE = 60;
    private static final int VERTICAL_RANGE = 44 * WorldRouteTerrain.FLOOR_UNITS;
    private static final int MAX_EXPANSIONS = 7000;
    private static final int EXPANSIONS_PER_TICK = 96;
    private static final int VALIDATION_INTERVAL = 4;
    private static final long TICK_BUDGET = TimeUnit.MICROSECONDS.toNanos(1800);
    private static final double DIAGONAL = Math.sqrt(2);
    private static final double MAX_SIGHT_DRIFT_SQUARED = 3.25 * 3.25;
    private static final int[][] DIRECTIONS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    enum Status { INACTIVE, PENDING, READY, PARTIAL, NO_ROUTE }

    record Result(ClientLevel level, MapState.Waypoint waypoint, Status status, List<Vec3> points) {
        Result {
            points = List.copyOf(points);
        }

        boolean reachesWaypoint() {
            return status == Status.READY;
        }
    }

    private static final Result IDLE = new Result(null, null, Status.INACTIVE, List.of());

    private ClientLevel level;
    private Entity traveler;
    private MapState.Waypoint target;
    private Search search;
    private Result result = IDLE;
    private List<Step> visible = List.of();
    private Vec3 searchedFrom;
    private int ticks;
    private int refreshAt;
    private int nextValidation;
    private int nextPreview;

    Result result() {
        return result;
    }

    void clear() {
        level = null;
        traveler = null;
        target = null;
        search = null;
        result = IDLE;
        visible = List.of();
        searchedFrom = null;
        ticks = 0;
        refreshAt = 0;
        nextValidation = 0;
        nextPreview = 0;
    }

    void update(ClientLevel currentLevel, LocalPlayer player, MapState.Waypoint waypoint) {
        if (currentLevel == null || player == null || waypoint == null || player.isSpectator() || !player.isAlive()) {
            if (level != null) {
                clear();
            }
            return;
        }
        Entity mount = player.getVehicle();
        Entity mover = mount == null ? player : mount;
        if (level != currentLevel || traveler != mover || !Objects.equals(target, waypoint)) {
            clear();
            level = currentLevel;
            traveler = mover;
            target = waypoint;
        }
        ticks++;
        Vec3 position = mover.position();
        double halfWidth = Math.max(0.3, Math.max(player.getBbWidth(), mover.getBbWidth()) * 0.5);
        double height = Math.max(1.8, player.getBbHeight());
        boolean mounted = mount != null;
        if (mounted) {
            double seatHeight = mount.getPassengerRidingPosition(player).y() - position.y();
            height = Math.max(mount.getBbHeight(), height + Math.max(0, seatHeight));
        }
        trim(position);
        if (!visible.isEmpty() && ticks >= nextValidation) {
            validate(new WorldRouteTerrain(level, halfWidth, height, mounted));
        }

        boolean moved = searchedFrom == null || searchedFrom.distanceToSqr(position) > MAX_SIGHT_DRIFT_SQUARED;
        if (moved || (search == null && ticks >= refreshAt)) {
            begin(position, new WorldRouteTerrain(level, halfWidth, height, mounted));
        }
        if (search != null) {
            advance(position, halfWidth, height, mounted);
        }
    }

    private void begin(Vec3 position, WorldRouteTerrain terrain) {
        searchedFrom = position;
        Step start = terrain.start(position);
        search = start == null ? null : new Search(terrain, start, target);
        nextPreview = ticks + 3;
        if (search == null) {
            refreshAt = ticks + 10;
            if (visible.isEmpty()) {
                show(List.of(), Status.NO_ROUTE);
            }
        } else if (visible.isEmpty()) {
            show(List.of(), Status.PENDING);
        }
    }

    private void advance(Vec3 position, double halfWidth, double height, boolean mounted) {
        search.advance();
        if (search.finished) {
            Status status = search.reached && !search.goal.clipped ? Status.READY
                    : search.best.parent != null ? Status.PARTIAL : Status.NO_ROUTE;
            List<Step> path = status != Status.NO_ROUTE ? search.path() : List.of();
            search = null;
            refreshAt = ticks + (status == Status.NO_ROUTE ? 17 : 20);
            show(path, status);
            // The world may have changed between the first and last slices of the search.
            trim(position);
            validate(new WorldRouteTerrain(level, halfWidth, height, mounted));
        } else if (visible.size() < 2 && ticks >= nextPreview && search.best.parent != null) {
            List<Step> preview = search.path();
            if (preview.size() >= 4) {
                show(preview, Status.PARTIAL);
                trim(position);
                validate(new WorldRouteTerrain(level, halfWidth, height, mounted));
            }
            nextPreview = ticks + 5;
        }
    }

    private void trim(Vec3 position) {
        int closestIndex = -1;
        double closestDistance = MAX_SIGHT_DRIFT_SQUARED;
        for (int i = 0; i < visible.size(); i++) {
            Step step = visible.get(i);
            double dx = position.x - step.worldX();
            double dz = position.z - step.worldZ();
            double dy = position.y - step.y();
            double distance = dx * dx + dz * dz + dy * dy;
            if (distance <= closestDistance) {
                closestIndex = i;
                closestDistance = distance;
            }
        }
        if (closestIndex < 0 && !visible.isEmpty()) {
            show(List.of(), Status.PENDING);
            refreshAt = ticks;
        } else if (closestIndex > 0 && closestDistance < 2.25) {
            show(visible.subList(closestIndex, visible.size()), result.status);
        }
    }

    private void validate(WorldRouteTerrain terrain) {
        nextValidation = ticks + VALIDATION_INTERVAL;
        Step before = null;
        for (int i = 0; i < visible.size(); i++) {
            Step step = visible.get(i);
            int blockX = WorldRouteTerrain.gridBlock(step.x());
            int blockZ = WorldRouteTerrain.gridBlock(step.z());
            if (!WorldRouteTerrain.loaded(level, blockX, blockZ)
                    || before != null
                    && (!WorldRouteTerrain.loaded(level, WorldRouteTerrain.gridBlock(before.x()), blockZ)
                    || !WorldRouteTerrain.loaded(level, blockX, WorldRouteTerrain.gridBlock(before.z())))
                    || i < 7 && (!terrain.supports(step) || before != null && !terrain.canTraverse(before, step))) {
                show(i >= 2 ? visible.subList(0, i) : List.of(), i >= 2 ? Status.PARTIAL : Status.PENDING);
                search = null;
                refreshAt = ticks + 2;
                return;
            }
            before = step;
        }
    }

    private void show(List<Step> path, Status status) {
        if (visible.equals(path) && result.status == status && result.level == level
                && Objects.equals(result.waypoint, target)) {
            return;
        }
        visible = List.copyOf(path);
        result = new Result(level, target, status, visible.stream().map(Step::point).toList());
    }

    private record Goal(int x, int z, Integer y, int tolerance, boolean clipped) {
        static Goal from(Step origin, MapState.Waypoint target, int stride) {
            double dx = target.x() - origin.worldX();
            double dz = target.z() - origin.worldZ();
            double maxHorizontal = Math.max(Math.abs(dx), Math.abs(dz));
            boolean fineGrid = stride < GRID_UNITS;
            int tolerance = fineGrid ? 1 : 0;
            if (maxHorizontal <= RANGE - 4) {
                int x = fineGrid ? WorldRouteTerrain.gridCoordinate(target.x())
                        : WorldRouteTerrain.gridCenter(target.x());
                int z = fineGrid ? WorldRouteTerrain.gridCoordinate(target.z())
                        : WorldRouteTerrain.gridCenter(target.z());
                return new Goal(x, z, target.y(), tolerance, false);
            }
            double scale = (RANGE - 4) * (double) GRID_UNITS / maxHorizontal / stride;
            return new Goal(origin.x() + stride * (int) Math.round(dx * scale),
                    origin.z() + stride * (int) Math.round(dz * scale), null, tolerance, true);
        }

        double distance(Step step) {
            int dx = Math.abs(step.x() - x);
            int dz = Math.abs(step.z() - z);
            int diagonal = Math.min(dx, dz);
            return (diagonal * DIAGONAL + Math.max(dx, dz) - diagonal) / GRID_UNITS
                    + (y == null ? 0 : Math.max(0, Math.abs(step.y() - y) - 0.65));
        }

        boolean contains(Step step) {
            return Math.abs(step.x() - x) + Math.abs(step.z() - z) <= tolerance
                    && (y == null || Math.abs(step.y() - y) <= 0.65);
        }
    }

    private static final class Search {
        private final WorldRouteTerrain terrain;
        private final Step start;
        private final Goal goal;
        private final Map<Step, Node> nodes = new HashMap<>();
        private final PriorityQueue<Open> queue = new PriorityQueue<>(Comparator.comparingDouble(Open::f)
                .thenComparingDouble(entry -> entry.node.distance));
        private final List<Step> neighbors = new ArrayList<>(12);
        private Node best;
        private int expanded;
        private boolean reached;
        private boolean finished;

        Search(WorldRouteTerrain terrain, Step start, MapState.Waypoint target) {
            this.terrain = terrain;
            this.start = start;
            goal = Goal.from(start, target, terrain.stride());
            best = new Node(start, goal.distance(start));
            best.cost = 0;
            nodes.put(start, best);
            queue.add(new Open(best, heuristic(best), 0));
        }

        void advance() {
            long deadline = System.nanoTime() + TICK_BUDGET;
            for (int attempt = 0; attempt < EXPANSIONS_PER_TICK; attempt++) {
                if (attempt != 0 && System.nanoTime() >= deadline) {
                    return;
                }
                if (queue.isEmpty() || expanded >= MAX_EXPANSIONS || nodes.size() >= MAX_EXPANSIONS * 2) {
                    finished = true;
                    return;
                }
                Open open = queue.remove();
                Node current = open.node;
                if (current.closed || open.cost != current.cost) {
                    continue;
                }
                if (goal.contains(current.step)) {
                    best = current;
                    reached = true;
                    finished = true;
                    return;
                }
                if (current.distance < best.distance) {
                    best = current;
                }
                current.closed = true;
                expanded++;
                visit(current);
            }
        }

        private void visit(Node current) {
            Step from = current.step;
            neighbors.clear();
            int stride = terrain.stride();
            for (int[] direction : DIRECTIONS) {
                int dx = direction[0];
                int dz = direction[1];
                addNeighbors(from, dx * stride, dz * stride, false);
                if (stride < GRID_UNITS && (dx == 0 || dz == 0)) {
                    // A wider mount needs to leave room before the face of a step.
                    addNeighbors(from, dx * GRID_UNITS, dz * GRID_UNITS, true);
                }
            }
            for (Step next : neighbors) {
                if (Math.abs(next.floor() - start.floor()) > VERTICAL_RANGE) {
                    continue;
                }
                double horizontal = Math.hypot(from.x() - next.x(), from.z() - next.z()) / GRID_UNITS;
                double cost = current.cost + horizontal + Math.abs(from.y() - next.y()) * 0.24;
                Node candidate = nodes.get(next);
                if (candidate == null) {
                    candidate = new Node(next, goal.distance(next));
                    nodes.put(next, candidate);
                } else if (candidate.cost <= cost) {
                    continue;
                }
                candidate.cost = cost;
                candidate.parent = current;
                candidate.closed = false;
                queue.add(new Open(candidate, cost + heuristic(candidate), cost));
            }
        }

        private void addNeighbors(Step from, int dx, int dz, boolean elevationOnly) {
            int x = from.x() + dx;
            int z = from.z() + dz;
            if (Math.abs(start.x() - x) <= RANGE * GRID_UNITS && Math.abs(start.z() - z) <= RANGE * GRID_UNITS) {
                terrain.neighbors(from, x, z, neighbors, elevationOnly);
            }
        }

        private static double heuristic(Node node) {
            // A slightly weighted heuristic keeps the bounded look-ahead focused towards its destination.
            return node.distance * 1.18;
        }

        List<Step> path() {
            var reversed = new ArrayList<Step>();
            for (Node node = best; node != null; node = node.parent) {
                reversed.add(node.step);
            }
            Collections.reverse(reversed);
            return reversed;
        }

        private record Open(Node node, double f, double cost) {}

        private static final class Node {
            private final Step step;
            private final double distance;
            private double cost = Double.POSITIVE_INFINITY;
            private Node parent;
            private boolean closed;

            Node(Step step, double distance) {
                this.step = step;
                this.distance = distance;
            }
        }
    }
}
