package net.dungeonrealms.map;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Cached chrome bounds and the map-label masks for the currently visible overlays. */
final class AtlasLayout {
    static final int FRAME = 4;
    static final int MARGIN = 11;
    static final int CONTROL = 20;
    static final int TOOL_GAP = 3;
    static final int FOOTER = 28;
    private static final int PLAYER_MARKER_RADIUS = 12;

    private final int width;
    private final int height;
    private final Rect worlds;
    private final Rect floors;
    private final Rect search;
    private final Rect clearSearch;
    private final Rect filters;
    private final Rect pins;
    private final Rect settings;
    private final Rect close;
    private final Rect navigation;
    private final Rect scale;
    private final Rect footer;
    private final List<Rect> navigationControls;
    private final List<AtlasMarkers.Rect> chromeMask;
    private final boolean labeled;

    private Rect maskedSearch;
    private Rect maskedDrawer;
    private Rect maskedHelp;
    private AtlasMarkers.Rect maskedPlayer;
    private List<AtlasMarkers.Rect> mask;

    AtlasLayout(int width, int height, boolean dungeonFloors) {
        this.width = width;
        this.height = height;
        labeled = width >= 510;
        close = new Rect(width - MARGIN - CONTROL, MARGIN, CONTROL, CONTROL);
        settings = toolBefore(close, labeled ? 70 : CONTROL);
        pins = toolBefore(settings, labeled ? 50 : CONTROL);
        filters = toolBefore(pins, labeled ? 60 : CONTROL);
        worlds = new Rect(MARGIN, MARGIN, labeled ? 102 : 84, CONTROL);

        int secondRow = MARGIN + CONTROL + TOOL_GAP;
        int floorWidth = labeled ? 92 : width >= 285 ? 70 : CONTROL;
        Rect besideWorlds = new Rect(worlds.right() + TOOL_GAP, MARGIN, floorWidth, CONTROL);
        floors = !dungeonFloors ? null : besideWorlds.right() + TOOL_GAP <= filters.left()
                ? besideWorlds : new Rect(MARGIN, secondRow, floorWidth, CONTROL);
        Rect leading = floors != null && floors.top() == MARGIN ? floors : worlds;
        int available = filters.left() - leading.right() - 2 * TOOL_GAP;
        boolean sameRow = available >= 88 && (floors == null || floors.top() == MARGIN);
        int searchTop = sameRow ? MARGIN : secondRow;
        int searchLeft = sameRow ? leading.right() + TOOL_GAP
                : floors != null && floors.top() == secondRow ? floors.right() + TOOL_GAP : MARGIN;
        int searchWidth = Math.min(labeled ? 194 : 150, sameRow ? available : width - searchLeft - MARGIN);
        search = new Rect(searchLeft, searchTop, Math.max(0, searchWidth), CONTROL);
        clearSearch = new Rect(search.right() - 14, search.top() + 4, 12, search.height() - 8);

        int bottom = height - MARGIN - CONTROL;
        navigation = new Rect(MARGIN, bottom, 6 * CONTROL + 5 * TOOL_GAP, CONTROL);
        List<Rect> buttons = new ArrayList<>(6);
        for (int index = 0; index < 6; index++) {
            buttons.add(new Rect(MARGIN + index * (CONTROL + TOOL_GAP), bottom, CONTROL, CONTROL));
        }
        navigationControls = List.copyOf(buttons);
        scale = new Rect(MARGIN, bottom - 23, 84, 20);
        footer = new Rect(width - MARGIN - 110, height - MARGIN - 16, 110, 16);

        List<AtlasMarkers.Rect> masks = new ArrayList<>(10);
        for (Rect rect : List.of(worlds, search, filters, pins, settings, close, navigation, scale, footer)) {
            addMask(masks, rect);
        }
        addMask(masks, floors);
        chromeMask = List.copyOf(masks);
        mask = chromeMask;
    }

    boolean fits(int width, int height, boolean dungeonFloors) {
        return this.width == width && this.height == height && (floors != null) == dungeonFloors;
    }

    private static Rect toolBefore(Rect following, int width) {
        return new Rect(following.left() - TOOL_GAP - width, MARGIN, width, CONTROL);
    }

    List<AtlasMarkers.Rect> occlusions(Rect search, Rect drawer, Rect help, AtlasMarkers.Rect player) {
        if (!Objects.equals(maskedSearch, search) || !Objects.equals(maskedDrawer, drawer)
                || !Objects.equals(maskedHelp, help) || !Objects.equals(maskedPlayer, player)) {
            maskedSearch = search;
            maskedDrawer = drawer;
            maskedHelp = help;
            maskedPlayer = player;
            if (search == null && drawer == null && help == null && player == null) {
                mask = chromeMask;
            } else {
                List<AtlasMarkers.Rect> withOverlays = new ArrayList<>(chromeMask.size() + 4);
                withOverlays.addAll(chromeMask);
                addMask(withOverlays, search);
                addMask(withOverlays, drawer);
                addMask(withOverlays, help);
                if (player != null) {
                    withOverlays.add(player);
                }
                mask = List.copyOf(withOverlays);
            }
        }
        return mask;
    }

    static AtlasMarkers.Rect playerMask(MapView view, MapController.PlayerPosition player) {
        if (player == null) {
            return null;
        }
        double x = view.screenX(player.x(), player.z());
        double y = view.screenY(player.x(), player.z());
        if (!view.contains(x, y)) {
            return null;
        }
        int centerX = (int) Math.round(x);
        int centerY = (int) Math.round(y);
        return new AtlasMarkers.Rect(centerX - PLAYER_MARKER_RADIUS, centerY - PLAYER_MARKER_RADIUS,
                centerX + PLAYER_MARKER_RADIUS + 1, centerY + PLAYER_MARKER_RADIUS + 1);
    }

    private static void addMask(List<AtlasMarkers.Rect> regions, Rect rect) {
        if (rect != null && rect.width() > 0 && rect.height() > 0) {
            regions.add(AtlasMarkers.Rect.size(rect.left() - 1, rect.top() - 1, rect.width() + 2, rect.height() + 3));
        }
    }

    boolean covers(double x, double y) {
        return worlds.contains(x, y) || floors != null && floors.contains(x, y)
                || search.contains(x, y) || filters.contains(x, y) || pins.contains(x, y)
                || settings.contains(x, y) || close.contains(x, y) || navigation.contains(x, y)
                || scale.contains(x, y) || footer.contains(x, y);
    }

    Rect worlds() {
        return worlds;
    }

    Rect floors() {
        return floors;
    }

    Rect search() {
        return search;
    }

    Rect clearSearch() {
        return clearSearch;
    }

    Rect filters() {
        return filters;
    }

    Rect pins() {
        return pins;
    }

    Rect settings() {
        return settings;
    }

    Rect close() {
        return close;
    }

    Rect navigation() {
        return navigation;
    }

    Rect navigationControl(int index) {
        return navigationControls.get(index);
    }

    Rect footer() {
        return footer;
    }

    int overlayTop() {
        return search.bottom() + 5;
    }

    boolean labeled() {
        return labeled;
    }

    record Rect(int left, int top, int width, int height) {
        int right() {
            return left + width;
        }

        int bottom() {
            return top + height;
        }

        int centerX() {
            return left + width / 2;
        }

        int centerY() {
            return top + height / 2;
        }

        boolean contains(double x, double y) {
            return x >= left && x < right() && y >= top && y < bottom();
        }

        Rect clipY(int minimum, int maximum) {
            int y = Math.max(top, minimum);
            int clippedHeight = Math.max(0, Math.min(bottom(), maximum) - y);
            return y == top && clippedHeight == height ? this : new Rect(left, y, width, clippedHeight);
        }
    }
}
