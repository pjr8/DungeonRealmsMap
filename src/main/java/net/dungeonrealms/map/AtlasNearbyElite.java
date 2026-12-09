package net.dungeonrealms.map;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.dungeonrealms.map.mixin.BossHealthOverlayAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

/** Matches the server's visible named elite bars to the bundled atlas drops. */
final class AtlasNearbyElite {
    private static final String SPAWN_PROGRESS = "Spawn Progress: ";
    private static final String ACTIVE = "Active: ";
    private static final String BAR_SEPARATOR = " - ";
    private static final Pattern KILL_PROGRESS = Pattern.compile("([0-9]{1,9})/([0-9]{1,9})");
    private static final Pattern HUD_GLYPHS = Pattern.compile("\\p{Co}+");
    private static final FontDescription HUD_FONT = new FontDescription.Resource(
            Identifier.fromNamespaceAndPath("dungeonrealms", "hud"));
    private static final char ELITE_SKULL = '\uE035';
    // The HUD font encodes the anchor in red and the displayed text row in green.
    private static final int PARTY_ANCHOR = 5;
    private static final int OBJECTIVES_ANCHOR = 9;
    private static final int HUD_LINE_HEIGHT = 9;
    private static final int MAX_CARD_LINES = 4;
    private static final int HUD_CENTER_ROW = 128;
    private static final int CARD_TOP_PADDING = 3;
    private static final int CARD_BOTTOM_PADDING = 42;

    private MapPack.Layer layer;
    private Map<String, MapPack.Point> elites = Map.of();
    private Map<String, MapPack.Point> barNames = Map.of();
    private Map<String, MapPack.Point> cardNames = Map.of();
    private final Map<UUID, Match> cachedBars = new HashMap<>();

    Encounter find(Minecraft client, MapPack.Layer currentLayer, double x, double y, double z) {
        if (currentLayer == null || !MapPack.BUNDLED_ID.equals(currentLayer.packId())) {
            return null;
        }
        if (layer != currentLayer) {
            layer = currentLayer;
            var lookup = new HashMap<String, MapPack.Point>();
            var splitBars = new HashMap<String, MapPack.Point>();
            var splitCards = new HashMap<String, MapPack.Point>();
            for (MapPack.Point point : layer.points()) {
                if ("elite".equals(point.category()) && AtlasLootView.supports(point)) {
                    String name = point.name();
                    int comma = name.indexOf(", ");
                    lookup.put(name, point);
                    String first = comma < 0 ? name : name.substring(0, comma);
                    String title = comma < 0 ? "" : name.substring(comma + 2);
                    splitBars.put(comma < 0 ? name : first + BAR_SEPARATOR + title, point);
                    splitCards.put(comma < 0 ? name : first + " " + title, point);
                }
            }
            elites = Map.copyOf(lookup);
            barNames = Map.copyOf(splitBars);
            cardNames = Map.copyOf(splitCards);
            cachedBars.clear();
        }

        var overlay = (BossHealthOverlayAccessor) client.gui.hud.getBossOverlay();
        var bars = overlay.dungeonrealmsmap$events();
        cachedBars.keySet().retainAll(bars.keySet());
        Observation nearest = null;
        CardRows serverRows = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        for (var bar : bars.entrySet()) {
            Component title = bar.getValue().getName();
            Match match = cachedBars.get(bar.getKey());
            if (match == null || match.title() != title) {
                match = new Match(title, matchTitle(title));
                cachedBars.put(bar.getKey(), match);
            }
            for (Observation observation : match.observations()) {
                serverRows = union(serverRows, observation.rows());
                MapPack.Point point = observation.point();
                double dx = point.x() - x;
                double dy = point.y() == null ? 0 : point.y() - y;
                double dz = point.z() - z;
                double distance = dx * dx + dy * dy + dz * dz;
                if (nearest == null || distance < nearestDistance
                        || distance == nearestDistance && point.id().compareTo(nearest.point().id()) < 0) {
                    nearest = observation;
                    nearestDistance = distance;
                } else if (point == nearest.point() && (observation.active()
                        || (!nearest.active() && nearest.progress() == null && observation.progress() != null))) {
                    nearest = observation;
                }
            }
        }
        return nearest == null ? null : new Encounter(nearest.point(), nearest.progress(), serverRows);
    }

    private static CardRows union(CardRows first, CardRows second) {
        if (first == null || second == null) {
            return first == null ? second : first;
        }
        return new CardRows(Math.min(first.top(), second.top()), Math.max(first.bottom(), second.bottom()));
    }

    private List<Observation> matchTitle(Component title) {
        if (HUD_FONT.equals(title.getStyle().getFont())) {
            HudMatch hud = new HudMatch();
            title.<Void>visit((style, text) -> {
                hud.accept(style, text);
                return Optional.empty();
            }, Style.EMPTY);
            return hud.observations();
        }

        String label = title.getString();
        String name;
        KillProgress progress = null;
        boolean active = label.startsWith(ACTIVE);
        if (label.startsWith(SPAWN_PROGRESS)) {
            name = label.substring(SPAWN_PROGRESS.length());
        } else if (active) {
            name = label.substring(ACTIVE.length());
        } else {
            int end = label.lastIndexOf(BAR_SEPARATOR);
            if (end < 0) {
                return List.of();
            }
            Matcher ratio = KILL_PROGRESS.matcher(label.substring(end + BAR_SEPARATOR.length()));
            progress = ratio.matches() ? parseProgress(ratio) : null;
            if (progress == null) {
                return List.of();
            }
            name = label.substring(0, end);
        }
        MapPack.Point point = elites.get(name);
        if (point == null) {
            point = barNames.get(name);
        }
        return point == null ? List.of() : List.of(new Observation(point, progress, null, active));
    }

    private static KillProgress parseProgress(Matcher ratio) {
        int kills = Integer.parseInt(ratio.group(1));
        int total = Integer.parseInt(ratio.group(2));
        return total > 0 && kills <= total ? new KillProgress(kills, total) : null;
    }

    private final class HudMatch {
        private final List<Observation> matches = new ArrayList<>();
        private final Map<Integer, ObjectiveRow> objectives = new TreeMap<>();
        private final StringBuilder frameName = new StringBuilder();
        private int frameLine = -1;

        private void accept(Style style, String text) {
            if (style.getColor() == null) {
                return;
            }
            int rgb = style.getColor().getValue();
            int anchor = (rgb >>> 16) & 255;
            int row = (rgb >>> 8) & 255;
            if (anchor != OBJECTIVES_ANCHOR && anchor != PARTY_ANCHOR) {
                return;
            }
            String visible = HUD_GLYPHS.matcher(text).replaceAll("").strip();
            if (anchor == OBJECTIVES_ANCHOR) {
                boolean skull = text.indexOf(ELITE_SKULL) >= 0;
                if (skull || !visible.isEmpty()) {
                    objectives.computeIfAbsent(row, ignored -> new ObjectiveRow()).accept(skull, visible);
                }
            } else if (!visible.isEmpty()) {
                acceptFrame(row, visible);
            }
        }

        private List<Observation> observations() {
            // The skull and exact kill count belong to the headline row. The name can wrap below it.
            for (var entry : objectives.entrySet()) {
                int top = entry.getKey();
                ObjectiveRow header = entry.getValue();
                if (header.skull) {
                    MapPack.Point point = matchCard(top);
                    if (point != null) {
                        int row = top - HUD_CENTER_ROW;
                        CardRows bounds = new CardRows(row - CARD_TOP_PADDING, row + CARD_BOTTOM_PADDING);
                        KillProgress progress = header.active ? null : header.progress;
                        matches.add(new Observation(point, progress, bounds, header.active));
                    }
                }
            }
            return List.copyOf(matches);
        }

        private MapPack.Point matchCard(int top) {
            StringBuilder name = new StringBuilder();
            for (int line = 0; line < MAX_CARD_LINES; line++) {
                ObjectiveRow row = objectives.get(top + line * HUD_LINE_HEIGHT);
                if (row == null || (line > 0 && row.skull) || row.name.isEmpty()) {
                    break;
                }
                append(name, row.name);
                MapPack.Point point = cardNames.get(name.toString());
                if (point != null) {
                    return point;
                }
            }
            return null;
        }

        private void acceptFrame(int row, String text) {
            if (row - frameLine != HUD_LINE_HEIGHT) {
                frameName.setLength(0);
            }
            append(frameName, text);
            frameLine = row;
            MapPack.Point point = elites.get(frameName.toString());
            if (point == null) {
                point = elites.get(text);
            }
            if (point != null) {
                matches.add(new Observation(point, null, null, true));
                frameName.setLength(0);
            }
        }
    }

    private static void append(StringBuilder title, CharSequence text) {
        if (!title.isEmpty()) {
            title.append(' ');
        }
        title.append(text);
    }

    private static final class ObjectiveRow {
        private final StringBuilder name = new StringBuilder();
        private KillProgress progress;
        private boolean skull;
        private boolean active;

        private void accept(boolean skull, String text) {
            this.skull |= skull;
            if (text.isEmpty()) {
                return;
            }
            Matcher ratio = KILL_PROGRESS.matcher(text);
            if (text.equals("Active")) {
                active = true;
            } else if (ratio.matches()) {
                progress = parseProgress(ratio);
            } else {
                append(name, text);
            }
        }
    }

    record Encounter(MapPack.Point point, KillProgress progress, CardRows serverRows) {}

    record KillProgress(int kills, int total) {}

    /** Signed vertical bounds relative to the resource-pack HUD's center anchor. */
    record CardRows(int top, int bottom) {}

    private record Observation(MapPack.Point point, KillProgress progress, CardRows rows, boolean active) {}

    private record Match(Component title, List<Observation> observations) {}
}
