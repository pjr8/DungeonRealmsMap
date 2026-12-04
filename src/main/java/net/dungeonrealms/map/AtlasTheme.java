package net.dungeonrealms.map;

import java.util.Arrays;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

/** Draws the atlas and navigation HUD's shared frame, controls and pixel symbols. */
final class AtlasTheme {
    static final int VOID = 0xff0c1821;
    static final int PANEL = 0xf51a2830;
    static final int SURFACE = 0xfc22353f;
    static final int INK = 0xff0b151d;
    static final int LINE = 0xff45616a;
    static final int TEXT = 0xfff6edda;
    static final int MUTED = 0xffafc1be;
    static final int GOLD = 0xfff0cc83;
    static final int GOLD_DARK = 0xff392b1c;
    static final int CYAN = 0xff9ddfd6;
    static final int FOCUS = 0xffb4efe5;

    private static final int SHADOW = 0xa3071016;
    private static final int SELECTED = 0xff354641;
    private static final int HOVER = 0xff36515c;
    private static final int METAL_LIGHT = 0xfff8dc9d;
    private static final int METAL_SHADE = 0xffa57c48;

    private AtlasTheme() {
    }

    static int featureColor(MapPack.Layer layer, MapPack.Feature feature) {
        if (feature instanceof MapPack.Region region) {
            return region.color();
        }
        if (feature instanceof MapPack.Route route) {
            return route.color();
        }
        MapPack.Category category = layer.category(feature.category());
        return category == null ? AtlasTheme.GOLD : category.color();
    }

    static void panel(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
        chamfer(graphics, x + 1, y + 2, width, height, SHADOW);
        chamfer(graphics, x, y, width, height, PANEL);
        frame(graphics, x, y, width, height, LINE);
    }

    static void control(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                        boolean hover, boolean selected) {
        int border = selected ? GOLD : hover ? FOCUS : LINE;
        chamfer(graphics, x, y, width, height, border);
        int surface = hover ? HOVER : selected ? SELECTED : SURFACE;
        chamfer(graphics, x + 1, y + 1, width - 2, height - 2, surface);
        if (selected) {
            graphics.fill(x + 3, y + height - 2, x + width - 3, y + height - 1, GOLD);
        }
    }

    static void primary(GuiGraphicsExtractor graphics, int x, int y, int width, int height, boolean hover) {
        chamfer(graphics, x, y + 1, width, height, SHADOW);
        chamfer(graphics, x, y, width, height, hover ? METAL_LIGHT : GOLD);
        graphics.fill(x + 2, y + height - 2, x + width - 2, y + height - 1, METAL_SHADE);
    }

    static void hairline(GuiGraphicsExtractor graphics, int x, int y, int width) {
        if (width > 0) {
            graphics.fill(x, y, x + width, y + 1, LINE);
        }
    }

    static void title(GuiGraphicsExtractor graphics, Font font, String label, int x, int y, int color) {
        graphics.text(font, Component.literal(label).withStyle(Style.EMPTY.withBold(true)), x, y, color, false);
    }

    static void icon(GuiGraphicsExtractor graphics, Icon icon, int centerX, int centerY, int color) {
        int left = centerX - 4;
        int top = centerY - 4;
        for (int run : icon.runs) {
            int y = top + (run >>> 8);
            int x = left + ((run >>> 4) & 15);
            graphics.fill(x, y, x + (run & 15), y + 1, color);
        }
    }

    private static void frame(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int color) {
        if (width < 5 || height < 5) {
            graphics.outline(x, y, width, height, color);
            return;
        }
        int right = x + width;
        int bottom = y + height;
        graphics.fill(x + 2, y, right - 2, y + 1, color);
        graphics.fill(x + 2, bottom - 1, right - 2, bottom, color);
        graphics.fill(x, y + 2, x + 1, bottom - 2, color);
        graphics.fill(right - 1, y + 2, right, bottom - 2, color);
        graphics.fill(x + 1, y + 1, x + 2, y + 2, color);
        graphics.fill(right - 2, y + 1, right - 1, y + 2, color);
        graphics.fill(x + 1, bottom - 2, x + 2, bottom - 1, color);
        graphics.fill(right - 2, bottom - 2, right - 1, bottom - 1, color);
    }

    /** A two-pixel chamfer stays crisp at Minecraft's integral GUI scales. */
    static void chamfer(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int color) {
        if (width <= 0 || height <= 0) {
            return;
        }
        if (width < 5 || height < 5) {
            graphics.fill(x, y, x + width, y + height, color);
            return;
        }

        graphics.fill(x + 2, y, x + width - 2, y + 1, color);
        graphics.fill(x + 1, y + 1, x + width - 1, y + 2, color);
        graphics.fill(x, y + 2, x + width, y + height - 2, color);
        graphics.fill(x + 1, y + height - 2, x + width - 1, y + height - 1, color);
        graphics.fill(x + 2, y + height - 1, x + width - 2, y + height, color);
    }

    enum Icon {
        SEARCH(0x0f0, 0x108, 0x108, 0x108, 0x0f0, 0x020, 0x010, 0x008, 0x004),
        LAYERS(0x010, 0x038, 0x0c6, 0x101, 0x0c6, 0x038, 0x0c6, 0x038, 0x010),
        FILTER(0x000, 0x1ff, 0x044, 0x044, 0x028, 0x010, 0x010, 0x010, 0x000),
        PIN(0x038, 0x044, 0x082, 0x092, 0x082, 0x044, 0x028, 0x010, 0x010),
        TARGET(0x010, 0x07c, 0x092, 0x100, 0x155, 0x101, 0x082, 0x07c, 0x010),
        FIT(0x1c7, 0x101, 0x101, 0x000, 0x010, 0x000, 0x101, 0x101, 0x1c7),
        PLUS(0x000, 0x010, 0x010, 0x010, 0x0fe, 0x010, 0x010, 0x010, 0x000),
        MINUS(0x000, 0x000, 0x000, 0x000, 0x0fe, 0x000, 0x000, 0x000, 0x000),
        CLOSE(0x000, 0x082, 0x044, 0x028, 0x010, 0x028, 0x044, 0x082, 0x000),
        CHECK(0x000, 0x001, 0x002, 0x004, 0x108, 0x090, 0x060, 0x000, 0x000),
        STAR(0x010, 0x028, 0x028, 0x1c7, 0x082, 0x044, 0x06c, 0x082, 0x000),
        SETTINGS(0x010, 0x0ba, 0x0ee, 0x082, 0x1ab, 0x082, 0x0ee, 0x0ba, 0x010),
        CHEVRON(0x000, 0x000, 0x000, 0x082, 0x044, 0x028, 0x010, 0x000, 0x000),
        COPY(0x0f8, 0x088, 0x0be, 0x0a2, 0x0a2, 0x0a2, 0x0e2, 0x022, 0x03e),
        HELP(0x038, 0x044, 0x004, 0x008, 0x010, 0x010, 0x000, 0x010, 0x000),
        MAP(0x04c, 0x1b3, 0x149, 0x149, 0x149, 0x149, 0x149, 0x199, 0x066),
        ROUTE(0x060, 0x090, 0x0b0, 0x060, 0x008, 0x014, 0x026, 0x00a, 0x004),
        NORTH(0x010, 0x038, 0x038, 0x07c, 0x06c, 0x0c6, 0x082, 0x000, 0x000);

        private final int[] runs;

        Icon(int... rows) {
            int[] encoded = new int[rows.length * 5];
            int length = 0;
            for (int y = 0; y < rows.length; y++) {
                int x = 0;
                while (x < 9) {
                    if ((rows[y] & (1 << (8 - x))) == 0) {
                        x++;
                        continue;
                    }
                    int first = x++;
                    while (x < 9 && (rows[y] & (1 << (8 - x))) != 0) {
                        x++;
                    }
                    // One run packs its row, start column, and width in separate fields.
                    encoded[length++] = (y << 8) | (first << 4) | (x - first);
                }
            }
            runs = Arrays.copyOf(encoded, length);
        }
    }
}
