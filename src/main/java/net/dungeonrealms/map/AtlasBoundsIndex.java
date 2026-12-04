package net.dungeonrealms.map;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

import net.dungeonrealms.map.AtlasGeometry.ShapeBounds;

/** Immutable bounds tree that returns intersecting data in its original draw order. */
final class AtlasBoundsIndex<T> {
    private static final int LEAF_SIZE = 24;

    private final List<T> all;
    private final Node<T> root;

    AtlasBoundsIndex(List<T> values, Function<T, ShapeBounds> boundsOf) {
        all = List.copyOf(values);
        if (all.isEmpty()) {
            root = null;
            return;
        }

        List<Entry<T>> entries = new ArrayList<>(all.size());
        for (int index = 0; index < all.size(); index++) {
            T value = all.get(index);
            entries.add(new Entry<>(value, boundsOf.apply(value), index));
        }
        root = build(entries);
    }

    List<T> intersecting(ShapeBounds bounds) {
        if (root == null || !root.bounds.intersects(bounds)) {
            return List.of();
        }
        if (bounds.contains(root.bounds)) {
            return all;
        }

        List<Entry<T>> entries = new ArrayList<>();
        collect(root, bounds, entries);
        if (entries.size() > 1) {
            entries.sort(Comparator.comparingInt(Entry::order));
        }
        List<T> values = new ArrayList<>(entries.size());
        for (Entry<T> entry : entries) {
            values.add(entry.value);
        }
        return values;
    }

    private static <T> Node<T> build(List<Entry<T>> entries) {
        ShapeBounds bounds = entries.getFirst().bounds;
        for (int i = 1; i < entries.size(); i++) {
            bounds = bounds.union(entries.get(i).bounds);
        }
        if (entries.size() <= LEAF_SIZE) {
            return new Node<>(bounds, List.copyOf(entries), null, null);
        }

        boolean splitX = bounds.width() >= bounds.height();
        entries.sort(Comparator.comparingDouble(entry -> splitX ? entry.bounds.centerX() : entry.bounds.centerZ()));
        int center = entries.size() / 2;
        return new Node<>(bounds, List.of(), build(entries.subList(0, center)),
                build(entries.subList(center, entries.size())));
    }

    private static <T> void collect(Node<T> node, ShapeBounds bounds, List<Entry<T>> output) {
        if (!node.bounds.intersects(bounds)) {
            return;
        }
        if (node.left != null) {
            collect(node.left, bounds, output);
            collect(node.right, bounds, output);
        } else {
            for (Entry<T> entry : node.entries) {
                if (entry.bounds.intersects(bounds)) {
                    output.add(entry);
                }
            }
        }
    }

    private record Entry<T>(T value, ShapeBounds bounds, int order) {}

    private record Node<T>(ShapeBounds bounds, List<Entry<T>> entries, Node<T> left, Node<T> right) {}
}
