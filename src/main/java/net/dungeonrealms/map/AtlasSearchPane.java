package net.dungeonrealms.map;

import static net.dungeonrealms.map.AtlasLayout.FOOTER;
import static net.dungeonrealms.map.AtlasLayout.MARGIN;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.dungeonrealms.map.AtlasLayout.Rect;
import net.dungeonrealms.map.AtlasTheme.Icon;

/** Owns the search result presentation, filters, selection and scrolling. */
final class AtlasSearchPane {
    private static final int ROW_HEIGHT = 24;
    private static final int MAX_VISIBLE_ROWS = 6;
    private static final AtlasSearch.Filter[] FILTERS = AtlasSearch.Filter.values();

    private final AtlasUi ui;
    private final Consumer<AtlasSearch.Match> select;
    private final Consumer<AtlasSearch.Coordinates> jump;
    private final List<Runnable> filterActions = new ArrayList<>(FILTERS.length);

    private AtlasSearch index = new AtlasSearch(null);
    private AtlasSearch.Filter filter = AtlasSearch.Filter.ALL;
    private MapPack.Layer layer;
    private MapState state;
    private String query = "";
    private AtlasSearch.Origin origin;
    private boolean nearbyOrder;
    private List<AtlasSearch.Match> results = List.of();
    private AtlasSearch.Coordinates coordinates;
    private String coordinateLabel;
    private Runnable coordinateAction;
    private int highlighted;
    private int scroll;
    private int maximum;
    private int visibleCount;
    private int renderedFrom = -1;
    private List<DisplayRow> visibleRows = List.of();

    AtlasSearchPane(AtlasUi ui, Consumer<AtlasSearch.Match> select, Consumer<AtlasSearch.Coordinates> jump,
                    Runnable focusSearch) {
        this.ui = ui;
        this.select = select;
        this.jump = jump;
        for (AtlasSearch.Filter choice : FILTERS) {
            filterActions.add(() -> {
                filter = choice;
                refresh(layer, state, query, origin);
                focusSearch.run();
            });
        }
    }

    void setPack(MapPack pack) {
        index = new AtlasSearch(pack);
    }

    void refresh(MapPack.Layer layer, MapState state, String query, AtlasSearch.Origin origin) {
        this.layer = layer;
        this.state = state;
        this.query = query;
        this.origin = origin;
        nearbyOrder = index.usesNearbyOrder(query);
        coordinates = layer == null ? null : AtlasSearch.coordinates(query);
        results = coordinates == null ? index.find(layer, state, query, filter, origin) : List.of();
        if (coordinates != null) {
            AtlasSearch.Coordinates target = coordinates;
            coordinateLabel = AtlasUi.location(target.x(), target.y(), target.z());
            coordinateAction = () -> jump.accept(target);
        } else {
            coordinateLabel = null;
            coordinateAction = null;
        }
        highlighted = 0;
        scroll = 0;
        renderedFrom = -1;
        visibleRows = List.of();
    }

    boolean usesNearbyOrder() {
        return nearbyOrder;
    }

    void updateOrigin(AtlasSearch.Origin next) {
        if (Objects.equals(origin, next)) {
            return;
        }
        origin = next;
        List<AtlasSearch.Match> nextResults = index.find(layer, state, query, filter, origin);
        if (!results.equals(nextResults)) {
            results = nextResults;
            renderedFrom = -1;
            visibleRows = List.of();
        }
    }

    Rect bounds(AtlasLayout chrome, int width, int height) {
        int panelWidth = Math.min(width - 2 * MARGIN, Math.max(214, chrome.search().right() - MARGIN));
        int room = Math.max(0, height - chrome.overlayTop() - FOOTER - MARGIN);
        int requested = coordinates != null ? 1 : Math.max(1, results.size());
        int rowCount = Math.min(requested, MAX_VISIBLE_ROWS);
        int panelHeight = Math.min(room, 28 + rowCount * ROW_HEIGHT);
        return panelHeight >= 43 && panelWidth > 0 ? new Rect(MARGIN, chrome.overlayTop(), panelWidth, panelHeight)
                : null;
    }

    void draw(GuiGraphicsExtractor graphics, Font font, Rect panel) {
        maximum = 0;
        visibleCount = 0;
        if (panel == null) {
            return;
        }
        ui.block(panel);
        AtlasTheme.panel(graphics, panel.left(), panel.top(), panel.width(), panel.height());
        drawFilters(graphics, font, panel);
        AtlasTheme.hairline(graphics, panel.left() + 7, panel.top() + 25, panel.width() - 14);

        int listTop = panel.top() + 28;
        int listBottom = panel.bottom() - 3;
        int rowSpace = listBottom - listTop;
        if (coordinates != null) {
            Rect row = new Rect(panel.left() + 5, listTop, panel.width() - 10, Math.min(ROW_HEIGHT, rowSpace));
            drawRow(graphics, row, "Jump to coordinates", coordinateLabel, true, Icon.TARGET, AtlasTheme.GOLD,
                    coordinateAction);
            return;
        }
        if (results.isEmpty()) {
            String message = filter == AtlasSearch.Filter.FAVORITES && query.isBlank()
                    ? "No favorite places yet" : "No matching places";
            ui.text(graphics, message, panel.left() + 9, listTop + 5, panel.width() - 17, AtlasTheme.MUTED);
            return;
        }

        visibleCount = Math.max(1, rowSpace / ROW_HEIGHT);
        maximum = Math.max(0, results.size() - visibleCount);
        scroll = Math.clamp(scroll, 0, maximum);
        updateVisibleRows();
        graphics.enableScissor(panel.left() + 4, listTop, panel.right() - 4, listBottom);
        try {
            for (int index = 0; index < visibleRows.size(); index++) {
                DisplayRow entry = visibleRows.get(index);
                Rect row = new Rect(panel.left() + 5, listTop + index * ROW_HEIGHT, panel.width() - 11, ROW_HEIGHT)
                        .clipY(listTop, listBottom);
                drawRow(graphics, row, entry.name(), entry.subtitle(), highlighted == scroll + index,
                        entry.icon(), entry.color(), entry.press());
            }
        } finally {
            graphics.disableScissor();
        }
        AtlasUi.scrollThumb(graphics, panel.right() - 4, listTop, listBottom, scroll, maximum);
    }

    private void drawFilters(GuiGraphicsExtractor graphics, Font font, Rect panel) {
        int left = panel.left() + 7;
        int top = panel.top() + 6;
        for (int index = 0; index < FILTERS.length; index++) {
            AtlasSearch.Filter choice = FILTERS[index];
            int chipWidth = font.width(choice.label) + 14;
            if (left + chipWidth > panel.right() - 5) {
                break;
            }
            ui.button(graphics, new Rect(left, top, chipWidth, 15), choice.label, null, true, choice == filter,
                    false, filterActions.get(index));
            left += chipWidth + 4;
        }
    }

    private void updateVisibleRows() {
        int count = Math.min(visibleCount, results.size() - scroll);
        if (renderedFrom == scroll && visibleRows.size() == count) {
            return;
        }
        List<DisplayRow> visible = new ArrayList<>(count);
        for (int i = scroll; i < scroll + count; i++) {
            AtlasSearch.Match result = results.get(i);
            String subtitle = result.categoryName();
            if (result.layer() != layer) {
                subtitle = result.layer().name() + "  /  " + subtitle;
            }
            if (result.hidden()) {
                subtitle += "  /  Filtered";
            }
            Icon icon = result.favorite() ? Icon.STAR : result.completed() ? Icon.CHECK : shapeIcon(result.feature());
            int color = result.feature() == null ? AtlasTheme.MUTED
                    : AtlasTheme.featureColor(result.layer(), result.feature());
            visible.add(new DisplayRow(result.displayName(), subtitle, icon, color, () -> select.accept(result)));
        }
        renderedFrom = scroll;
        visibleRows = List.copyOf(visible);
    }

    private static Icon shapeIcon(MapPack.Feature feature) {
        return switch (feature) {
            case MapPack.Point point -> Icon.PIN;
            case MapPack.Region region -> Icon.MAP;
            case MapPack.Route route -> Icon.ROUTE;
            case null -> Icon.MAP;
        };
    }

    private void drawRow(GuiGraphicsExtractor graphics, Rect row, String name, String subtitle, boolean selected,
                         Icon marker, int color, Runnable press) {
        boolean hover = ui.register(row, name, press);
        if (selected || hover) {
            graphics.fill(row.left(), row.top(), row.right(), row.bottom(), hover ? 0xff38515d : 0xff29404b);
            graphics.fill(row.left(), row.top() + 1, row.left() + 1, row.bottom() - 1, AtlasTheme.GOLD);
        }
        AtlasTheme.icon(graphics, marker, row.left() + 12, row.centerY(), color);
        ui.text(graphics, name, row.left() + 24, row.top() + 3, row.width() - 31, AtlasTheme.TEXT);
        if (row.height() >= 20) {
            ui.text(graphics, subtitle, row.left() + 24, row.top() + 14, row.width() - 31, AtlasTheme.MUTED);
        }
    }

    void submit() {
        if (coordinates != null) {
            jump.accept(coordinates);
        } else if (!results.isEmpty()) {
            select.accept(results.get(Math.min(highlighted, results.size() - 1)));
        }
    }

    boolean moveSelection(int direction) {
        if (results.isEmpty()) {
            return false;
        }
        highlighted = Math.clamp(highlighted + direction, 0, results.size() - 1);
        int visible = Math.max(1, visibleCount);
        if (highlighted < scroll) {
            scroll = highlighted;
        } else if (highlighted >= scroll + visible) {
            scroll = highlighted - visible + 1;
        }
        return true;
    }

    void scroll(double wheel) {
        int step = wheel == 0 ? 0 : wheel > 0 ? -1 : 1;
        scroll = Math.clamp(scroll + step, 0, maximum);
        highlighted = scroll;
    }

    private record DisplayRow(String name, String subtitle, Icon icon, int color, Runnable press) {}
}
