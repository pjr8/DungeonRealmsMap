package net.dungeonrealms.map;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

/** Presents a site's structured drops and one selected item's published roll ranges. */
final class AtlasLootView {
    static final int LIST_HEADER = 43;
    static final int STATS_HEADER = 51;
    private static final int GEAR_ROW = 24;
    private static final int LINE = 10;
    private static final int RULE = 0xff36515a;
    private static final int HIGHLIGHT = 0xff2a424c;
    private static final String BASE_MARKER = "Base roll ranges at the set level (before enchantment)";

    private final Map<String, ItemStack> itemIcons = new HashMap<>();
    private MapPack.GearDrop gear;
    private String gearLevel = "";
    private boolean otherExpanded;
    private Content cached;

    static boolean supports(MapPack.Feature feature) {
        return feature instanceof MapPack.Point point && (!point.gear().isEmpty() || !point.otherLoot().isEmpty());
    }

    void reset() {
        gear = null;
        gearLevel = "";
        otherExpanded = false;
        cached = null;
    }

    MapPack.GearDrop gear() {
        return gear;
    }

    void inspect(MapPack.GearDrop next) {
        gear = next;
        gearLevel = next == null ? "" : level(next);
        cached = null;
    }

    String gearLevel() {
        return gearLevel;
    }

    boolean toggleOther() {
        otherExpanded = !otherExpanded;
        cached = null;
        return otherExpanded;
    }

    ItemStack itemFor(MapPack.GearDrop drop) {
        ItemStack cachedIcon = itemIcons.get(drop.icon());
        if (cachedIcon != null) {
            return cachedIcon;
        }
        ItemStack loaded = resolveItem(drop.icon());
        if (!loaded.isEmpty()) {
            itemIcons.put(drop.icon(), loaded);
        }
        return loaded;
    }

    private static ItemStack resolveItem(String icon) {
        Identifier id = Identifier.tryParse(icon);
        if (id == null) {
            return ItemStack.EMPTY;
        }
        return BuiltInRegistries.ITEM.get(id).filter(Holder.Reference::areComponentsBound)
                .map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    void drawItem(GuiGraphicsExtractor graphics, MapPack.GearDrop drop, int x, int y) {
        ItemStack stack = itemFor(drop);
        if (stack.isEmpty()) {
            AtlasTheme.icon(graphics, AtlasTheme.Icon.HELP, x + 8, y + 8, AtlasTheme.MUTED);
        } else {
            graphics.fakeItem(stack, x, y);
        }
    }

    int contentHeight(Font font, MapPack.Point point, int width, boolean hidden) {
        return content(font, point, width, hidden).height();
    }

    void draw(GuiGraphicsExtractor graphics, Font font, MapPack.Point point, int x, int top, int width, int bottom,
              int scroll, boolean hidden, HitTarget target, Consumer<MapPack.GearDrop> inspect, Runnable toggleOther) {
        if (bottom <= top) {
            return;
        }
        graphics.enableScissor(x, top, x + width, bottom);
        try {
            int y = top - scroll;
            for (Row row : content(font, point, width, hidden).rows()) {
                if (y >= bottom) {
                    break;
                }
                if (y + row.height() > top) {
                    drawRow(graphics, font, row, x, y, width, top, bottom, target, inspect, toggleOther);
                }
                y += row.height();
            }
        } finally {
            graphics.disableScissor();
        }
    }

    private void drawRow(GuiGraphicsExtractor graphics, Font font, Row row, int x, int y, int width, int top,
                         int bottom, HitTarget target, Consumer<MapPack.GearDrop> inspect, Runnable toggleOther) {
        switch (row) {
            case GearRow item -> drawGearRow(graphics, font, item, x, y, width, top, bottom, target, inspect);
            case OtherHeading heading -> {
                boolean hover = heading.expandable() && register(target, x, y, width, row.height(), top, bottom,
                        heading.title(), toggleOther);
                if (hover) {
                    graphics.fill(x, y, x + width, y + row.height() - 1, HIGHLIGHT);
                }
                if (heading.expandable()) {
                    AtlasTheme.icon(graphics, otherExpanded ? AtlasTheme.Icon.MINUS : AtlasTheme.Icon.PLUS,
                            x + width - 8, y + 9, AtlasTheme.GOLD);
                }
                AtlasTheme.title(graphics, font, heading.title(), x + 4, y + 5, AtlasTheme.TEXT);
            }
            case TextRow text -> {
                if (text.bullet()) {
                    graphics.fill(x + 5, y + 5, x + 7, y + 7, AtlasTheme.GOLD);
                }
                int left = text.bullet() ? x + 12 : x + 3;
                drawLines(graphics, font, text.lines(), left, y + 2, top, bottom, text.color());
            }
            case StatRow stat -> {
                int yy = y + 2;
                if (stat.inline()) {
                    graphics.text(font, stat.name(), x + 3, yy, AtlasTheme.MUTED, false);
                    graphics.text(font, stat.value(), x + width - 4 - stat.valueWidth(), yy,
                            stat.color(), false);
                } else {
                    graphics.text(font, stat.name(), x + 3, yy, AtlasTheme.MUTED, false);
                    drawLines(graphics, font, stat.wrappedValue(), x + 8, yy + LINE, top, bottom, stat.color());
                }
                AtlasTheme.hairline(graphics, x + 3, y + row.height() - 1, width - 6);
            }
        }
    }

    private void drawGearRow(GuiGraphicsExtractor graphics, Font font, GearRow item, int x, int y, int width,
                             int top, int bottom, HitTarget target, Consumer<MapPack.GearDrop> inspect) {
        MapPack.GearDrop drop = item.drop();
        boolean hover = register(target, x, y, width, GEAR_ROW, top, bottom, item.actionLabel(),
                () -> inspect.accept(drop));
        if (hover) {
            graphics.fill(x, y, x + width, y + GEAR_ROW - 1, HIGHLIGHT);
            graphics.fill(x, y + 1, x + 1, y + GEAR_ROW - 2, AtlasTheme.GOLD);
        }
        AtlasTheme.chamfer(graphics, x + 2, y + 2, 20, 20, AtlasTheme.INK);
        drawItem(graphics, drop, x + 4, y + 4);
        graphics.text(font, item.title(), x + 26, y + 3,
                hover ? AtlasTheme.GOLD : AtlasTheme.TEXT, false);
        graphics.text(font, item.summary(), x + 26, y + 14, AtlasTheme.MUTED, false);
        graphics.text(font, ">", x + width - 8, y + 8, hover ? AtlasTheme.GOLD : AtlasTheme.MUTED, false);
        graphics.fill(x + 3, y + GEAR_ROW - 1, x + width - 3, y + GEAR_ROW, RULE);
    }

    private static boolean register(HitTarget target, int x, int y, int width, int height, int top, int bottom,
                                    String label, Runnable action) {
        int hitTop = Math.max(y, top);
        int hitBottom = Math.min(y + height, bottom);
        return hitBottom - hitTop >= 7 && target.register(x, hitTop, width, hitBottom - hitTop, label, action);
    }

    private Content content(Font font, MapPack.Point point, int width, boolean hidden) {
        if (cached != null && cached.point() == point && cached.gear() == gear
                && cached.width() == width && cached.hidden() == hidden) {
            return cached;
        }

        List<Row> rows = new ArrayList<>();
        if (gear == null) {
            buildList(font, point, width, rows);
        } else {
            buildStats(font, gear, width, rows);
        }
        if (hidden) {
            addText(font, rows, "Filtered category. Preview shown.", width - 6, AtlasTheme.GOLD, false);
        }
        int height = 0;
        for (Row row : rows) {
            height += row.height();
        }
        cached = new Content(point, gear, width, hidden, List.copyOf(rows), height);
        return cached;
    }

    private void buildList(Font font, MapPack.Point point, int width, List<Row> rows) {
        for (MapPack.GearDrop drop : point.gear()) {
            int titleWidth = width - 35;
            rows.add(new GearRow(drop, AtlasUi.crop(font, drop.name(), titleWidth), summary(font, drop, titleWidth),
                    "Inspect " + drop.name()));
        }
        if (!point.otherLoot().isEmpty()) {
            boolean expandable = !point.gear().isEmpty();
            String title = "Other drops (" + point.otherLoot().size() + ")";
            rows.add(new OtherHeading(title, expandable));
            if (otherExpanded || !expandable) {
                for (String name : point.otherLoot()) {
                    addText(font, rows, name, width - 16, AtlasTheme.TEXT, true);
                }
            }
        }
        String description = point.description();
        if (!description.isBlank() && !"Named elite site".equalsIgnoreCase(description)) {
            addText(font, rows, description, width - 6, AtlasTheme.MUTED, false);
        }
    }

    private static void buildStats(Font font, MapPack.GearDrop drop, int width, List<Row> rows) {
        if (drop.stats().isEmpty()) {
            addText(font, rows, "No stats published for this item", width - 6, AtlasTheme.MUTED, false);
            return;
        }
        if (drop.stats().stream().noneMatch(line -> line.indexOf(':') >= 0 || line.startsWith("Set level ")
                || BASE_MARKER.equalsIgnoreCase(line))) {
            addText(font, rows, "Possible stats", width - 6, AtlasTheme.GOLD, false);
            for (String stat : drop.stats()) {
                addText(font, rows, stat, width - 16, AtlasTheme.TEXT, true);
            }
            return;
        }
        boolean hasBaseGroup = drop.stats().stream().anyMatch(BASE_MARKER::equalsIgnoreCase);
        List<StatRow> bonuses = new ArrayList<>();
        for (String line : drop.stats()) {
            if (line.startsWith("Set level ")) {
                continue;
            }
            if (line.startsWith("Authored enchantment:")) {
                addText(font, rows, line, width - 6, AtlasTheme.CYAN, false);
                continue;
            }
            if (BASE_MARKER.equalsIgnoreCase(line)) {
                addText(font, rows, "Base rolls (unenchanted)", width - 6, AtlasTheme.GOLD, false);
                continue;
            }
            int colon = line.indexOf(':');
            if (colon > 0 && colon < line.length() - 1) {
                StatRow row = statRow(font, line.substring(0, colon).strip(), line.substring(colon + 1).strip(), width);
                if (hasBaseGroup && !isBaseRoll(drop, row)) {
                    bonuses.add(row);
                } else {
                    rows.add(row);
                }
            } else {
                addText(font, rows, line, width - 6, AtlasTheme.MUTED, false);
            }
        }
        if (!bonuses.isEmpty()) {
            addText(font, rows, "Bonuses", width - 6, AtlasTheme.GOLD, false);
            rows.addAll(bonuses);
        }
    }

    private static boolean isBaseRoll(MapPack.GearDrop drop, StatRow row) {
        String name = row.name().toUpperCase(Locale.ROOT);
        if ("hand".equalsIgnoreCase(drop.slot()) || "offhand".equalsIgnoreCase(drop.slot())) {
            return "DMG".equals(name) || row.value().toLowerCase(Locale.ROOT).contains("(passive");
        }
        return "HP".equals(name) || "ARMOR".equals(name) || "ENERGY REGEN".equals(name);
    }

    private static StatRow statRow(Font font, String name, String value, int width) {
        String lower = value.toLowerCase(Locale.ROOT);
        boolean qualified = lower.contains("(passive") || lower.contains("(optional") || lower.contains("(fixed")
                || lower.contains("(imprint");
        int valueWidth = font.width(value);
        boolean inline = font.width(name) + valueWidth + 15 <= width;
        List<FormattedCharSequence> wrapped = inline ? List.of() : wrap(font, value, width - 12);
        return new StatRow(name, value, valueWidth, inline, wrapped, qualified ? AtlasTheme.CYAN : AtlasTheme.TEXT);
    }

    static String metadata(MapPack.GearDrop drop) {
        return drop.tier() > 0 ? "T" + drop.tier() + "  /  " + slot(drop.slot()) : slot(drop.slot());
    }

    private static String level(MapPack.GearDrop drop) {
        for (String line : drop.stats()) {
            if (line.startsWith("Set level ")) {
                return "Lv " + line.substring("Set level ".length());
            }
        }
        return metadata(drop);
    }

    private static String summary(Font font, MapPack.GearDrop drop, int width) {
        String metadata = metadata(drop);
        String concise = "T" + drop.tier() + " " + slot(drop.slot());
        for (String line : drop.stats()) {
            if (!line.startsWith("HP:") && !line.startsWith("DMG:") && !line.startsWith("ARMOR:")) {
                continue;
            }
            String headline = line.replaceFirst(":", "").replace(" low, ", "/").replace(" high", "");
            String longSummary = concise + " · " + headline;
            if (font.width(longSummary) <= width) {
                return longSummary;
            }
        }
        return AtlasUi.crop(font, metadata, width);
    }

    private static String slot(String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "head" -> "Helmet";
            case "chest" -> "Chestplate";
            case "legs" -> "Leggings";
            case "feet" -> "Boots";
            case "hand" -> "Weapon";
            case "offhand" -> "Offhand";
            case "" -> "Gear";
            default -> raw;
        };
    }

    private static void addText(Font font, List<Row> rows, String text, int width, int color, boolean bullet) {
        rows.add(new TextRow(wrap(font, text, width), color, bullet));
    }

    private static List<FormattedCharSequence> wrap(Font font, String text, int width) {
        return font.split(Component.literal(text), Math.max(1, width));
    }

    private static void drawLines(GuiGraphicsExtractor graphics, Font font, List<FormattedCharSequence> lines,
                                  int x, int y, int top, int bottom, int color) {
        int first = Math.max(0, Math.floorDiv(top - y - font.lineHeight, LINE) + 1);
        for (int index = first, yy = y + first * LINE; index < lines.size() && yy < bottom; index++, yy += LINE) {
            graphics.text(font, lines.get(index), x, yy, color, false);
        }
    }

    @FunctionalInterface
    interface HitTarget {
        boolean register(int x, int y, int width, int height, String label, Runnable action);
    }

    private sealed interface Row permits GearRow, OtherHeading, TextRow, StatRow {
        int height();
    }

    private record GearRow(MapPack.GearDrop drop, String title, String summary, String actionLabel) implements Row {
        @Override
        public int height() {
            return GEAR_ROW;
        }
    }

    private record OtherHeading(String title, boolean expandable) implements Row {
        @Override
        public int height() {
            return 18;
        }
    }

    private record TextRow(List<FormattedCharSequence> lines, int color, boolean bullet) implements Row {
        @Override
        public int height() {
            return lines.size() * LINE + 3;
        }
    }

    private record StatRow(String name, String value, int valueWidth, boolean inline,
                           List<FormattedCharSequence> wrappedValue, int color) implements Row {
        @Override
        public int height() {
            return (1 + wrappedValue.size()) * LINE + 3;
        }
    }

    private record Content(MapPack.Point point, MapPack.GearDrop gear, int width, boolean hidden,
                           List<Row> rows, int height) {}
}
