package net.dungeonrealms.map;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.dungeonrealms.map.AtlasLayout.Rect;
import net.dungeonrealms.map.AtlasTheme.Icon;

/** Draws the atlas widgets and retains their frame-local input bounds. */
final class AtlasUi {
    private final List<Hitbox> slots = new ArrayList<>();
    private final List<Hitbox> actions = new ArrayList<>();
    private Font font;
    private int mouseX;
    private int mouseY;
    private int keyboardAction;
    private HoverHint hint;
    private int previousCount;

    void beginFrame(Font font, int mouseX, int mouseY, int keyboardAction) {
        this.font = font;
        this.mouseX = mouseX;
        this.mouseY = mouseY;
        this.keyboardAction = keyboardAction;
        previousCount = actions.size();
        actions.clear();
        hint = null;
    }

    void finishFrame() {
        int count = actions.size();
        for (int index = count; index < previousCount; index++) {
            slots.get(index).set(null, "", null);
        }
    }

    /** Drop input from the previous render after a click, resize, or mode transition. */
    void invalidate() {
        for (int index = 0; index < actions.size(); index++) {
            slots.get(index).set(null, "", null);
        }
        actions.clear();
    }

    List<Hitbox> actions() {
        return actions;
    }

    Hitbox hit(double x, double y) {
        for (int index = actions.size() - 1; index >= 0; index--) {
            Hitbox hitbox = actions.get(index);
            if (hitbox.rect().contains(x, y)) {
                return hitbox;
            }
        }
        return null;
    }

    void button(GuiGraphicsExtractor graphics, Rect rect, String label, Icon icon, boolean withText,
                boolean selected, boolean primary, Runnable press) {
        boolean hover = register(rect, label, press);
        if (primary) {
            AtlasTheme.primary(graphics, rect.left(), rect.top(), rect.width(), rect.height(), hover);
        } else {
            AtlasTheme.control(graphics, rect.left(), rect.top(), rect.width(), rect.height(), hover, selected);
        }
        int color = primary ? AtlasTheme.GOLD_DARK : selected || hover ? AtlasTheme.GOLD : AtlasTheme.TEXT;
        if (icon != null) {
            int iconX = withText ? rect.left() + 10 : rect.centerX();
            AtlasTheme.icon(graphics, icon, iconX, rect.centerY(), color);
        }
        if (withText) {
            int lead = icon == null ? 7 : 20;
            String visibleLabel = rect.width() < 110 && "Stop navigation".equals(label) ? "Stop" : label;
            text(graphics, visibleLabel, rect.left() + lead, middleText(rect), rect.width() - lead - 5, color);
        }
        if (rect.contains(mouseX, mouseY) && (!withText || font.width(label) > rect.width() - 24)) {
            hint(label);
        }
    }

    void title(GuiGraphicsExtractor graphics, String value, int x, int y, int available, int color) {
        if (available > 0) {
            AtlasTheme.title(graphics, font, crop(font, value, available - 3), x, y, color);
        }
    }

    void text(GuiGraphicsExtractor graphics, String value, int x, int y, int available, int color) {
        if (available > 0) {
            graphics.text(font, crop(font, value, available), x, y, color, false);
        }
    }

    static String location(double x, Integer y, double z) {
        return "X " + (int) Math.floor(x) + (y == null ? "" : "  Y " + y) + "  Z " + (int) Math.floor(z);
    }

    static String crop(Font font, String value, int available) {
        if (font.width(value) <= available) {
            return value;
        }
        int ellipsis = font.width("...");
        int room = Math.max(0, available);
        return room <= ellipsis ? font.plainSubstrByWidth(value, room)
                : font.plainSubstrByWidth(value, room - ellipsis) + "...";
    }

    int middleText(Rect rect) {
        return (rect.top() + rect.bottom() - font.lineHeight) / 2 + 1;
    }

    boolean register(Rect rect, String label, Runnable press) {
        int index = actions.size();
        Hitbox hitbox;
        if (index == slots.size()) {
            hitbox = new Hitbox();
            slots.add(hitbox);
        } else {
            hitbox = slots.get(index);
        }
        hitbox.set(rect, label, press);
        actions.add(hitbox);
        return index == keyboardAction || rect.contains(mouseX, mouseY);
    }

    void block(Rect rect) {
        register(rect, "", null);
    }

    void hint(String label) {
        hint(label, "");
    }

    void hint(String title, String detail) {
        hint = new HoverHint(title, detail);
    }

    void drawHint(GuiGraphicsExtractor graphics, int width, int height) {
        if (hint == null) {
            return;
        }
        int margin = AtlasLayout.MARGIN;
        int w = Math.min(width - 2 * margin, Math.max(font.width(hint.title()), font.width(hint.detail())) + 15);
        int h = hint.detail().isEmpty() ? 17 : 28;
        int x = mouseX + 10;
        if (x + w > width - margin) {
            x = mouseX - w - 8;
        }
        x = Math.clamp(x, margin, Math.max(margin, width - w - margin));
        int y = Math.clamp(mouseY + 9, margin, Math.max(margin, height - h - margin));
        graphics.nextStratum();
        AtlasTheme.panel(graphics, x, y, w, h);
        text(graphics, hint.title(), x + 7, y + 5, w - 14, AtlasTheme.TEXT);
        if (!hint.detail().isEmpty()) {
            text(graphics, hint.detail(), x + 7, y + 16, w - 14, AtlasTheme.MUTED);
        }
    }

    static void scrollThumb(GuiGraphicsExtractor graphics, int x, int top, int bottom, int scroll,
                                        int maximum) {
        if (maximum > 0 && bottom > top) {
            int length = bottom - top;
            int thumb = Math.max(7, length / 4);
            int y = top + (int) ((long) (length - thumb) * scroll / maximum);
            graphics.fill(x, y, x + 1, y + thumb, AtlasTheme.LINE);
        }
    }

    static final class Hitbox {
        private Rect rect;
        private String label;
        private Runnable press;

        private void set(Rect rect, String label, Runnable press) {
            this.rect = rect;
            this.label = label;
            this.press = press;
        }

        Rect rect() {
            return rect;
        }

        String label() {
            return label;
        }

        Runnable press() {
            return press;
        }
    }

    private record HoverHint(String title, String detail) {}
}
