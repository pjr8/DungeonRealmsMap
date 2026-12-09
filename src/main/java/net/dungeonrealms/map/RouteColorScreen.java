package net.dungeonrealms.map;

import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Edits the route RGB color while previewing the selection in the atlas palette. */
final class RouteColorScreen extends Screen {
    private static final int HEIGHT = 121;
    private static final int ERROR = 0xffeeaa97;
    private static final List<Swatch> SWATCHES = List.of(
            new Swatch("Gold", 0xffca6a),
            new Swatch("Cyan", 0x80e8ef),
            new Swatch("Green", 0x91e39d),
            new Swatch("Red", 0xf68c83),
            new Swatch("Purple", 0xc8a7ed),
            new Swatch("Ivory", 0xfff0d6));

    private final MapScreen parent;
    private final IntConsumer applyColor;
    private EditBox input;
    private int preview;
    private boolean invalid;
    private int left;
    private int top;
    private int panelWidth;

    RouteColorScreen(MapScreen parent, int rgb, IntConsumer applyColor) {
        super(Component.literal("Route color"));
        this.parent = parent;
        this.preview = rgb & 0xffffff;
        this.applyColor = applyColor;
    }

    @Override
    protected void init() {
        boolean opening = input == null;
        panelWidth = Math.min(222, width - 16);
        left = (width - panelWidth) / 2;
        top = (height - HEIGHT) / 2;
        int x = left + 10;
        int contentWidth = panelWidth - 20;
        int fieldWidth = contentWidth / 2;
        if (opening) {
            input = new EditBox(font, x + 5, top + 39, fieldWidth - 10, 13, Component.literal("Hex color"));
            input.setBordered(false);
            input.setTextColor(AtlasTheme.TEXT);
            input.setMaxLength(7);
            input.setValue(hex(preview));
            input.setResponder(value -> {
                invalid = false;
                int color = parseHex(value);
                if (color >= 0) {
                    preview = color;
                }
            });
        } else {
            input.setRectangle(fieldWidth - 10, 13, x + 5, top + 39);
        }
        addRenderableWidget(input);
        if (opening) {
            setInitialFocus(input);
            input.setCursorPosition(input.getValue().length());
            input.setHighlightPos(0);
        }

        int slot = contentWidth / SWATCHES.size();
        for (int i = 0; i < SWATCHES.size(); i++) {
            Swatch swatch = SWATCHES.get(i);
            ColorButton button = new ColorButton(x + slot * i, top + 59, slot - 3, 16, swatch.name(),
                    swatch.rgb(), false, ignored -> input.setValue(hex(swatch.rgb())));
            button.setTooltip(Tooltip.create(Component.literal(swatch.name() + " " + hex(swatch.rgb()))));
            addRenderableWidget(button);
        }

        int cancelWidth = Math.min(64, contentWidth / 3);
        int applyWidth = Math.min(100, contentWidth - cancelWidth - 4);
        int applyX = x + contentWidth - applyWidth;
        addRenderableWidget(new ColorButton(applyX - cancelWidth - 4, top + 91, cancelWidth, 20,
                "Cancel", -1, false, ignored -> onClose()));
        addRenderableWidget(new ColorButton(applyX, top + 91, applyWidth, 20,
                "Apply color", -1, true, ignored -> submit()));
    }

    @Override
    protected void repositionElements() {
        boolean focused = getFocused() == input;
        parent.resize(width, height);
        super.repositionElements();
        if (focused) {
            setInitialFocus(input);
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        parent.extractRenderState(graphics, -1, -1, partialTick);
        graphics.nextStratum();
        graphics.fill(0, 0, width, height, 0xab07131c);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        AtlasTheme.panel(graphics, left, top, panelWidth, HEIGHT);
        int x = left + 10;
        int right = left + panelWidth - 10;
        AtlasTheme.icon(graphics, AtlasTheme.Icon.ROUTE, x + 4, top + 13, AtlasTheme.GOLD);
        AtlasTheme.title(graphics, font, getTitle().getString(), x + 14, top + 9, AtlasTheme.TEXT);
        AtlasTheme.hairline(graphics, x, top + 22, right - x);
        graphics.text(font, "Hex color", x, top + 26, AtlasTheme.MUTED, false);
        AtlasTheme.control(graphics, x, top + 35, input.getWidth() + 10, 18,
                input.isHovered(), input.isFocused());
        int previewLeft = x + input.getWidth() + 16;
        AtlasTheme.chamfer(graphics, previewLeft, top + 35, right - previewLeft, 18, AtlasTheme.INK);
        graphics.fill(previewLeft + 7, top + 42, right - 7, top + 46, 0xff000000 | preview);
        if (invalid) {
            graphics.text(font, AtlasUi.crop(font, "Enter six hex digits, such as #80E8EF", right - x),
                    x, top + 79, ERROR, false);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isConfirmation() && getFocused() == input) {
            submit();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        clearFocus();
        minecraft.gui.setScreen(parent);
    }

    private void submit() {
        int color = parseHex(input.getValue());
        if (color < 0) {
            invalid = true;
            setInitialFocus(input);
            return;
        }
        applyColor.accept(color);
        onClose();
    }

    static String hex(int rgb) {
        return String.format(Locale.ROOT, "#%06X", rgb & 0xffffff);
    }

    static int parseHex(String text) {
        String value = text.strip();
        if (value.startsWith("#")) {
            value = value.substring(1);
        }
        if (value.length() != 6) {
            return -1;
        }
        int packed = 0;
        for (int i = 0; i < value.length(); i++) {
            int digit = Character.digit(value.charAt(i), 16);
            if (digit == -1) {
                return -1;
            }
            packed = (packed << 4) | digit;
        }
        return packed;
    }

    private record Swatch(String name, int rgb) {}

    private final class ColorButton extends Button {
        private final int rgb;
        private final boolean primary;

        ColorButton(int x, int y, int width, int height, String label, int rgb, boolean primary, OnPress press) {
            super(x, y, width, height, Component.literal(label), press, DEFAULT_NARRATION);
            this.rgb = rgb;
            this.primary = primary;
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            if (primary) {
                AtlasTheme.primary(graphics, x, y, getWidth(), getHeight(), isHoveredOrFocused());
            } else {
                AtlasTheme.control(graphics, x, y, getWidth(), getHeight(), isHoveredOrFocused(), rgb == preview);
            }
            if (rgb >= 0) {
                graphics.fill(x + 4, y + 4, x + getWidth() - 4, y + getHeight() - 4, 0xff000000 | rgb);
            } else {
                graphics.centeredText(font, getMessage(), x + getWidth() / 2, y + (getHeight() - 8) / 2,
                        primary ? AtlasTheme.GOLD_DARK : AtlasTheme.TEXT);
            }
        }
    }
}
