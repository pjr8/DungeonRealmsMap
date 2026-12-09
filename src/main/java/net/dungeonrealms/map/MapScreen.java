package net.dungeonrealms.map;

import static net.dungeonrealms.map.AtlasLayout.CONTROL;
import static net.dungeonrealms.map.AtlasLayout.FOOTER;
import static net.dungeonrealms.map.AtlasLayout.FRAME;
import static net.dungeonrealms.map.AtlasLayout.MARGIN;
import static net.dungeonrealms.map.AtlasLayout.TOOL_GAP;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.Vec3;
import net.dungeonrealms.map.AtlasLayout.Rect;
import net.dungeonrealms.map.AtlasMenus.Drawer;
import net.dungeonrealms.map.AtlasTheme.Icon;
import net.dungeonrealms.map.AtlasUi.Hitbox;

/** The fullscreen atlas, with on-demand search, map tools, and a destination inspector. */
final class MapScreen extends Screen {
    private static final long TOAST_DURATION = 2_500_000_000L;
    private static final String MAP_KEY = "key.dungeonrealmsmap.open_map";
    private static final String CLEAR_WAYPOINT_KEY = "key.dungeonrealmsmap.clear_waypoint";
    private static final Pattern TERRITORY_TIER = Pattern.compile("^Tier ([1-5]) guild territory\\b");
    private static final Tool[] NAVIGATION = {Tool.ZOOM_OUT, Tool.ZOOM_IN, Tool.FIT, Tool.LOCATE, Tool.HELP};

    private final MapController controller;
    private final AtlasViewport canvas = new AtlasViewport();
    private final AtlasLootView loot = new AtlasLootView();
    private final AtlasUi ui = new AtlasUi();
    private final List<Hitbox> actions = ui.actions();
    private final Runnable[] toolActions = new Runnable[Tool.values().length];
    private AtlasLayout chromeLayout;
    private MapPack pack;
    private MapPack.Layer layer;
    private boolean cameraInitialized;
    private boolean followingPlayer = true;
    private MapPack.Feature selectedFeature;
    private String selectedWaypointId;
    private AtlasSearch.Coordinates coordinateTarget;

    private EditBox searchBox;
    private String query = "";
    private final AtlasSearchPane searchPane;
    private boolean searchOpen;

    private Drawer drawer = Drawer.CLOSED;
    private int drawerScroll;
    private int maxDrawerScroll;
    private final AtlasMenus menus;
    private DetailBody detailBody;
    private int lootListScroll;
    private int keyboardAction = -1;
    private String notice;
    private long noticeUntil;
    private boolean helpOpen;
    private boolean temporaryKeyHeld;
    private boolean clearKeyHeld;
    private double rulerZoom = Double.NaN;
    private int rulerWidth;
    private int rulerPanelWidth;
    private String rulerLabel;
    private int readoutX;
    private int readoutZ;
    private String readoutLabel;

    MapScreen(MapController controller) {
        super(Component.literal("DungeonRealms Atlas"));
        this.controller = controller;
        menus = new AtlasMenus(controller, ui, this::chooseWorld, this::chooseDungeonView, this::followDungeonFloor,
                this::focusPin, this::newCenterPin, this::openRouteColor);
        searchPane = new AtlasSearchPane(ui, this::selectResult, this::jumpToCoordinates,
                () -> setInitialFocus(searchBox));
        for (Tool tool : Tool.values()) {
            toolActions[tool.ordinal()] = () -> tool.action.accept(this);
        }
    }

    @Override
    protected void init() {
        invalidateHitboxes();
        canvas.setViewport(FRAME, FRAME, width - FRAME, height - FRAME);
        synchronizeLayer();
        Rect field = layout().search();
        int boxWidth = Math.max(1, field.width() - 36);
        int boxHeight = field.height() - 7;
        int boxLeft = field.left() + 23;
        int boxTop = field.top() + 6;
        if (searchBox == null) {
            searchBox = new EditBox(font, boxLeft, boxTop, boxWidth, boxHeight, Component.literal("Search the atlas"));
            searchBox.setBordered(false);
            searchBox.setTextColor(AtlasTheme.TEXT);
            searchBox.setMaxLength(512);
            searchBox.setValue(query);
            searchBox.setResponder(value -> {
                suspendFollowing();
                query = value;
                searchOpen = true;
                if (drawer != Drawer.CLOSED && drawer != Drawer.DETAIL) {
                    setDrawer(Drawer.CLOSED);
                }
                refreshSearch();
                invalidateHitboxes();
            });
        }
        positionSearchBox(field);
        addRenderableWidget(searchBox);
    }

    private void positionSearchBox(Rect field) {
        searchBox.setRectangle(Math.max(1, field.width() - 36), field.height() - 7, field.left() + 23,
                field.top() + 6);
        searchBox.setHint(Component.literal(field.width() >= 150 ? "Find places or coordinates" : "Find on map")
                .withColor(AtlasTheme.MUTED & 0xffffff));
    }

    @Override
    protected void repositionElements() {
        boolean focused = searchBox != null && getFocused() == searchBox;
        super.repositionElements();
        if (focused) {
            setInitialFocus(searchBox);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        if (searchOpen && searchPane.usesNearbyOrder()) {
            searchPane.updateOrigin(searchOrigin());
        }
    }

    /** Text editing stays exclusive. The waypoint editor is a separate screen. */
    boolean allowsMovement() {
        return searchBox == null || getFocused() != searchBox && !searchBox.isFocused();
    }

    @Override
    public void removed() {
        rememberCamera();
        canvas.cancelDrag();
        controller.renderer().clearFullscreenLayout();
        invalidateHitboxes();
        searchOpen = false;
        temporaryKeyHeld = false;
        clearKeyHeld = false;
        clearFocus();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // Terrain fills the atlas workspace.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        synchronizeLayer();
        canvas.advance();
        MapController.PlayerPosition player = renderedPlayer();
        boolean liveFollowing = followingPlayer && player != null;
        if (liveFollowing) {
            canvas.follow(player.x(), player.z());
        }
        ui.beginFrame(font, mouseX, mouseY, keyboardAction);

        AtlasLayout chrome = layout();
        Rect searchPanel = searchBounds(chrome);
        Rect drawerPanel = drawerBounds(chrome);
        Rect helpPanel = helpBounds(chrome);
        MapView view = canvas.view();
        boolean pointerOnMap = view.contains(mouseX, mouseY) && !chrome.covers(mouseX, mouseY)
                && !contains(searchPanel, mouseX, mouseY) && !contains(drawerPanel, mouseX, mouseY)
                && !contains(helpPanel, mouseX, mouseY);

        graphics.fill(0, 0, width, height, AtlasTheme.VOID);
        if (layer == null) {
            graphics.centeredText(font, "Loading atlas...", width / 2, height / 2, AtlasTheme.MUTED);
        } else {
            String selectedId = selectedFeature == null ? selectedWaypointId : selectedFeature.id();
            double hoverX = pointerOnMap && !canvas.dragging() ? mouseX : Double.NaN;
            double hoverY = pointerOnMap && !canvas.dragging() ? mouseY : Double.NaN;
            controller.renderer().render(graphics, pack, layer, controller.state(), view, false, selectedId,
                    controller.highlightedRoute(), controller.state().labels(), hoverX, hoverY,
                    chrome.occlusions(searchPanel, drawerPanel, helpPanel, AtlasLayout.playerMask(view, player)));
            if (player != null) {
                MapRenderer.drawPlayer(graphics, view, player);
            }
            drawCoordinateTarget(graphics, view);
        }

        graphics.nextStratum();
        graphics.outline(FRAME - 1, FRAME - 1, width - 2 * FRAME + 2, height - 2 * FRAME + 2, AtlasTheme.LINE);
        drawTop(graphics, chrome, mouseX, mouseY);
        drawBottom(graphics, chrome, view, pointerOnMap, liveFollowing, mouseX, mouseY);
        searchPane.draw(graphics, font, searchPanel);
        drawDrawer(graphics, drawerPanel, mouseX, mouseY);
        drawHelp(graphics, helpPanel);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);

        if (layer != null && pointerOnMap && !canvas.dragging()) {
            findMapHover(view, player, mouseX, mouseY);
        }
        ui.drawHint(graphics, width, height);
        ui.finishFrame();
    }

    private AtlasLayout layout() {
        boolean dungeonFloors = layer != null && layer.dungeonView() != null;
        if (chromeLayout == null || !chromeLayout.fits(width, height, dungeonFloors)) {
            chromeLayout = new AtlasLayout(width, height, dungeonFloors);
        }
        return chromeLayout;
    }

    private void drawTop(GuiGraphicsExtractor graphics, AtlasLayout chrome, int mouseX, int mouseY) {
        drawWorldButton(graphics, chrome.worlds(), mouseX, mouseY);
        if (chrome.floors() != null) {
            drawFloorButton(graphics, chrome.floors());
        }
        Rect field = chrome.search();
        boolean focused = searchOpen || searchBox.isFocused();
        AtlasTheme.control(graphics, field.left(), field.top(), field.width(), field.height(),
                field.contains(mouseX, mouseY) && (drawer != Drawer.DETAIL || focused), focused);
        AtlasTheme.icon(graphics, Icon.SEARCH, field.left() + 11, field.centerY(),
                focused ? AtlasTheme.GOLD : AtlasTheme.MUTED);
        ui.register(field, Tool.SEARCH.label, toolAction(Tool.SEARCH));
        if (!query.isBlank()) {
            Rect clear = chrome.clearSearch();
            boolean hover = ui.register(clear, Tool.CLEAR_SEARCH.label, toolAction(Tool.CLEAR_SEARCH));
            AtlasTheme.icon(graphics, Icon.CLOSE, clear.centerX(), clear.centerY(),
                    hover ? AtlasTheme.GOLD : AtlasTheme.MUTED);
        }

        drawTool(graphics, chrome.filters(), Tool.FILTERS, chrome.labeled(), drawer == Drawer.FILTERS);
        drawTool(graphics, chrome.pins(), Tool.PINS, chrome.labeled(), drawer == Drawer.PINS);
        drawTool(graphics, chrome.settings(), Tool.SETTINGS, chrome.labeled(), drawer == Drawer.SETTINGS);
        drawTool(graphics, chrome.close(), Tool.CLOSE_ATLAS, false, false);
    }

    private void drawWorldButton(GuiGraphicsExtractor graphics, Rect plate, int mouseX, int mouseY) {
        String name = layer == null ? "Worlds" : layer.name();
        boolean hover = ui.register(plate, Tool.WORLDS.label, toolAction(Tool.WORLDS));
        AtlasTheme.control(graphics, plate.left(), plate.top(), plate.width(), plate.height(), hover,
                drawer == Drawer.WORLDS);
        AtlasTheme.icon(graphics, Icon.MAP, plate.left() + 10, plate.centerY(), AtlasTheme.GOLD);
        ui.text(graphics, name, plate.left() + 20, ui.middleText(plate), plate.width() - 32, AtlasTheme.TEXT);
        AtlasTheme.icon(graphics, Icon.CHEVRON, plate.right() - 7, plate.centerY(), AtlasTheme.MUTED);
        if (plate.contains(mouseX, mouseY)) {
            ui.hint("Map worlds and packs", layer == null ? "" : layer.name());
        }
    }

    private void drawFloorButton(GuiGraphicsExtractor graphics, Rect plate) {
        String label = layer.dungeonView().label();
        boolean hover = ui.register(plate, Tool.FLOORS.label, toolAction(Tool.FLOORS));
        AtlasTheme.control(graphics, plate.left(), plate.top(), plate.width(), plate.height(), hover,
                drawer == Drawer.FLOORS);
        AtlasTheme.icon(graphics, Icon.LAYERS, plate.left() + 10, plate.centerY(), AtlasTheme.GOLD);
        if (plate.width() > CONTROL) {
            ui.text(graphics, label, plate.left() + 20, ui.middleText(plate), plate.width() - 32, AtlasTheme.TEXT);
            AtlasTheme.icon(graphics, Icon.CHEVRON, plate.right() - 7, plate.centerY(), AtlasTheme.MUTED);
        }
        if (hover) {
            ui.hint(Tool.FLOORS.label, label);
        }
    }

    private void drawBottom(GuiGraphicsExtractor graphics, AtlasLayout chrome, MapView view, boolean pointerOnMap,
                            boolean liveFollowing, int mouseX, int mouseY) {
        Rect tools = chrome.navigation();
        Rect north = chrome.navigationControl(0);
        AtlasTheme.panel(graphics, north.left(), north.top(), north.width(), north.height());
        AtlasTheme.icon(graphics, Icon.NORTH, north.centerX(), north.top() + 7, AtlasTheme.GOLD);
        graphics.centeredText(font, "N", north.centerX(), north.top() + 11, AtlasTheme.TEXT);

        for (int index = 0; index < NAVIGATION.length; index++) {
            Tool tool = NAVIGATION[index];
            Rect control = chrome.navigationControl(index + 1);
            boolean selected = tool == Tool.LOCATE && liveFollowing || tool == Tool.HELP && helpOpen;
            drawTool(graphics, control, tool, false, selected);
            if (tool == Tool.LOCATE && liveFollowing && control.contains(mouseX, mouseY)) {
                ui.hint("Following player");
            }
        }

        if (layer != null) {
            drawScale(graphics, view, tools.left(), tools.top() - 8);
            drawCoordinateReadout(graphics, chrome.footer(), view, pointerOnMap, mouseX, mouseY);
        }
        String message = System.nanoTime() < noticeUntil ? notice : controller.status();
        if (message != null && !message.isBlank()) {
            int free = width - tools.right() - chrome.footer().width() - 2 * MARGIN;
            int statusWidth = Math.min(free, font.width(message) + 16);
            int x = tools.right() + 6;
            int y = tools.top() + 2;
            if (statusWidth < 70) {
                statusWidth = Math.min(width - 2 * MARGIN, font.width(message) + 16);
                x = width - MARGIN - statusWidth;
                y -= 21;
            }
            AtlasTheme.panel(graphics, x, y, statusWidth, 16);
            ui.text(graphics, message, x + 8, y + 4, statusWidth - 14, AtlasTheme.TEXT);
        }
    }

    private void drawTool(GuiGraphicsExtractor graphics, Rect rect, Tool tool, boolean labeled, boolean selected) {
        ui.button(graphics, rect, tool.label, tool.icon, labeled, selected, false, toolAction(tool));
    }

    private Runnable toolAction(Tool tool) {
        return toolActions[tool.ordinal()];
    }

    private void drawScale(GuiGraphicsExtractor graphics, MapView view, int x, int baseline) {
        if (rulerZoom != view.zoom()) {
            rulerZoom = view.zoom();
            double power = Math.pow(10, Math.floor(Math.log10(70.0 / rulerZoom)));
            double raw = 70.0 / rulerZoom / power;
            int blocks = Math.max(1, (int) Math.round((raw >= 5 ? 5 : raw >= 2 ? 2 : 1) * power));
            rulerWidth = Math.max(1, (int) Math.round(blocks * rulerZoom));
            rulerLabel = blocks + " blocks";
            rulerPanelWidth = Math.max(rulerWidth, font.width(rulerLabel)) + 12;
        }
        AtlasTheme.chamfer(graphics, x, baseline - 15, rulerPanelWidth, 18, AtlasTheme.PANEL);
        graphics.text(font, rulerLabel, x + 6, baseline - 12, AtlasTheme.TEXT, false);
        int leftTick = x + 6;
        int rightTick = leftTick + rulerWidth;
        graphics.fill(leftTick, baseline, rightTick + 1, baseline + 1, AtlasTheme.GOLD);
        graphics.fill(leftTick, baseline - 3, leftTick + 1, baseline, AtlasTheme.GOLD);
        graphics.fill(rightTick, baseline - 3, rightTick + 1, baseline, AtlasTheme.GOLD);
    }

    private void drawCoordinateReadout(GuiGraphicsExtractor graphics, Rect footer, MapView view, boolean pointerOnMap,
                                       int mouseX, int mouseY) {
        double x = pointerOnMap ? view.worldX(mouseX, mouseY) : view.centerX();
        double z = pointerOnMap ? view.worldZ(mouseX, mouseY) : view.centerZ();
        int blockX = (int) Math.floor(x);
        int blockZ = (int) Math.floor(z);
        if (readoutLabel == null || readoutX != blockX || readoutZ != blockZ) {
            readoutX = blockX;
            readoutZ = blockZ;
            readoutLabel = AtlasUi.location(blockX, null, blockZ);
        }
        AtlasTheme.panel(graphics, footer.left(), footer.top(), footer.width(), footer.height());
        ui.text(graphics, readoutLabel, footer.left() + 7, ui.middleText(footer), footer.width() - 14, AtlasTheme.TEXT);
    }

    private Rect searchBounds(AtlasLayout chrome) {
        return searchOpen ? searchPane.bounds(chrome, width, height) : null;
    }

    private Rect drawerBounds(AtlasLayout chrome) {
        if (drawer == Drawer.CLOSED) {
            return null;
        }
        int availableHeight = height - chrome.overlayTop() - FOOTER;
        if (availableHeight < 43) {
            return null;
        }
        if (drawer == Drawer.WORLDS || drawer == Drawer.FLOORS) {
            if (drawer == Drawer.FLOORS && chrome.floors() == null) {
                return null;
            }
            int panelWidth = Math.min(181, width - 2 * MARGIN);
            int panelHeight = Math.min(availableHeight, 29 + menus.contentHeight(drawer, layer) + 4);
            int left = drawer == Drawer.WORLDS ? MARGIN
                    : Math.min(chrome.floors().left(), width - MARGIN - panelWidth);
            return new Rect(left, chrome.overlayTop(), panelWidth, panelHeight);
        }
        boolean lootDetails = drawer == Drawer.DETAIL && AtlasLootView.supports(selectedFeature);
        int desiredWidth = lootDetails ? Math.clamp((int) (width * 0.47), 163, 232)
                : Math.clamp((int) (width * 0.44), 143, 205);
        int panelWidth = Math.min(width - 2 * MARGIN, desiredWidth);
        int panelHeight = drawer == Drawer.DETAIL ? detailHeight(availableHeight, panelWidth)
                : Math.min(availableHeight, 29 + menus.contentHeight(drawer, layer) + 4);
        return new Rect(width - MARGIN - panelWidth, chrome.overlayTop(), panelWidth, panelHeight);
    }

    private int detailHeight(int available, int panelWidth) {
        if (AtlasLootView.supports(selectedFeature)) {
            MapPack.Point point = (MapPack.Point) selectedFeature;
            int footer = lootFooter(panelWidth);
            int header = loot.gear() == null ? AtlasLootView.LIST_HEADER : AtlasLootView.STATS_HEADER;
            int content = loot.contentHeight(font, point, panelWidth - 16, filteredLoot(point));
            return Math.min(available, Math.min(272, header + content + footer));
        }
        int height = coordinateTarget == null ? 104 : 85;
        if (selectedFeature != null) {
            height += body(selectedFeature, panelWidth - 18).height();
        }
        return Math.min(available, Math.min(height, 172));
    }

    private void drawDrawer(GuiGraphicsExtractor graphics, Rect panel, int mouseX, int mouseY) {
        if (panel == null) {
            maxDrawerScroll = 0;
            return;
        }
        ui.block(panel);
        AtlasTheme.panel(graphics, panel.left(), panel.top(), panel.width(), panel.height());
        if (drawer == Drawer.DETAIL) {
            drawDetails(graphics, panel, mouseX, mouseY);
        } else {
            panelHeading(graphics, panel, drawer.label, mouseX, mouseY);
            maxDrawerScroll = menus.maxScroll(drawer, layer, panel);
            drawerScroll = Math.clamp(drawerScroll, 0, maxDrawerScroll);
            menus.draw(graphics, font, pack, layer, drawer, panel, drawerScroll, maxDrawerScroll, mouseX, mouseY);
        }
    }

    private void panelHeading(GuiGraphicsExtractor graphics, Rect panel, String label, int mouseX, int mouseY) {
        ui.title(graphics, label, panel.left() + 9, panel.top() + 9, panel.width() - 34, AtlasTheme.TEXT);
        closeDrawerButton(graphics, panel, mouseX, mouseY);
        AtlasTheme.hairline(graphics, panel.left() + 7, panel.top() + 24, panel.width() - 14);
    }

    private void closeDrawerButton(GuiGraphicsExtractor graphics, Rect panel, int mouseX, int mouseY) {
        Rect close = new Rect(panel.right() - 20, panel.top() + 5, 14, 14);
        drawTool(graphics, close, Tool.CLOSE_PANEL, false, false);
    }

    private void drawDetails(GuiGraphicsExtractor graphics, Rect panel, int mouseX, int mouseY) {
        MapState.Waypoint pin = selectedPin();
        MapPack.Feature feature = selectedFeature;
        if (AtlasLootView.supports(feature)) {
            drawLootDetails(graphics, panel, (MapPack.Point) feature, mouseX, mouseY);
            return;
        }
        if (pin == null && feature == null && coordinateTarget == null) {
            setDrawer(Drawer.CLOSED);
            return;
        }
        closeDrawerButton(graphics, panel, mouseX, mouseY);
        int left = panel.left() + 9;
        int right = panel.right() - 8;
        int stripe = pin != null ? pin.color()
                : feature != null ? AtlasTheme.featureColor(layer, feature) : AtlasTheme.GOLD;
        if (stripe == 0) {
            stripe = AtlasTheme.GOLD;
        }

        boolean temporary = pin != null && MapState.isTemporary(pin.id());
        boolean death = pin != null && MapState.isDeathWaypoint(pin.id());
        String kind = death ? "DEATH WAYPOINT" : pin != null ? "WAYPOINT" : feature != null
                ? AtlasSearch.categoryName(layer, feature).toUpperCase(Locale.ROOT) : "MAP COORDINATES";
        String name = pin != null ? pin.name() : feature != null ? feature.name() : null;
        String title = name == null ? "New destination" : name;
        String icon = pin != null ? pin.icon() : feature != null ? feature.icon() : null;
        if (icon != null) {
            controller.renderer().drawLegendIcon(graphics, pack, layer, icon, stripe, left + 5, panel.top() + 11, 11);
        } else {
            AtlasTheme.icon(graphics, Icon.TARGET, left + 5, panel.top() + 11, stripe);
        }
        ui.text(graphics, kind, left + 14, panel.top() + 8, panel.width() - 44, stripe);
        ui.title(graphics, title, left, panel.top() + 25, right - left, AtlasTheme.TEXT);
        if (font.width(title) > right - left && mouseY >= panel.top() + 21 && mouseY < panel.top() + 35
                && mouseX >= left && mouseX < right) {
            ui.hint(title);
        }

        AtlasSearch.Coordinates target = pin != null
                ? new AtlasSearch.Coordinates(pin.x(), pin.y(), pin.z())
                : feature != null ? position(feature) : coordinateTarget;
        ui.text(graphics, AtlasUi.location(target.x(), target.y(), target.z()), left, panel.top() + 40,
                right - left - 20, AtlasTheme.CYAN);
        ui.button(graphics, new Rect(right - 15, panel.top() + 36, 15, 15), "Copy coordinates", Icon.COPY,
                false, false, false, () -> copyCoordinates(target, feature, name));

        int primaryY = panel.bottom() - 24;
        Rect primary = new Rect(left, primaryY, right - left, CONTROL);
        Rect secondary = pin == null && feature == null ? null : new Rect(left, primaryY - 20, right - left, 16);
        int descriptionBottom = secondary == null ? primary.top() - 4 : secondary.top() - 3;
        drawDescription(graphics, panel, feature, panel.top() + 55, descriptionBottom, mouseX, mouseY);

        if (temporary) {
            ui.button(graphics, primary, "Save waypoint", Icon.PIN, true, false, true, () -> openEditor(pin, true));
            ui.button(graphics, secondary, "Clear temporary waypoint", Icon.CLOSE, true, false, false,
                    this::clearNavigation);
        } else if (pin != null) {
            boolean active = isActive(pin.id());
            navigationButton(graphics, primary, active, () -> activatePin(pin), mouseX, mouseY);
            drawSecondary(graphics, secondary, "Edit", Icon.PIN, false, () -> openEditor(pin, true),
                    "Remove", Icon.CLOSE, false, () -> removePin(pin), mouseX, mouseY);
        } else if (feature != null) {
            drawFeatureActions(graphics, primary, secondary, feature, mouseX, mouseY);
        } else {
            ui.button(graphics, primary, "Create waypoint", Icon.PIN, true, false, true,
                    () -> newPin(target.x(), target.y(), target.z(), false));
        }
    }

    private void drawLootDetails(GuiGraphicsExtractor graphics, Rect panel, MapPack.Point point,
                                 int mouseX, int mouseY) {
        closeDrawerButton(graphics, panel, mouseX, mouseY);
        int left = panel.left() + 8;
        int right = panel.right() - 8;
        int bodyTop;
        MapPack.GearDrop gear = loot.gear();
        if (gear == null) {
            drawLootSiteHeading(graphics, panel, point, mouseX, mouseY);
            bodyTop = panel.top() + AtlasLootView.LIST_HEADER;
        } else {
            drawLootItemHeading(graphics, panel, point, gear, mouseX, mouseY);
            bodyTop = panel.top() + AtlasLootView.STATS_HEADER;
        }
        int footer = lootFooter(panel.width());
        int bodyBottom = panel.bottom() - footer;
        int contentWidth = right - left;
        boolean hidden = filteredLoot(point);
        int contentHeight = loot.contentHeight(font, point, contentWidth, hidden);
        maxDrawerScroll = Math.max(0, contentHeight - Math.max(0, bodyBottom - bodyTop));
        drawerScroll = Math.clamp(drawerScroll, 0, maxDrawerScroll);
        if (bodyBottom > bodyTop) {
            AtlasTheme.hairline(graphics, left, bodyTop - 2, contentWidth);
            loot.draw(graphics, font, point, left, bodyTop, contentWidth, bodyBottom, drawerScroll, hidden,
                    (x, y, wide, tall, label, action) ->
                            ui.register(new Rect(x, y, wide, tall), label, action),
                    this::inspectLoot, this::toggleOtherLoot);
            AtlasUi.scrollThumb(graphics, panel.right() - 4, bodyTop, bodyBottom, drawerScroll, maxDrawerScroll);
        }
        drawLootActions(graphics, panel, point, left, right, footer, mouseX, mouseY);
    }

    private void drawLootSiteHeading(GuiGraphicsExtractor graphics, Rect panel, MapPack.Point point,
                                     int mouseX, int mouseY) {
        int left = panel.left() + 9;
        int right = panel.right() - 8;
        int top = panel.top();
        int accent = AtlasTheme.featureColor(layer, point);
        controller.renderer().drawLegendIcon(graphics, pack, layer, point.icon(), accent, left + 5, top + 9, 11);
        String category = AtlasSearch.categoryName(layer, point).toUpperCase(Locale.ROOT);
        MapState.Waypoint saved = controller.state().savedWaypoint(layer, MapState.featureWaypointId(point.id()));
        int categoryWidth = panel.width() - (saved == null ? 49 : 67);
        Integer level = AtlasEliteLevels.level(layer, point);
        if (level != null) {
            String label = "Lv. " + level;
            int levelWidth = font.width(label);
            int levelX = left + 14 + categoryWidth - levelWidth;
            ui.text(graphics, label, levelX, top + 6, levelWidth, AtlasTheme.CYAN);
            categoryWidth -= levelWidth + 7;
            if (font.width(category) > categoryWidth) {
                category = "ELITE";
            }
        }
        ui.text(graphics, category, left + 14, top + 6, categoryWidth, accent);
        if (saved != null) {
            Rect manage = new Rect(panel.right() - 38, top + 5, 14, 14);
            ui.button(graphics, manage, "Manage waypoint", Icon.SETTINGS,
                    false, false, false, () -> selectPin(saved));
        }
        ui.title(graphics, point.name(), left, top + 19, right - left, AtlasTheme.TEXT);
        if (font.width(point.name()) > right - left - 3 && mouseX >= left && mouseX < right
                && mouseY >= top + 16 && mouseY < top + 29) {
            ui.hint(point.name());
        }

        AtlasSearch.Coordinates target = position(point);
        ui.text(graphics, AtlasUi.location(target.x(), target.y(), target.z()), left, top + 30,
                right - left - 20, AtlasTheme.CYAN);
        ui.button(graphics, new Rect(right - 15, top + 25, 15, 15), "Copy coordinates", Icon.COPY,
                false, false, false, () -> copyCoordinates(target, point, point.name()));
    }

    private void drawLootItemHeading(GuiGraphicsExtractor graphics, Rect panel, MapPack.Point point,
                                     MapPack.GearDrop gear, int mouseX, int mouseY) {
        int left = panel.left() + 8;
        int right = panel.right() - 8;
        int top = panel.top();
        Rect back = new Rect(left, top + 5, 77, 14);
        drawTool(graphics, back, Tool.BACK_TO_LOOT, true, false);
        ui.text(graphics, point.name(), back.right() + 5, top + 8, right - back.right() - 23, AtlasTheme.MUTED);

        AtlasTheme.chamfer(graphics, left + 1, top + 24, 21, 21, AtlasTheme.INK);
        loot.drawItem(graphics, gear, left + 4, top + 27);
        int label = left + 26;
        ui.title(graphics, gear.name(), label, top + 25, right - label, AtlasTheme.TEXT);
        String context = loot.gearLevel();
        ui.text(graphics, context, label, top + 38, right - label, AtlasTheme.CYAN);
        if (mouseX >= label && mouseX < right && mouseY >= top + 22 && mouseY < top + 47) {
            if (font.width(gear.name()) > right - label - 3) {
                ui.hint(gear.name());
            } else if (font.width(context) > right - label) {
                ui.hint(context);
            }
        }
    }

    private int lootFooter(int panelWidth) {
        return height <= 215 || panelWidth < 172 ? 25 : 47;
    }

    private boolean filteredLoot(MapPack.Point point) {
        return AtlasSearch.hidden(layer, point, controller.state());
    }

    private void drawLootActions(GuiGraphicsExtractor graphics, Rect panel, MapPack.Point point,
                                 int left, int right, int footer, int mouseX, int mouseY) {
        int y = panel.bottom() - 23;
        if (footer > 25) {
            Rect primary = new Rect(left, y, right - left, CONTROL);
            Rect secondary = new Rect(left, y - 20, right - left, 16);
            drawFeatureActions(graphics, primary, secondary, point, mouseX, mouseY);
            return;
        }
        MapState state = controller.state();
        Rect favorite = new Rect(left, y, CONTROL, CONTROL);
        Rect done = new Rect(favorite.right() + TOOL_GAP, y, CONTROL, CONTROL);
        int navLeft = done.right() + TOOL_GAP;
        ui.button(graphics, favorite, "Favorite", Icon.STAR, false, state.favorite(layer, point.id()), false,
                () -> state.toggleFavorite(layer, point.id()));
        ui.button(graphics, done, "Done", Icon.CHECK, false, state.completed(layer, point.id()), false,
                () -> state.toggleCompleted(layer, point.id()));
        drawFeatureNavigation(graphics, new Rect(navLeft, y, right - navLeft, CONTROL), point, mouseX, mouseY);
    }

    private void drawFeatureActions(GuiGraphicsExtractor graphics, Rect primary, Rect secondary,
                                    MapPack.Feature feature, int mouseX, int mouseY) {
        MapState state = controller.state();
        drawFeatureNavigation(graphics, primary, feature, mouseX, mouseY);
        drawSecondary(graphics, secondary, "Favorite", Icon.STAR, state.favorite(layer, feature.id()),
                () -> state.toggleFavorite(layer, feature.id()),
                "Done", Icon.CHECK, state.completed(layer, feature.id()),
                () -> state.toggleCompleted(layer, feature.id()), mouseX, mouseY);
    }

    private void drawFeatureNavigation(GuiGraphicsExtractor graphics, Rect primary, MapPack.Feature feature,
                                       int mouseX, int mouseY) {
        if (feature instanceof MapPack.Route) {
            boolean tracked = feature.id().equals(controller.highlightedRoute());
            ui.button(graphics, primary, tracked ? "Stop tracking" : "Track route", Icon.ROUTE, true, tracked,
                    !tracked, () -> toggleRoute(feature.id()));
        } else {
            boolean active = isActive(MapState.featureWaypointId(feature.id()));
            navigationButton(graphics, primary, active, () -> setFeaturePin(feature, shiftHeld()), mouseX, mouseY);
        }
    }

    private void inspectLoot(MapPack.GearDrop gear) {
        if (gear == null) {
            drawerScroll = lootListScroll;
        } else {
            lootListScroll = drawerScroll;
            drawerScroll = 0;
        }
        loot.inspect(gear);
        keyboardAction = -1;
    }

    private void toggleOtherLoot() {
        if (loot.toggleOther()) {
            drawerScroll += 16;
        }
        keyboardAction = -1;
    }

    private void drawDescription(GuiGraphicsExtractor graphics, Rect panel, MapPack.Feature feature,
                                 int top, int bottom, int mouseX, int mouseY) {
        if (feature == null || bottom - top < 9) {
            maxDrawerScroll = 0;
            return;
        }
        int left = panel.left() + 9;
        int available = panel.width() - 18;
        DetailBody content = body(feature, available);
        maxDrawerScroll = Math.max(0, content.height() - (bottom - top));
        drawerScroll = Math.clamp(drawerScroll, 0, maxDrawerScroll);
        graphics.enableScissor(left, top, panel.right() - 8, bottom);
        int y = top - drawerScroll;
        for (FormattedCharSequence line : content.warning()) {
            graphics.text(font, line, left, y, AtlasTheme.GOLD, false);
            y += 10;
        }
        if (!content.warning().isEmpty() && !content.lines().isEmpty()) {
            y += 4;
        }
        for (FormattedCharSequence line : content.lines()) {
            if (y >= bottom) {
                break;
            }
            if (y >= top - font.lineHeight) {
                graphics.text(font, line, left, y, AtlasTheme.MUTED, false);
            }
            y += 10;
        }
        graphics.disableScissor();
        AtlasUi.scrollThumb(graphics, panel.right() - 5, top, bottom, drawerScroll, maxDrawerScroll);
        if (maxDrawerScroll > 0 && mouseX >= left && mouseX < panel.right() - 7 && mouseY >= top && mouseY < bottom) {
            ui.hint("Scroll to read more");
        }
    }

    private DetailBody body(MapPack.Feature feature, int width) {
        boolean hidden = AtlasSearch.hidden(layer, feature, controller.state());
        if (detailBody != null && detailBody.feature() == feature && detailBody.width() == width
                && detailBody.hidden() == hidden) {
            return detailBody;
        }
        String description = feature.description();
        if (AtlasSearch.categoryName(layer, feature).equalsIgnoreCase(description)) {
            description = "";
        }
        List<FormattedCharSequence> warning = hidden
                ? font.split(Component.literal("Filtered category. Preview shown."), width) : List.of();
        List<FormattedCharSequence> lines = new ArrayList<>();
        if (feature instanceof MapPack.Region && layer.isPublicTerritoryCategory(feature.category())) {
            var tier = TERRITORY_TIER.matcher(description);
            if (tier.find()) {
                // The published dungeon tier bands are 0–10, 20–30, 40–50, 60–70, and 80–90.
                int averageLevel = (Integer.parseInt(tier.group(1)) - 1) * 20 + 5;
                lines.addAll(font.split(Component.literal("Average level: " + averageLevel + " (est.)")
                        .withStyle(style -> style.withColor(AtlasTheme.CYAN & 0xffffff).withBold(true)), width));
            }
        }
        if (!description.isBlank()) {
            lines.addAll(font.split(Component.literal(description), width));
        }
        detailBody = new DetailBody(feature, width, hidden, warning, List.copyOf(lines));
        return detailBody;
    }

    private void navigationButton(GuiGraphicsExtractor graphics, Rect primary, boolean active, Runnable start,
                                  int mouseX, int mouseY) {
        ui.button(graphics, primary, active ? "Stop navigation" : "Navigate", Icon.TARGET, true, active, !active,
                active ? () -> controller.state().clearActive(layer) : start);
    }

    private void drawSecondary(GuiGraphicsExtractor graphics, Rect rect, String leftLabel, Icon leftIcon,
                               boolean leftSelected, Runnable leftAction, String rightLabel, Icon rightIcon,
                               boolean rightSelected, Runnable rightAction, int mouseX, int mouseY) {
        int half = (rect.width() - TOOL_GAP) / 2;
        Rect first = new Rect(rect.left(), rect.top(), half, rect.height());
        Rect second = new Rect(first.right() + TOOL_GAP, rect.top(), rect.right() - first.right() - TOOL_GAP,
                rect.height());
        ui.button(graphics, first, leftLabel, leftIcon, half >= 56, leftSelected, false, leftAction);
        ui.button(graphics, second, rightLabel, rightIcon, half >= 56, rightSelected, false, rightAction);
    }

    private boolean isActive(String id) {
        MapState.Waypoint active = controller.state().activeWaypoint(layer);
        return active != null && active.id().equals(id);
    }

    private Rect helpBounds(AtlasLayout chrome) {
        if (!helpOpen) {
            return null;
        }
        int panelWidth = Math.min(200, width - 2 * MARGIN);
        int bottom = chrome.navigation().top() - 25;
        int panelHeight = Math.min(bottom - chrome.overlayTop(), 88);
        return panelHeight < 73 ? null : new Rect(MARGIN, bottom - panelHeight, panelWidth, panelHeight);
    }

    private void drawHelp(GuiGraphicsExtractor graphics, Rect panel) {
        if (panel == null) {
            return;
        }
        ui.block(panel);
        AtlasTheme.panel(graphics, panel.left(), panel.top(), panel.width(), panel.height());
        int x = panel.left() + 8;
        int y = panel.top() + 8;
        ui.title(graphics, "Atlas controls", x, y, panel.width() - 16, AtlasTheme.TEXT);
        AtlasTheme.hairline(graphics, x, y + 13, panel.width() - 16);
        int room = panel.width() - 16;
        ui.text(graphics, "Drag to pan  /  Scroll to zoom", x, y + 20, room, AtlasTheme.MUTED);
        ui.text(graphics, "Right-click to place or edit a pin", x, y + 32, room, AtlasTheme.MUTED);
        ui.text(graphics, "Ctrl+F to search  /  F to follow", x, y + 44, room, AtlasTheme.MUTED);
        ui.text(graphics, "Shift-click to keep existing pins", x, y + 56, room, AtlasTheme.MUTED);
        KeyMapping quick = KeyMapping.get(DungeonRealmsMapClient.TEMPORARY_WAYPOINT_KEY);
        if (panel.height() >= 85 && quick != null && !quick.isUnbound()) {
            ui.text(graphics, quick.getTranslatedKeyMessage().getString() + " to place or clear a temporary pin",
                    x, y + 68, room, AtlasTheme.MUTED);
        }
    }

    private void drawCoordinateTarget(GuiGraphicsExtractor graphics, MapView view) {
        if (coordinateTarget == null) {
            return;
        }
        int x = (int) Math.round(view.screenX(coordinateTarget.x(), coordinateTarget.z()));
        int y = (int) Math.round(view.screenY(coordinateTarget.x(), coordinateTarget.z()));
        if (view.contains(x, y)) {
            AtlasTheme.chamfer(graphics, x - 8, y - 8, 17, 17, AtlasTheme.INK);
            AtlasTheme.icon(graphics, Icon.TARGET, x, y, AtlasTheme.GOLD);
        }
    }

    private void findMapHover(MapView view, MapController.PlayerPosition player, int mouseX, int mouseY) {
        MapRenderer renderer = controller.renderer();
        MapState.Waypoint pin = renderer.hitPin(layer, controller.state(), view, mouseX, mouseY);
        MapPack.Feature feature = pin == null
                ? renderer.hitFeature(layer, controller.state(), view, mouseX, mouseY) : waypointLootPoint(pin);
        if (feature != null) {
            String kind = AtlasSearch.categoryName(layer, feature);
            AtlasSearch.Coordinates target = position(feature);
            String distance = distanceLabel(player, target.x(), target.z());
            boolean hasCaption = pin == null ? renderer.hasVisibleCaption(feature) : renderer.hasVisibleCaption(pin);
            ui.hint(hasCaption ? kind : feature.name(), hasCaption ? distance : metadata(kind, distance));
        } else if (pin != null) {
            String distance = distanceLabel(player, pin.x(), pin.z());
            if (MapState.isTemporary(pin.id())) {
                ui.hint(pin.name(), distance);
            } else {
                String kind = isActive(pin.id()) ? "Active waypoint" : "Saved waypoint";
                boolean hasCaption = renderer.hasVisibleCaption(pin);
                ui.hint(hasCaption ? kind : pin.name(), hasCaption ? distance : metadata(kind, distance));
            }
        }
    }

    private static String distanceLabel(MapController.PlayerPosition player, double x, double z) {
        if (player == null) {
            return "";
        }
        long blocks = Math.round(Math.hypot(x - player.x(), z - player.z()));
        return blocks + (blocks == 1 ? " block" : " blocks");
    }

    private static String metadata(String category, String distance) {
        return distance.isEmpty() ? category : category + "  /  " + distance;
    }

    private void openSearch() {
        suspendFollowing();
        if (searchOpen) {
            setInitialFocus(searchBox);
            return;
        }
        if (drawer == Drawer.DETAIL) {
            clearSelection();
        }
        setDrawer(Drawer.CLOSED);
        helpOpen = false;
        searchOpen = true;
        refreshSearch();
        invalidateHitboxes();
        setInitialFocus(searchBox);
    }

    private void closeSearch() {
        if (searchOpen) {
            searchOpen = false;
            invalidateHitboxes();
        }
        if (searchBox != null && getFocused() == searchBox) {
            clearFocus();
        }
        if (searchBox != null && searchBox.isFocused()) {
            searchBox.setFocused(false);
        }
    }

    private void clearSearch() {
        openSearch();
        searchBox.setValue("");
    }

    private void toggleHelp() {
        closeSearch();
        setDrawer(Drawer.CLOSED);
        helpOpen = !helpOpen;
    }

    private void closePanel() {
        if (drawer == Drawer.DETAIL) {
            clearSelection();
        }
        setDrawer(Drawer.CLOSED);
    }

    private void refreshSearch() {
        searchPane.refresh(layer, controller.state(), query, searchOrigin());
    }

    private AtlasSearch.Origin searchOrigin() {
        MapController.PlayerPosition player = controller.player();
        return player == null ? null : new AtlasSearch.Origin(controller.liveLayer(), player.x(), player.z());
    }

    private void selectResult(AtlasSearch.Match result) {
        if (result.layer() != layer) {
            MapPack.Layer destination = result.layer();
            if (destination.isDungeonInstance() && destination.dungeonView() != null) {
                controller.selectDungeonView(destination.id());
            } else {
                controller.selectLayer(destination.id());
            }
            synchronizeLayer();
        }
        closeSearch();
        if (result.label() != null) {
            clearSelection();
            setDrawer(Drawer.CLOSED);
            MapPack.Label label = result.label();
            moveTo(label.x(), label.z(), nearbyZoom());
            showNotice(label.name());
            return;
        }
        selectFeature(result.feature());
        MapPack.Feature feature = result.feature();
        if (feature instanceof MapPack.Point point) {
            MapPack.Category category = layer.category(point.category());
            double zoom = Math.max(canvas.markerZoom(), category == null ? 0 : category.minZoom());
            moveTo(point.x(), point.z(), zoom);
        } else {
            List<MapPack.Vertex> vertices = feature instanceof MapPack.Region region
                    ? region.vertices() : ((MapPack.Route) feature).vertices();
            AtlasGeometry.ShapeBounds bounds = AtlasGeometry.ShapeBounds.of(vertices);
            MapView view = canvas.view();
            Rect inspector = drawerBounds(layout());
            double usableWidth = inspector == null ? view.width() : inspector.left() - view.left();
            double zoom = Math.min(usableWidth * 0.77 / Math.max(1.0, bounds.maxX() - bounds.minX()),
                    view.height() * 0.66 / Math.max(1.0, bounds.maxZ() - bounds.minZ()));
            moveTo(bounds.centerX(), bounds.centerZ(), zoom);
        }
    }

    private void jumpToCoordinates(AtlasSearch.Coordinates position) {
        MapPack.Layer destination = pack.layerAt(layer, position.x(), position.z());
        if (destination != layer) {
            controller.selectLayer(destination.id());
            synchronizeLayer();
        }
        closeSearch();
        clearSelection();
        coordinateTarget = position;
        setDrawer(Drawer.DETAIL);
        moveTo(position.x(), position.z(), Math.max(nearbyZoom(), canvas.markerZoom()));
    }

    private void moveTo(double x, double z, double zoom) {
        suspendFollowing();
        MapView view = canvas.view();
        Rect inspector = drawerBounds(layout());
        double destinationX = inspector == null ? view.centerScreenX() : (view.left() + inspector.left()) / 2.0;
        canvas.focusAt(x, z, zoom, destinationX, view.centerScreenY());
    }

    private void synchronizeLayer() {
        MapPack nextPack = controller.pack();
        MapPack.Layer nextLayer = controller.layer();
        if (pack == nextPack && layer == nextLayer) {
            return;
        }
        invalidateHitboxes();
        rememberCamera();
        boolean packChanged = pack != nextPack;
        boolean hadDungeonFloors = layer != null && layer.dungeonView() != null;
        pack = nextPack;
        layer = nextLayer;
        boolean hasDungeonFloors = layer != null && layer.dungeonView() != null;
        if (searchBox != null && hadDungeonFloors != hasDungeonFloors) {
            positionSearchBox(layout().search());
        }
        clearSelection();
        if (drawer == Drawer.DETAIL || drawer == Drawer.FLOORS && !hasDungeonFloors) {
            setDrawer(Drawer.CLOSED);
        }
        drawerScroll = 0;
        canvas.reset(layer == null ? null : layer.bounds());
        if (packChanged) {
            searchPane.setPack(pack);
        }
        refreshSearch();
        if (layer == null) {
            return;
        }

        boolean opening = !cameraInitialized;
        cameraInitialized = true;
        AtlasViewport.Camera saved = controller.atlasCamera(layer);
        if (saved != null) {
            canvas.restore(saved);
        }
        if ((followingPlayer || saved == null) && isLiveLayer()) {
            MapController.PlayerPosition player = controller.player();
            if (player != null && (followingPlayer || layer.bounds().contains(player.x(), player.z()))) {
                double zoom = saved == null ? nearbyZoom() : canvas.view().zoom();
                if (opening) {
                    zoom = Math.max(nearbyZoom(), zoom);
                }
                canvas.focus(player.x(), player.z(), zoom, false);
            }
        }
    }

    private double nearbyZoom() {
        if (layer != null && layer.isDungeonInstance()) {
            return width <= 390 || height <= 205 ? 1.0 : 1.5;
        }
        return width <= 390 || height <= 205 ? 0.43 : 0.5;
    }

    private void rememberCamera() {
        if (layer != null) {
            controller.setAtlasCamera(layer, canvas.snapshot());
        }
    }

    private boolean isLiveLayer() {
        return layer != null && pack == controller.livePack() && layer == controller.liveLayer();
    }

    private MapController.PlayerPosition renderedPlayer() {
        var player = minecraft.player;
        if (player == null || !isLiveLayer()) {
            return null;
        }
        // Screen's render argument is the frame duration, not the player's tick interpolation.
        float tick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Vec3 position = player.getPosition(tick);
        return new MapController.PlayerPosition(position.x(), position.y(), position.z(), player.getViewYRot(tick));
    }

    private void suspendFollowing() {
        if (followingPlayer) {
            followingPlayer = false;
            controller.suspendLiveMapFollow();
        }
    }

    private void locatePlayer() {
        closeSearch();
        clearSelection();
        setDrawer(Drawer.CLOSED);
        followingPlayer = true;
        controller.focusLiveMap();
        synchronizeLayer();
        MapController.PlayerPosition player = isLiveLayer() ? controller.player() : null;
        if (player == null) {
            fitMap();
            showNotice("Showing map bounds");
        } else {
            canvas.focus(player.x(), player.z(), Math.max(nearbyZoom(), canvas.view().zoom()), false);
        }
    }

    private void fitMap() {
        suspendFollowing();
        MapPack.Bounds explored = controller.renderer().exploredDungeonBounds(layer);
        if (explored == null) {
            canvas.fit(true);
        } else {
            canvas.fit(explored, true);
        }
    }

    private void panMap(double x, double z) {
        suspendFollowing();
        canvas.pan(x, z);
    }

    private void zoomCenter(double factor) {
        MapView view = canvas.view();
        canvas.zoomAt(view.centerScreenX(), view.centerScreenY(), factor);
    }

    private void chooseWorld(MapPack targetPack, MapPack.Layer targetLayer) {
        if (targetLayer.isDungeonInstance()) {
            controller.focusLiveMap();
            if (targetLayer.dungeonView() == null) {
                followingPlayer = true;
                synchronizeLayer();
                setDrawer(Drawer.CLOSED);
            } else {
                followDungeonFloor();
            }
            return;
        }
        suspendFollowing();
        controller.selectPack(targetPack.id());
        controller.selectLayer(targetLayer.id());
        synchronizeLayer();
        clearSelection();
        setDrawer(Drawer.CLOSED);
    }

    private void chooseDungeonView(MapPack.Layer targetLayer) {
        suspendFollowing();
        controller.selectDungeonView(targetLayer.id());
        synchronizeLayer();
        setDrawer(Drawer.CLOSED);
    }

    private void followDungeonFloor() {
        followingPlayer = true;
        controller.followDungeonFloor();
        synchronizeLayer();
        setDrawer(Drawer.CLOSED);
    }

    private void focusPin(MapState.Waypoint pin) {
        selectWaypointDetails(pin);
        moveTo(pin.x(), pin.z(), canvas.markerZoom());
    }

    private void toggleDrawer(Drawer next) {
        closeSearch();
        helpOpen = false;
        if (drawer == Drawer.DETAIL && drawer != next) {
            clearSelection();
        }
        setDrawer(drawer == next ? Drawer.CLOSED : next);
    }

    private void setDrawer(Drawer next) {
        if (drawer != next) {
            drawer = next;
            drawerScroll = 0;
            maxDrawerScroll = 0;
            menus.invalidate();
            keyboardAction = -1;
        }
    }

    private void selectFeature(MapPack.Feature feature) {
        clearSelection();
        selectedFeature = feature;
        drawerScroll = 0;
        setDrawer(Drawer.DETAIL);
    }

    private void chooseFeature(MapPack.Feature feature, boolean append) {
        selectFeature(feature);
        switch (feature.action()) {
            case "setWaypoint" -> setFeaturePin(feature, append);
            case "toggleFavorite" -> controller.state().toggleFavorite(layer, feature.id());
            case "toggleCompleted" -> controller.state().toggleCompleted(layer, feature.id());
            case "highlightRoute" -> toggleRoute(feature.id());
            default -> {
                if (append && feature instanceof MapPack.Point) {
                    setFeaturePin(feature, true);
                }
            }
        }
    }

    private void selectPin(MapState.Waypoint pin) {
        clearSelection();
        selectedWaypointId = pin.id();
        drawerScroll = 0;
        setDrawer(Drawer.DETAIL);
    }

    private void selectWaypointDetails(MapState.Waypoint pin) {
        MapPack.Point lootPoint = waypointLootPoint(pin);
        if (lootPoint == null) {
            selectPin(pin);
        } else {
            selectFeature(lootPoint);
        }
    }

    private MapPack.Point waypointLootPoint(MapState.Waypoint pin) {
        String pointId = MapState.waypointFeatureId(pin);
        if (pointId == null) {
            return null;
        }
        MapPack.Point point = layer.point(pointId);
        if (!AtlasLootView.supports(point) || point.x() != pin.x() || point.z() != pin.z()
                || !Objects.equals(blockY(point.y()), pin.y())) {
            return null;
        }
        return point;
    }

    private void activatePin(MapState.Waypoint pin) {
        controller.state().selectWaypoint(layer, pin.id());
        menus.invalidate();
    }

    private void removePin(MapState.Waypoint pin) {
        controller.state().removeWaypoint(layer, pin.id());
        clearSelection();
        setDrawer(Drawer.PINS);
        showNotice("Waypoint removed");
    }

    private void clearSelection() {
        selectedFeature = null;
        selectedWaypointId = null;
        coordinateTarget = null;
        menus.invalidate();
        detailBody = null;
        loot.reset();
        lootListScroll = 0;
    }

    private MapState.Waypoint selectedPin() {
        if (layer != null && selectedWaypointId != null) {
            if (MapState.isTemporary(selectedWaypointId)) {
                MapState.Waypoint active = controller.state().activeWaypoint(layer);
                return active != null && selectedWaypointId.equals(active.id()) ? active : null;
            }
            return controller.state().savedWaypoint(layer, selectedWaypointId);
        }
        return null;
    }

    private void toggleRoute(String id) {
        controller.setHighlightedRoute(id.equals(controller.highlightedRoute()) ? null : id);
        menus.invalidate();
    }

    private void setFeaturePin(MapPack.Feature feature, boolean append) {
        AtlasSearch.Coordinates coordinates = position(feature);
        MapState.Waypoint waypoint = new MapState.Waypoint(MapState.featureWaypointId(feature.id()), feature.name(),
                coordinates.x(), coordinates.y(), coordinates.z(), feature.icon(),
                AtlasTheme.featureColor(layer, feature));
        controller.state().putWaypoint(layer, waypoint, append);
        menus.invalidate();
    }

    private static AtlasSearch.Coordinates position(MapPack.Feature feature) {
        if (feature instanceof MapPack.Point point) {
            return new AtlasSearch.Coordinates(point.x(), blockY(point.y()), point.z());
        }
        if (feature instanceof MapPack.Region region) {
            return new AtlasSearch.Coordinates(region.anchor().x(), blockY(region.y()), region.anchor().z());
        }
        MapPack.Vertex start = ((MapPack.Route) feature).vertices().getFirst();
        return new AtlasSearch.Coordinates(start.x(), null, start.z());
    }

    private static Integer blockY(Double y) {
        return y == null ? null : (int) Math.floor(y);
    }

    private void copyCoordinates(AtlasSearch.Coordinates target, MapPack.Feature feature, String name) {
        String territory = feature instanceof MapPack.Region region && "territory".equals(region.category())
                ? region.name() : controller.renderer().territoryName(layer, target.x(), target.z());
        minecraft.keyboardHandler.setClipboard(AtlasSearch.clipboardLocation(name, layer.name(), territory, target));
        showNotice("Coordinates copied");
    }

    private void showNotice(String message) {
        notice = message;
        noticeUntil = System.nanoTime() + TOAST_DURATION;
    }

    private void newCenterPin() {
        if (layer != null) {
            MapView view = canvas.view();
            newPin(view.centerX(), null, view.centerZ(), false);
        }
    }

    private void newPin(double x, Integer y, double z, boolean append) {
        MapState.Waypoint pin = new MapState.Waypoint(UUID.randomUUID().toString(), "Waypoint",
                Math.floor(x), y, Math.floor(z), "waypoint", AtlasTheme.GOLD);
        openEditor(pin, append);
    }

    private void openEditor(MapState.Waypoint pin, boolean append) {
        MapPack.Layer editedLayer = layer;
        MapState.Waypoint edited = MapState.isTemporary(pin.id())
                ? new MapState.Waypoint(UUID.randomUUID().toString(), "Waypoint",
                        pin.x(), pin.y(), pin.z(), "waypoint", pin.color())
                : pin;
        boolean existing = controller.state().waypoints(layer).stream()
                .anyMatch(value -> value.id().equals(edited.id()));
        minecraft.gui.setScreen(new WaypointEditorScreen(this, controller.renderer(), pack, layer, edited, existing,
                updated -> {
                    if (existing) {
                        controller.state().updateWaypoint(editedLayer, updated);
                    } else {
                        controller.state().putWaypoint(editedLayer, updated, append);
                    }
                    if (layer != null && layer.packId().equals(editedLayer.packId())
                            && layer.id().equals(editedLayer.id())) {
                        selectPin(updated);
                    }
                }));
    }

    private void openRouteColor() {
        MapState state = controller.state();
        minecraft.gui.setScreen(new RouteColorScreen(this, state.routeColor(), color -> {
            state.setRouteColor(color);
            menus.invalidate();
            invalidateHitboxes();
        }));
    }

    private boolean toggleTemporaryWaypoint(double mouseX, double mouseY) {
        MapView view = canvas.view();
        if (layer == null || canvas.dragging() || !view.contains(mouseX, mouseY) || overlayCovers(mouseX, mouseY)) {
            return false;
        }
        MapState state = controller.state();
        MapState.Waypoint clicked = controller.renderer().hitPin(layer, state, view, mouseX, mouseY);
        if (clicked != null && MapState.isTemporary(clicked.id())) {
            clearNavigation();
            return true;
        }
        double x = Math.floor(view.worldX(mouseX, mouseY));
        double z = Math.floor(view.worldZ(mouseX, mouseY));
        MapState.Waypoint waypoint = state.setTemporaryWaypoint(layer, x, null, z);
        if (selectedWaypointId != null && MapState.isTemporary(selectedWaypointId)) {
            selectedWaypointId = waypoint.id();
        }
        closeSearch();
        menus.invalidate();
        invalidateHitboxes();
        showNotice("Temporary waypoint set");
        return true;
    }

    private void clearNavigation() {
        if (layer == null) {
            return;
        }
        MapState state = controller.state();
        MapState.Waypoint active = state.activeWaypoint(layer);
        if (active == null) {
            return;
        }
        state.clearActive(layer);
        if (MapState.isTemporary(active.id())) {
            if (active.id().equals(selectedWaypointId)) {
                closePanel();
            }
            showNotice("Temporary waypoint cleared");
        }
        menus.invalidate();
        invalidateHitboxes();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        synchronizeLayer();
        keyboardAction = -1;
        if (super.mouseClicked(event, doubleClick)) {
            if (searchBox.isFocused()) {
                openSearch();
            }
            return true;
        }
        Hitbox action = ui.hit(event.x(), event.y());
        if (action != null) {
            if (action.press() != null && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                runAction(action.press());
            }
            return true;
        }
        if (overlayCovers(event.x(), event.y())) {
            return true;
        }

        KeyMapping quick = KeyMapping.get(DungeonRealmsMapClient.TEMPORARY_WAYPOINT_KEY);
        if (quick != null && quick.matchesMouse(event)) {
            return toggleTemporaryWaypoint(event.x(), event.y());
        }
        closeSearch();
        MapView view = canvas.view();
        if (layer == null || !view.contains(event.x(), event.y())) {
            return false;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            MapState.Waypoint pin = controller.renderer().hitPin(layer, controller.state(), view, event.x(), event.y());
            if (pin != null) {
                openEditor(pin, true);
            } else {
                newPin(view.worldX(event.x(), event.y()), null, view.worldZ(event.x(), event.y()),
                        event.hasShiftDown());
            }
            return true;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            canvas.beginDrag(event.x(), event.y());
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (canvas.dragging() && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            if (canvas.drag(event.x(), event.y())) {
                suspendFollowing();
            }
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        synchronizeLayer();
        if (!canvas.dragging() || event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            return super.mouseReleased(event);
        }
        boolean clicked = canvas.finishDrag(event.x(), event.y());
        if (!clicked) {
            suspendFollowing();
        }
        MapView view = canvas.view();
        if (clicked && layer != null && view.contains(event.x(), event.y()) && !overlayCovers(event.x(), event.y())) {
            MapRenderer renderer = controller.renderer();
            MapState.Waypoint pin = renderer.hitPin(layer, controller.state(), view, event.x(), event.y());
            if (pin != null) {
                selectWaypointDetails(pin);
                activatePin(pin);
            } else {
                MapPack.Feature feature = renderer.hitFeature(layer, controller.state(), view, event.x(), event.y());
                if (feature != null) {
                    chooseFeature(feature, event.hasShiftDown());
                } else {
                    clearSelection();
                    setDrawer(Drawer.CLOSED);
                    helpOpen = false;
                }
            }
            invalidateHitboxes();
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        synchronizeLayer();
        if (canvas.dragging()) {
            return true;
        }
        AtlasLayout chrome = layout();
        if (contains(searchBounds(chrome), x, y)) {
            searchPane.scroll(scrollY);
            invalidateHitboxes();
            return true;
        }
        if (contains(drawerBounds(chrome), x, y)) {
            boolean lootVisible = drawer == Drawer.DETAIL && AtlasLootView.supports(selectedFeature);
            int step = lootVisible ? 24 : AtlasMenus.ROW_HEIGHT * 2;
            scrollDrawer(-(int) Math.round(scrollY * step));
            return true;
        }
        if (chrome.covers(x, y) || contains(helpBounds(chrome), x, y)) {
            return true;
        }
        if (canvas.view().contains(x, y) && scrollY != 0) {
            suspendFollowing();
            canvas.zoomAt(x, y, Math.pow(AtlasViewport.ZOOM_STEP, Math.clamp(scrollY, -4, 4)));
            return true;
        }
        return super.mouseScrolled(x, y, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        synchronizeLayer();
        if (event.key() == InputConstants.KEY_F5) {
            controller.reload();
            return true;
        }
        if (event.hasControlDownWithQuirk() && event.shortcutKey() == InputConstants.KEYCODE_F) {
            openSearch();
            searchBox.setCursorPosition(query.length());
            searchBox.setHighlightPos(0);
            return true;
        }
        if (event.key() == InputConstants.KEY_ESCAPE) {
            if (searchOpen) {
                closeSearch();
                invalidateHitboxes();
                return true;
            }
            if (drawer == Drawer.DETAIL && loot.gear() != null) {
                inspectLoot(null);
                invalidateHitboxes();
                return true;
            }
            if (drawer != Drawer.CLOSED || helpOpen) {
                clearSelection();
                setDrawer(Drawer.CLOSED);
                helpOpen = false;
                invalidateHitboxes();
                return true;
            }
        }
        if (!searchBox.isFocused()) {
            KeyMapping mapBinding = KeyMapping.get(MAP_KEY);
            if (mapBinding != null && mapBinding.matches(event)) {
                onClose();
                return true;
            }
        }

        if (event.key() == InputConstants.KEY_TAB) {
            moveActionFocus(event.hasShiftDown());
            return true;
        }
        if (allowsMovement() && waypointKey(event)) {
            return true;
        }
        if (allowsMovement() && AtlasMovement.matchesMovementKey(minecraft.options, event)) {
            return false;
        }
        if (!searchBox.isFocused() && event.key() == InputConstants.KEY_SLASH) {
            openSearch();
            return true;
        }
        if (event.isSelection() && keyboardAction >= 0 && keyboardAction < actions.size()) {
            Runnable press = actions.get(keyboardAction).press();
            if (press != null) {
                runAction(press);
                return true;
            }
        }
        if (searchBox.isFocused() && searchKeys(event)) {
            return true;
        }
        if (super.keyPressed(event)) {
            return true;
        }
        if (searchBox.isFocused() || layer == null) {
            return false;
        }

        switch (event.key()) {
            case InputConstants.KEY_EQUALS, InputConstants.KEY_ADD -> zoomCenter(AtlasViewport.ZOOM_STEP);
            case InputConstants.KEY_MINUS -> zoomCenter(1 / AtlasViewport.ZOOM_STEP);
            case InputConstants.KEY_F -> locatePlayer();
            case InputConstants.KEY_LEFT -> panMap(-40, 0);
            case InputConstants.KEY_RIGHT -> panMap(40, 0);
            case InputConstants.KEY_UP -> panMap(0, -40);
            case InputConstants.KEY_DOWN -> panMap(0, 40);
            case InputConstants.KEY_PAGEUP -> scrollDrawer(-Math.max(AtlasMenus.ROW_HEIGHT, height - 100));
            case InputConstants.KEY_PAGEDOWN -> scrollDrawer(Math.max(AtlasMenus.ROW_HEIGHT, height - 100));
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean waypointKey(KeyEvent event) {
        KeyMapping clear = KeyMapping.get(CLEAR_WAYPOINT_KEY);
        if (clear != null && clear.matches(event)) {
            if (!clearKeyHeld) {
                clearNavigation();
            }
            clearKeyHeld = true;
            return true;
        }
        KeyMapping quick = KeyMapping.get(DungeonRealmsMapClient.TEMPORARY_WAYPOINT_KEY);
        if (quick != null && quick.matches(event)) {
            if (!temporaryKeyHeld) {
                var window = minecraft.getWindow();
                toggleTemporaryWaypoint(minecraft.mouseHandler.getScaledXPos(window),
                        minecraft.mouseHandler.getScaledYPos(window));
            }
            temporaryKeyHeld = true;
            return true;
        }
        return false;
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        KeyMapping clear = KeyMapping.get(CLEAR_WAYPOINT_KEY);
        if (clear != null && clear.matches(event)) {
            clearKeyHeld = false;
        }
        KeyMapping quick = KeyMapping.get(DungeonRealmsMapClient.TEMPORARY_WAYPOINT_KEY);
        if (quick != null && quick.matches(event)) {
            temporaryKeyHeld = false;
        }
        return super.keyReleased(event);
    }

    private boolean searchKeys(KeyEvent event) {
        if (event.isConfirmation()) {
            searchPane.submit();
            invalidateHitboxes();
            return true;
        }
        int direction = event.key() == InputConstants.KEY_UP ? -1 : event.key() == InputConstants.KEY_DOWN ? 1 : 0;
        if (direction != 0 && searchPane.moveSelection(direction)) {
            invalidateHitboxes();
            return true;
        }
        return false;
    }

    private static boolean shiftHeld() {
        return InputConstants.isKeyDown(InputConstants.KEY_LSHIFT)
                || InputConstants.isKeyDown(InputConstants.KEY_RSHIFT);
    }

    private void runAction(Runnable action) {
        action.run();
        menus.invalidate();
        invalidateHitboxes();
    }

    private void scrollDrawer(int pixels) {
        drawerScroll = Math.clamp(drawerScroll + pixels, 0, maxDrawerScroll);
        invalidateHitboxes();
    }

    private void invalidateHitboxes() {
        keyboardAction = -1;
        ui.invalidate();
    }

    private boolean overlayCovers(double x, double y) {
        AtlasLayout chrome = layout();
        return chrome.covers(x, y) || contains(searchBounds(chrome), x, y)
                || contains(drawerBounds(chrome), x, y) || contains(helpBounds(chrome), x, y);
    }

    @Override
    protected void updateNarrationState(NarrationElementOutput output) {
        super.updateNarrationState(output);
        if (keyboardAction >= 0 && keyboardAction < actions.size()) {
            output.nest().add(NarratedElementType.TITLE, actions.get(keyboardAction).label());
        }
    }

    private void moveActionFocus(boolean backwards) {
        clearFocus();
        int step = backwards ? -1 : 1;
        int index = keyboardAction == -1 && backwards ? actions.size() + step : keyboardAction + step;
        while (index >= 0 && index < actions.size() && actions.get(index).press() == null) {
            index += step;
        }
        keyboardAction = index >= 0 && index < actions.size() ? index : -1;
        if (keyboardAction == -1) {
            openSearch();
        }
    }

    private static boolean contains(Rect rect, double x, double y) {
        return rect != null && rect.contains(x, y);
    }

    private enum Tool {
        SEARCH("Search the atlas", Icon.SEARCH, MapScreen::openSearch),
        CLEAR_SEARCH("Clear search", Icon.CLOSE, MapScreen::clearSearch),
        WORLDS("Worlds", Icon.MAP, screen -> screen.toggleDrawer(Drawer.WORLDS)),
        FLOORS("Dungeon floors", Icon.LAYERS, screen -> screen.toggleDrawer(Drawer.FLOORS)),
        FILTERS("Filters", Icon.FILTER, screen -> screen.toggleDrawer(Drawer.FILTERS)),
        PINS("Pins", Icon.PIN, screen -> screen.toggleDrawer(Drawer.PINS)),
        SETTINGS("Settings", Icon.SETTINGS, screen -> screen.toggleDrawer(Drawer.SETTINGS)),
        CLOSE_ATLAS("Close atlas", Icon.CLOSE, MapScreen::onClose),
        CLOSE_PANEL("Close panel", Icon.CLOSE, MapScreen::closePanel),
        BACK_TO_LOOT("Back to loot", null, screen -> screen.inspectLoot(null)),
        ZOOM_OUT("Zoom out", Icon.MINUS, screen -> screen.zoomCenter(1 / AtlasViewport.ZOOM_STEP)),
        ZOOM_IN("Zoom in", Icon.PLUS, screen -> screen.zoomCenter(AtlasViewport.ZOOM_STEP)),
        FIT("Fit map", Icon.FIT, MapScreen::fitMap),
        LOCATE("Locate player", Icon.TARGET, MapScreen::locatePlayer),
        HELP("Map controls", Icon.HELP, MapScreen::toggleHelp);

        private final String label;
        private final Icon icon;
        private final Consumer<MapScreen> action;

        Tool(String label, Icon icon, Consumer<MapScreen> action) {
            this.label = label;
            this.icon = icon;
            this.action = action;
        }
    }

    private record DetailBody(MapPack.Feature feature, int width, boolean hidden,
                              List<FormattedCharSequence> warning, List<FormattedCharSequence> lines) {
        int height() {
            return (warning.size() + lines.size()) * 10 + (warning.isEmpty() || lines.isEmpty() ? 0 : 4);
        }
    }

}
