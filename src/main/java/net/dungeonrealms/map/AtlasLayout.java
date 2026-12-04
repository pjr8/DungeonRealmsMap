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

    private final int width;
    private final int height;
    private final Rect worlds;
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
    private List<AtlasMarkers.Rect> mask;

    AtlasLayout(int width, int height) {
        this.width = width;
        this.height = height;
        labeled = width >= 510;
        close = new Rect(width - MARGIN - CONTROL, MARGIN, CONTROL, CONTROL);
        settings = toolBefore(close, labeled ? 70 : CONTROL);
        pins = toolBefore(settings, labeled ? 50 : CONTROL);
        filters = toolBefore(pins, labeled ? 60 : CONTROL);
        worlds = new Rect(MARGIN, MARGIN, labeled ? 102 : 84, CONTROL);

        int available = filters.left() - worlds.right() - 2 * TOOL_GAP;
        int searchTop = available >= 88 ? MARGIN : MARGIN + CONTROL + TOOL_GAP;
        int searchLeft = searchTop == MARGIN ? worlds.right() + TOOL_GAP : MARGIN;
        int searchWidth = Math.min(labeled ? 194 : 150, searchTop == MARGIN ? available : width - 2 * MARGIN);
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

        List<AtlasMarkers.Rect> masks = new ArrayList<>(9);
        for (Rect rect : List.of(worlds, search, filters, pins, settings, close, navigation, scale, footer)) {
            addMask(masks, rect);
        }
        chromeMask = List.copyOf(masks);
        mask = chromeMask;
    }

    boolean fits(int width, int height) {
        return this.width == width && this.height == height;
    }

    private static Rect toolBefore(Rect following, int width) {
        return new Rect(following.left() - TOOL_GAP - width, MARGIN, width, CONTROL);
    }

    List<AtlasMarkers.Rect> occlusions(Rect search, Rect drawer, Rect help) {
        if (!Objects.equals(maskedSearch, search) || !Objects.equals(maskedDrawer, drawer)
                || !Objects.equals(maskedHelp, help)) {
            maskedSearch = search;
            maskedDrawer = drawer;
            maskedHelp = help;
            if (search == null && drawer == null && help == null) {
                mask = chromeMask;
            } else {
                List<AtlasMarkers.Rect> withOverlays = new ArrayList<>(chromeMask.size() + 3);
                withOverlays.addAll(chromeMask);
                addMask(withOverlays, search);
                addMask(withOverlays, drawer);
                addMask(withOverlays, help);
                mask = List.copyOf(withOverlays);
            }
        }
        return mask;
    }

    private static void addMask(List<AtlasMarkers.Rect> regions, Rect rect) {
        if (rect != null && rect.width() > 0 && rect.height() > 0) {
            regions.add(AtlasMarkers.Rect.size(rect.left() - 1, rect.top() - 1, rect.width() + 2, rect.height() + 3));
        }
    }

    boolean covers(double x, double y) {
        return worlds.contains(x, y) || search.contains(x, y) || filters.contains(x, y) || pins.contains(x, y)
                || settings.contains(x, y) || close.contains(x, y) || navigation.contains(x, y)
                || scale.contains(x, y) || footer.contains(x, y);
    }

    Rect worlds() {
        return worlds;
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
