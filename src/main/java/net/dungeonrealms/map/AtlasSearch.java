package net.dungeonrealms.map;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Searches all layers in the current map pack without modifying their visibility. */
final class AtlasSearch {
    static final String BLOCK = "[+-]?\\d+(?:\\.\\d+)?";
    private static final Pattern ACCENTS = Pattern.compile("\\p{M}+");
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final String LOCATION_SEPARATOR = " · ";
    private static final Pattern AXIS = Pattern.compile("(?i)([xyz])\\s*[:=]?\\s*(" + BLOCK + ")");
    private static final Pattern SEPARATOR = Pattern.compile("[,\\s]+");
    private static final Pattern POSITION = Pattern.compile("(" + BLOCK + ")[,\\s]+(" + BLOCK
            + ")(?:[,\\s]+(" + BLOCK + "))?");
    private static final double WORLD_LIMIT = 30_000_000.0;
    private static final String[] NO_WORDS = new String[0];
    private static final Comparator<Match> ORDER = Comparator.comparingInt(Match::rank)
            .thenComparing(Match::displayName, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(match -> match.layer().id());

    private final List<Entry> entries;
    private final boolean bundled;

    enum Filter {
        ALL("All"), FAVORITES("Favorites"), INCOMPLETE("Incomplete");

        final String label;

        Filter(String label) {
            this.label = label;
        }
    }

    AtlasSearch(MapPack pack) {
        bundled = pack != null && MapPack.BUNDLED_ID.equals(pack.id());
        List<Entry> index = new ArrayList<>();
        if (pack != null) {
            for (MapPack.Layer layer : pack.maps()) {
                int first = index.size();
                add(index, layer, layer.points());
                add(index, layer, layer.regions());
                add(index, layer, layer.routes());
                addGeography(index, first, layer);
            }
        }
        entries = List.copyOf(index);
    }

    private static void add(List<Entry> index, MapPack.Layer layer, List<? extends MapPack.Feature> features) {
        for (MapPack.Feature feature : features) {
            String label = categoryName(layer, feature);
            StringBuilder details = new StringBuilder(feature.description());
            if (feature instanceof MapPack.Point point) {
                for (MapPack.GearDrop drop : point.gear()) {
                    details.append(' ').append(drop.name());
                }
                for (String drop : point.otherLoot()) {
                    details.append(' ').append(drop);
                }
            }
            String tags = normalize(label + " " + layer.name() + " " + feature.name());
            index.add(new Entry(layer, feature, null, feature.name(), label, normalize(feature.name()), tags,
                    tags + " " + normalize(details.toString())));
        }
    }

    private static void addGeography(List<Entry> index, int first, MapPack.Layer layer) {
        Set<String> names = new HashSet<>();
        for (int i = first; i < index.size(); i++) {
            names.add(index.get(i).name());
        }
        for (MapPack.Label label : layer.labels()) {
            String name = normalize(label.name());
            if (names.add(name)) {
                String tags = normalize(label.name() + " " + layer.name() + " Geography");
                index.add(new Entry(layer, null, label, label.name(), "Geography", name, tags, tags));
            }
        }
    }

    boolean usesNearbyOrder(String value) {
        return bundled && Service.forQuery(normalize(value)) != null;
    }

    List<Match> find(MapPack.Layer current, MapState state, String value, Filter filter, Origin origin) {
        String query = normalize(value);
        Service service = bundled ? Service.forQuery(query) : null;
        String[] words = query.isEmpty() || service != null ? NO_WORDS : query.split(" ");
        List<Match> found = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.label() != null && (filter != Filter.ALL || query.isEmpty())) {
                continue;
            }
            if (service != null && !service.matches(entry.feature())) {
                continue;
            }
            int rank = service == null ? rank(entry, query, words) : 0;
            if (rank < 0) {
                continue;
            }
            if (entry.label() != null) {
                found.add(new Match(entry.layer(), null, entry.label(), entry.displayName(),
                        entry.categoryName(), rank * 16 + 9, false, false, false));
                continue;
            }
            boolean favorite = state.favorite(entry.layer(), entry.feature().id());
            boolean completed = state.completed(entry.layer(), entry.feature().id());
            if (filter == Filter.FAVORITES && !favorite || filter == Filter.INCOMPLETE && completed) {
                continue;
            }
            int kind = entry.feature() instanceof MapPack.Point ? 0 : 4;
            int priority = rank * 16 + kind + (favorite ? 0 : 1) + (entry.layer() == current ? 0 : 2);
            found.add(new Match(entry.layer(), entry.feature(), null, entry.displayName(), entry.categoryName(),
                    priority, favorite, completed, hidden(entry.layer(), entry.feature(), state)));
        }
        Comparator<Match> order = service == null || origin == null ? ORDER
                : Comparator.comparingDouble((Match match) -> nearbyDistance(match, origin)).thenComparing(ORDER);
        found.sort(order);
        return found;
    }

    private static double nearbyDistance(Match match, Origin origin) {
        if (match.layer() != origin.layer() || !(match.feature() instanceof MapPack.Point point)) {
            return Double.POSITIVE_INFINITY;
        }
        double dx = point.x() - origin.x();
        double dz = point.z() - origin.z();
        return dx * dx + dz * dz;
    }

    private enum Service {
        BANK, REPAIR_ANVIL, MERCHANT;

        static Service forQuery(String query) {
            return switch (query) {
                case "bank", "banks", "a bank" -> BANK;
                case "anvil", "anvils", "an anvil", "repair anvil", "repair anvils", "a repair anvil" -> REPAIR_ANVIL;
                case "merchant", "merchants", "a merchant" -> MERCHANT;
                default -> null;
            };
        }

        boolean matches(MapPack.Feature feature) {
            if (!(feature instanceof MapPack.Point point)) {
                return false;
            }
            return switch (this) {
                case BANK -> "banks".equals(point.category());
                case REPAIR_ANVIL -> "anvils".equals(point.category());
                case MERCHANT -> "markets".equals(point.category())
                        || ("banks".equals(point.category()) && point.id().endsWith("-merchant"));
            };
        }
    }

    private static int rank(Entry entry, String query, String[] words) {
        if (words.length == 0) {
            return "named".equals(entry.feature().category()) ? 0 : 1;
        }
        String name = entry.name();
        if (name.equals(query) || (name.startsWith("the ") && name.substring(4).equals(query))) {
            return 0;
        }
        if (name.startsWith(query)) {
            return 1;
        }
        if (containsAll(name, words)) {
            return 2;
        }
        if (containsAll(entry.tags(), words)) {
            return 3;
        }
        return containsAll(entry.searchable(), words) ? 4 : -1;
    }

    private static boolean containsAll(String text, String[] words) {
        for (String word : words) {
            if (!text.contains(word)) {
                return false;
            }
        }
        return true;
    }

    static String categoryName(MapPack.Layer layer, MapPack.Feature feature) {
        MapPack.Category category = layer.category(feature.category());
        return category == null ? feature.category() : category.name();
    }

    static boolean hidden(MapPack.Layer layer, MapPack.Feature feature, MapState state) {
        MapPack.Category category = layer.category(feature.category());
        return !state.visible(layer, feature.category()) || category != null && !category.fullscreen();
    }

    static Coordinates coordinates(String query) {
        String input = query.strip();
        int separator = input.lastIndexOf(LOCATION_SEPARATOR);
        if (separator >= 0) {
            int coordinatesStart = separator + LOCATION_SEPARATOR.length();
            if (input.regionMatches(true, coordinatesStart, "X ", 0, 2)) {
                input = input.substring(coordinatesStart);
            }
        }
        Matcher position = POSITION.matcher(input);
        if (position.matches()) {
            boolean elevated = position.group(3) != null;
            return coordinates(position.group(1), elevated ? position.group(2) : null,
                    position.group(elevated ? 3 : 2));
        }

        Matcher axes = AXIS.matcher(input);
        String[] values = new String[3];
        int end = 0;
        while (axes.find()) {
            String gap = input.substring(end, axes.start());
            if (end == 0 ? !gap.isEmpty() : !SEPARATOR.matcher(gap).matches()) {
                return null;
            }
            int index = Character.toLowerCase(axes.group(1).charAt(0)) - 'x';
            if (values[index] != null) {
                return null;
            }
            values[index] = axes.group(2);
            end = axes.end();
        }
        return end == input.length() && values[0] != null && values[2] != null
                ? coordinates(values[0], values[1], values[2]) : null;
    }

    private static Coordinates coordinates(String xValue, String yValue, String zValue) {
        try {
            double x = Double.parseDouble(xValue);
            double z = Double.parseDouble(zValue);
            Integer y = yValue == null ? null : Integer.valueOf(yValue);
            if (Math.abs(x) <= WORLD_LIMIT && Math.abs(z) <= WORLD_LIMIT) {
                return new Coordinates(x, y, z);
            }
        } catch (NumberFormatException ignored) {
            return null;
        }
        return null;
    }

    static String clipboardLocation(String name, String map, String territory, Coordinates target) {
        String area = name == null || name.equals(map) ? map : name + LOCATION_SEPARATOR + map;
        if (territory != null && !territory.equals(map) && !territory.equals(name)) {
            area += LOCATION_SEPARATOR + territory;
        }
        String elevation = target.y() == null ? "" : " Y " + target.y();
        return area + LOCATION_SEPARATOR + "X " + (int) Math.floor(target.x())
                + elevation + " Z " + (int) Math.floor(target.z());
    }

    private static String normalize(String value) {
        String plain = value.toLowerCase(Locale.ROOT).replace("'", "").replace("’", "");
        String base = ACCENTS.matcher(Normalizer.normalize(plain, Normalizer.Form.NFD)).replaceAll("");
        return SEPARATORS.matcher(base).replaceAll(" ").strip();
    }

    record Match(MapPack.Layer layer, MapPack.Feature feature, MapPack.Label label, String displayName,
                 String categoryName, int rank, boolean favorite, boolean completed, boolean hidden) {}

    record Coordinates(double x, Integer y, double z) {}

    record Origin(MapPack.Layer layer, double x, double z) {}

    private record Entry(MapPack.Layer layer, MapPack.Feature feature, MapPack.Label label, String displayName,
                         String categoryName, String name, String tags, String searchable) {}
}
