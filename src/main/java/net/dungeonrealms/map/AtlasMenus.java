package net.dungeonrealms.map;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.dungeonrealms.map.AtlasLayout.Rect;
import net.dungeonrealms.map.AtlasTheme.Icon;

/** Supplies and renders the world, floor, filter, waypoint, and settings drawers. */
final class AtlasMenus {
    static final int ROW_HEIGHT = 19;
    private final MapController controller;
    private final AtlasUi ui;
    private final BiConsumer<MapPack, MapPack.Layer> selectWorld;
    private final Consumer<MapPack.Layer> selectDungeonView;
    private final Runnable followDungeonFloor;
    private final Consumer<MapState.Waypoint> selectPin;
    private final Runnable newPin;
    private final Runnable editRouteColor;
    private Drawer cachedDrawer;
    private MapPack.Layer cachedLayer;
    private MapPack cachedLivePack;
    private WorldRoute.Status cachedRouteStatus;
    private List<Row> cachedRows;

    AtlasMenus(MapController controller, AtlasUi ui, BiConsumer<MapPack, MapPack.Layer> selectWorld,
               Consumer<MapPack.Layer> selectDungeonView, Runnable followDungeonFloor,
               Consumer<MapState.Waypoint> selectPin, Runnable newPin, Runnable editRouteColor) {
        this.controller = controller;
        this.ui = ui;
        this.selectWorld = selectWorld;
        this.selectDungeonView = selectDungeonView;
        this.followDungeonFloor = followDungeonFloor;
        this.selectPin = selectPin;
        this.newPin = newPin;
        this.editRouteColor = editRouteColor;
    }

    void invalidate() {
        cachedRows = null;
        cachedLayer = null;
    }

    int contentHeight(Drawer drawer, MapPack.Layer layer) {
        return rows(drawer, layer).size() * ROW_HEIGHT;
    }

    int maxScroll(Drawer drawer, MapPack.Layer layer, Rect panel) {
        return Math.max(0, contentHeight(drawer, layer) - (panel.height() - 32));
    }

    private List<Row> rows(Drawer drawer, MapPack.Layer layer) {
        WorldRoute.Status routeStatus = drawer == Drawer.PINS && layer != null
                ? controller.navigationStatus(layer) : WorldRoute.Status.INACTIVE;
        MapPack livePack = drawer == Drawer.WORLDS || drawer == Drawer.FLOORS ? controller.livePack() : null;
        if (cachedRows == null || cachedDrawer != drawer || cachedLayer != layer || cachedRouteStatus != routeStatus
                || cachedLivePack != livePack) {
            cachedDrawer = drawer;
            cachedLayer = layer;
            cachedRouteStatus = routeStatus;
            cachedLivePack = livePack;
            cachedRows = switch (drawer) {
                case WORLDS -> worldRows(layer);
                case FLOORS -> floorRows(layer);
                case FILTERS -> filterRows(layer);
                case PINS -> pinRows(layer, routeStatus);
                case SETTINGS -> settingsRows();
                default -> List.of();
            };
        }
        return cachedRows;
    }

    private List<Row> worldRows(MapPack.Layer layer) {
        List<Row> rows = new ArrayList<>();
        List<MapPack> packs = controller.packs();
        for (MapPack available : packs) {
            if (MapPack.DUNGEON_ID.equals(available.id())) {
                MapPack.Layer live = controller.liveLayer();
                if (available == controller.livePack() && live != null) {
                    boolean current = layer != null && layer.isDungeonInstance();
                    rows.add(new Row("Resume live dungeon", current ? "Current" : "", Icon.TARGET, AtlasTheme.GOLD,
                            current, false, () -> selectWorld.accept(available, live)));
                }
                continue;
            }
            if (packs.size() > 1) {
                rows.add(Row.heading(available.name()));
            }
            for (MapPack.Layer map : available.maps()) {
                MapPack.DungeonView view = map.dungeonView();
                if (view != null && !view.defaultView()) {
                    continue;
                }
                boolean current = map == layer || sameDungeon(map, layer);
                String badge = current ? "Current" : view != null && view.archived() ? "Archived" : "";
                rows.add(new Row(map.name(), badge, Icon.MAP, AtlasTheme.GOLD, current, false,
                        () -> selectWorld.accept(available, map)));
            }
        }
        return rows.isEmpty() ? List.of(Row.heading("No maps loaded")) : rows;
    }

    private List<Row> floorRows(MapPack.Layer layer) {
        if (layer == null || layer.dungeonView() == null || controller.pack() == null) {
            return List.of(Row.heading("No dungeon floors"));
        }
        List<Row> rows = new ArrayList<>();
        boolean automatic = controller.followingDungeonFloor();
        if (layer.isDungeonInstance() && controller.pack() == controller.livePack()) {
            rows.add(new Row("Auto (player floor)", "", Icon.TARGET, AtlasTheme.GOLD, automatic, false,
                    followDungeonFloor));
        }
        for (MapPack.Layer floor : controller.pack().maps()) {
            if (sameDungeon(floor, layer)) {
                boolean selected = floor == layer;
                String badge = selected && automatic ? "Shown" : "";
                rows.add(new Row(floor.dungeonView().label(), badge, Icon.LAYERS, AtlasTheme.GOLD,
                        selected && !automatic, false, () -> selectDungeonView.accept(floor)));
            }
        }
        return rows;
    }

    private static boolean sameDungeon(MapPack.Layer first, MapPack.Layer second) {
        return second != null && first.packId().equals(second.packId()) && first.dungeonView() != null
                && second.dungeonView() != null && first.dungeonView().id().equals(second.dungeonView().id());
    }

    private List<Row> filterRows(MapPack.Layer layer) {
        if (layer == null) {
            return List.of(Row.heading("No map loaded"));
        }
        List<Row> rows = new ArrayList<>();
        MapState state = controller.state();
        for (MapPack.Category category : layer.categories()) {
            if (!category.fullscreen() && !category.minimap()) {
                continue;
            }
            boolean enabled = state.visible(layer, category.id());
            String value = enabled ? "Shown" : "Hidden";
            rows.add(new Row(category.name(), value, null, category.color(), enabled, false,
                    () -> state.setVisible(layer, category.id(), !enabled), category.icon()));
        }
        return rows.isEmpty() ? List.of(Row.heading("This map has no filters")) : rows;
    }

    private List<Row> pinRows(MapPack.Layer layer, WorldRoute.Status routeStatus) {
        if (layer == null) {
            return List.of(Row.heading("No map loaded"));
        }
        MapState state = controller.state();
        List<Row> rows = new ArrayList<>();
        rows.add(new Row("New waypoint", "", Icon.PLUS, AtlasTheme.GOLD, false, true, newPin));
        MapState.Waypoint active = state.activeWaypoint(layer);
        if (active != null) {
            if (MapState.isTemporary(active.id())) {
                rows.add(new Row(active.name(), "Tracking", Icon.TARGET, AtlasTheme.CYAN, true, false,
                        () -> selectPin.accept(active)));
                rows.add(new Row("Clear temporary waypoint", "", Icon.CLOSE, AtlasTheme.CYAN, false, false,
                        () -> state.clearActive(layer)));
            } else {
                rows.add(new Row("Stop navigation", "", Icon.TARGET, AtlasTheme.CYAN, false, false,
                        () -> state.clearActive(layer)));
            }
            String routeMessage = switch (routeStatus) {
                case PENDING -> "Calculating route...";
                case READY -> "World path ready";
                case PARTIAL -> "Path covers nearby terrain";
                case NO_ROUTE -> "No path through loaded terrain";
                case INACTIVE -> "";
            };
            if (!routeMessage.isEmpty()) {
                rows.add(Row.heading(routeMessage));
            }
        }
        if (controller.highlightedRoute() != null) {
            rows.add(new Row("Stop tracking route", "", Icon.ROUTE, AtlasTheme.CYAN, false, false,
                    () -> controller.setHighlightedRoute(null)));
        }
        List<MapState.Waypoint> waypoints = state.waypoints(layer);
        int saved = 0;
        for (int index = waypoints.size() - 1; index >= 0; index--) {
            MapState.Waypoint pin = waypoints.get(index);
            if (MapState.isTemporary(pin.id())) {
                continue;
            }
            saved++;
            boolean isActive = active != null && active.id().equals(pin.id());
            rows.add(new Row(pin.name(), isActive ? "Tracking" : "", null, pin.color(), isActive, false,
                    () -> selectPin.accept(pin), pin.icon()));
        }
        if (saved == 0) {
            rows.add(Row.heading("No saved waypoints"));
        }
        return rows;
    }

    private List<Row> settingsRows() {
        MapState state = controller.state();
        return List.of(
                setting("Map labels", state.labels(), () -> state.setLabels(!state.labels())),
                setting("Minimap", state.minimap(), () -> state.setMinimap(!state.minimap())),
                setting("Heading up", state.rotate(), () -> state.setRotate(!state.rotate())),
                setting("Waypoint beacon", state.showBeacon(), () -> state.setShowBeacon(!state.showBeacon())),
                setting("World path", state.routeVisible(), () -> state.setRouteVisible(!state.routeVisible())),
                new Row("Route color", RouteColorScreen.hex(state.routeColor()), null, 0, false, false,
                        editRouteColor),
                new Row("Route opacity", state.routeOpacity() + "%", null, 0, false, false,
                        () -> state.setRouteOpacity(state.routeOpacity() >= 100 ? 10
                                : (state.routeOpacity() / 10 + 1) * 10)),
                new Row("Route width", state.routeWidth() + " px", null, 0, false, false,
                        () -> state.setRouteWidth(state.routeWidth() >= 6 ? 1 : state.routeWidth() + 1)),
                new Row("Minimap size", state.hudSize().label(), null, 0, false, false,
                        () -> state.setHudSize(state.hudSize().next())),
                new Row("HUD corner", cornerLabel(state.hudPosition()), null, 0, false, false,
                        () -> state.setHudPosition(nextCorner(state.hudPosition()))),
                new Row("Minimap zoom", String.format(Locale.ROOT, "%.2f", state.minimapZoom()), null, 0, false, false,
                        () -> state.setMinimapZoom(state.minimapZoom() >= 2 ? 0.25 : state.minimapZoom() * 1.5)),
                new Row("Reload map packs", "", Icon.LAYERS, AtlasTheme.GOLD, false, false, controller::reload));
    }

    private static Row setting(String label, boolean value, Runnable press) {
        return new Row(label, value ? "On" : "Off", null, 0, value, false, press);
    }

    private static String cornerLabel(String corner) {
        return switch (corner) {
            case "top_left" -> "Top left";
            case "bottom_left" -> "Bottom left";
            case "bottom_right" -> "Bottom right";
            default -> "Top right";
        };
    }

    private static String nextCorner(String corner) {
        return switch (corner) {
            case "top_right" -> "bottom_right";
            case "bottom_right" -> "bottom_left";
            case "bottom_left" -> "top_left";
            default -> "top_right";
        };
    }

    void draw(GuiGraphicsExtractor graphics, Font font, MapPack pack, MapPack.Layer layer, Drawer drawer,
              Rect panel, int scroll, int maximum, int mouseX, int mouseY) {
        int top = panel.top() + 28;
        int bottom = panel.bottom() - 4;
        List<Row> rows = rows(drawer, layer);
        graphics.enableScissor(panel.left() + 4, top, panel.right() - 4, bottom);
        try {
            for (int index = scroll / ROW_HEIGHT; index < rows.size(); index++) {
                int rowTop = top + index * ROW_HEIGHT - scroll;
                if (rowTop >= bottom) {
                    break;
                }
                Rect row = new Rect(panel.left() + 5, rowTop, panel.width() - 11, ROW_HEIGHT - 1);
                drawRow(graphics, font, pack, layer, rows.get(index), row, row.clipY(top, bottom), mouseX, mouseY);
            }
        } finally {
            graphics.disableScissor();
        }
        AtlasUi.scrollThumb(graphics, panel.right() - 4, top, bottom, scroll, maximum);
    }

    private void drawRow(GuiGraphicsExtractor graphics, Font font, MapPack pack, MapPack.Layer layer,
                         Row entry, Rect row, Rect hit, int mouseX, int mouseY) {
        if (entry.press() == null) {
            ui.text(graphics, entry.label(), row.left() + 5, ui.middleText(row), row.width() - 10, AtlasTheme.MUTED);
            return;
        }
        String accessible = entry.accessible();
        boolean hover = ui.register(hit, accessible, entry.press());
        if (entry.primary()) {
            AtlasTheme.primary(graphics, row.left(), row.top(), row.width(), row.height(), hover);
        } else if (hover || entry.selected()) {
            graphics.fill(row.left(), row.top(), row.right(), row.bottom(), hover ? 0xff36515c : 0xff2a424c);
        }

        int left = row.left() + 5;
        int right = row.right() - 5;
        int color = entry.primary() ? AtlasTheme.GOLD_DARK : AtlasTheme.TEXT;
        if (entry.packIcon() != null && layer != null) {
            controller.renderer().drawLegendIcon(graphics, pack, layer, entry.packIcon(), entry.color(),
                    left + 5, row.centerY(), 11);
            left += 16;
        } else if (entry.icon() != null) {
            AtlasTheme.icon(graphics, entry.icon(), left + 5, row.centerY(), entry.primary() ? color : entry.color());
            left += 16;
        }

        if (!entry.value().isEmpty()) {
            int valueColor = entry.selected() ? AtlasTheme.CYAN : AtlasTheme.MUTED;
            int valueX = right - font.width(entry.value());
            graphics.text(font, entry.value(), valueX, ui.middleText(row), valueColor, false);
            right = valueX - 5;
        }
        ui.text(graphics, entry.label(), left, ui.middleText(row), right - left, color);
        if (hit.contains(mouseX, mouseY) && font.width(entry.label()) > right - left) {
            ui.hint(accessible);
        }
    }

    enum Drawer {
        CLOSED(""), WORLDS("Worlds"), FLOORS("Dungeon floors"), FILTERS("Map filters"), PINS("Waypoints"),
        SETTINGS("Map settings"),
        DETAIL("Destination");

        final String label;

        Drawer(String label) {
            this.label = label;
        }
    }

    private record Row(String label, String value, Icon icon, int color, boolean selected, boolean primary,
                       Runnable press, String packIcon, String accessible) {
        Row(String label, String value, Icon icon, int color, boolean selected, boolean primary,
            Runnable press, String packIcon) {
            this(label, value, icon, color, selected, primary, press, packIcon,
                    value.isBlank() ? label : label + " " + value);
        }

        Row(String label, String value, Icon icon, int color, boolean selected, boolean primary, Runnable press) {
            this(label, value, icon, color, selected, primary, press, null);
        }

        static Row heading(String label) {
            return new Row(label, "", null, 0, false, false, null);
        }
    }
}
