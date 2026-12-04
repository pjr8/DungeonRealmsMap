package net.dungeonrealms.map;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.dungeonrealms.map.AtlasTheme.Icon;

/** Edits a waypoint's name, coordinates and marker appearance without leaving the atlas. */
final class WaypointEditorScreen extends Screen {
    private static final int FRAME_HEIGHT = 155;
    private static final int FIELD_HEIGHT = 17;
    private static final int ERROR = 0xfff0a793;
    private static final double WORLD_LIMIT = 30_000_000.0;
    private static final List<Swatch> COLORS = List.of(
            new Swatch("Brass", AtlasTheme.GOLD),
            new Swatch("Jade", 0xff94d5a5),
            new Swatch("Sky", 0xff91c9f5),
            new Swatch("Coral", 0xffef9f90),
            new Swatch("Lilac", 0xffcbafe9),
            new Swatch("Ivory", 0xfff6efde));

    private final MapScreen parent;
    private final MapRenderer renderer;
    private final MapPack pack;
    private final MapPack.Layer layer;
    private final MapState.Waypoint initial;
    private final boolean existing;
    private final Consumer<MapState.Waypoint> save;
    private final List<IconOption> icons;
    private EditBox name;
    private EditBox x;
    private EditBox y;
    private EditBox z;
    private int left;
    private int top;
    private int frameWidth;
    private int iconIndex;
    private int currentColor;
    private String error;

    WaypointEditorScreen(MapScreen parent, MapRenderer renderer, MapPack pack, MapPack.Layer layer,
                         MapState.Waypoint initial, boolean existing, Consumer<MapState.Waypoint> save) {
        super(Component.literal(existing ? "Edit waypoint" : "New waypoint"));
        this.parent = parent;
        this.renderer = renderer;
        this.pack = pack;
        this.layer = layer;
        this.initial = initial;
        this.existing = existing;
        this.save = save;
        List<IconOption> options = new ArrayList<>();
        options.add(new IconOption("waypoint", "Waypoint"));
        for (MapPack.Icon icon : layer.icons()) {
            if (!"waypoint".equals(icon.id())) {
                options.add(new IconOption(icon.id(), displayName(icon.id())));
            }
        }
        iconIndex = 0;
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).id().equals(initial.icon())) {
                iconIndex = i;
                break;
            }
        }
        if (iconIndex == 0 && !"waypoint".equals(initial.icon())) {
            iconIndex = options.size();
            options.add(new IconOption(initial.icon(), displayName(initial.icon())));
        }
        icons = List.copyOf(options);
        currentColor = initial.color() == 0 ? AtlasTheme.GOLD : initial.color();
    }

    @Override
    protected void init() {
        boolean firstOpen = name == null;
        frameWidth = Math.min(248, width - 16);
        left = (width - frameWidth) / 2;
        top = (height - FRAME_HEIGHT) / 2;
        int content = left + 11;
        int contentWidth = frameWidth - 22;
        int column = (contentWidth - 10) / 3;

        name = field(name, "Name", initial.name(), content, top + 34, contentWidth, 48);
        x = field(x, "X", number(initial.x()), content, top + 62, column, 32);
        y = field(y, "Y", initial.y() == null ? "" : initial.y().toString(), content + column + 5,
                top + 62, column, 12);
        z = field(z, "Z", number(initial.z()), content + (column + 5) * 2, top + 62,
                contentWidth - (column + 5) * 2, 32);

        int colorWidth = paletteWidth();
        int iconWidth = contentWidth - colorWidth - 8;
        EditorButton iconPicker = new EditorButton(content, top + 94, iconWidth, 17, iconLabel(), false, IconKind.PIN,
                button -> {
                    iconIndex = (iconIndex + 1) % icons.size();
                    button.setMessage(iconLabel());
                });
        iconPicker.setTooltip(Tooltip.create(Component.literal("Change waypoint icon")));
        addRenderableWidget(iconPicker);

        int swatchWidth = colorWidth / COLORS.size();
        for (int i = 0; i < COLORS.size(); i++) {
            Swatch swatch = COLORS.get(i);
            SwatchButton widget = new SwatchButton(content + iconWidth + 8 + i * swatchWidth, top + 94,
                    swatchWidth - 1, swatch);
            widget.setTooltip(Tooltip.create(Component.literal(swatch.name())));
            addRenderableWidget(widget);
        }

        int cancelWidth = Math.min(68, contentWidth / 3);
        int saveWidth = Math.min(116, contentWidth - cancelWidth - 6);
        int saveX = content + contentWidth - saveWidth;
        addRenderableWidget(new EditorButton(saveX - cancelWidth - 5, top + 127, cancelWidth, 19,
                Component.literal("Cancel"), false, IconKind.NONE, button -> onClose()));
        addRenderableWidget(new EditorButton(saveX, top + 127, saveWidth, 19,
                Component.literal(existing ? "Save changes" : "Save waypoint"), true, IconKind.CHECK,
                button -> submit()));

        if (firstOpen) {
            setInitialFocus(name);
            name.setCursorPosition(name.getValue().length());
            if (!existing) {
                name.setHighlightPos(0);
            }
        }
    }

    @Override
    protected void repositionElements() {
        EditBox focused = getFocused() instanceof EditBox edit ? edit : null;
        parent.resize(width, height);
        super.repositionElements();
        if (focused != null) {
            setInitialFocus(focused);
        }
    }

    private int paletteWidth() {
        return Math.min(102, Math.max(66, (frameWidth - 22) / 2));
    }

    private EditBox field(EditBox previous, String label, String start, int fieldLeft, int fieldTop,
                          int fieldWidth, int limit) {
        int textOffset = fieldTextOffset();
        int w = fieldWidth - 10;
        int h = FIELD_HEIGHT - textOffset - 1;
        int x = fieldLeft + 5;
        int y = fieldTop + textOffset;
        if (previous != null) {
            previous.setRectangle(w, h, x, y);
            return addRenderableWidget(previous);
        }
        EditBox field = new EditBox(font, x, y, w, h, Component.literal(label));
        field.setBordered(false);
        field.setTextColor(AtlasTheme.TEXT);
        field.setMaxLength(Math.max(limit, start.length()));
        field.setValue(start);
        field.setResponder(value -> error = null);
        return addRenderableWidget(field);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        parent.extractRenderState(graphics, -1, -1, partialTick);
        graphics.nextStratum();
        graphics.fill(0, 0, width, height, 0xab07131c);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        AtlasTheme.panel(graphics, left, top, frameWidth, FRAME_HEIGHT);
        AtlasTheme.icon(graphics, Icon.PIN, left + 15, top + 13, AtlasTheme.GOLD);
        AtlasTheme.title(graphics, font, getTitle().getString(), left + 25, top + 9, AtlasTheme.TEXT);
        AtlasTheme.hairline(graphics, left + 11, top + 22, frameWidth - 22);
        fieldFrame(graphics, name, "Name", mouseX, mouseY);
        fieldFrame(graphics, x, "X", mouseX, mouseY);
        fieldFrame(graphics, y, "Y  Optional", mouseX, mouseY);
        fieldFrame(graphics, z, "Z", mouseX, mouseY);
        graphics.text(font, "Icon", left + 11, top + 83, AtlasTheme.MUTED, false);
        graphics.text(font, "Color", left + frameWidth - 11 - paletteWidth(), top + 83, AtlasTheme.MUTED, false);
        if (error != null) {
            graphics.text(font, font.plainSubstrByWidth(error, frameWidth - 22), left + 11, top + 115, ERROR, false);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private void fieldFrame(GuiGraphicsExtractor graphics, EditBox field, String label, int mouseX, int mouseY) {
        int plateX = field.getX() - 5;
        int plateY = field.getY() - fieldTextOffset();
        AtlasTheme.control(graphics, plateX, plateY, field.getWidth() + 10, FIELD_HEIGHT,
                fieldPlateContains(field, mouseX, mouseY), field.isFocused());
        graphics.text(font, label, plateX, plateY - 9, AtlasTheme.MUTED, false);
    }

    private int fieldTextOffset() {
        return Math.max(1, (FIELD_HEIGHT - font.lineHeight) / 2);
    }

    private boolean fieldPlateContains(EditBox field, double mouseX, double mouseY) {
        int left = field.getX() - 5;
        int top = field.getY() - fieldTextOffset();
        return mouseX >= left && mouseX < left + field.getWidth() + 10 && mouseY >= top && mouseY < top + FIELD_HEIGHT;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            return false;
        }
        for (EditBox field : List.of(name, x, y, z)) {
            if (fieldPlateContains(field, event.x(), event.y())) {
                setInitialFocus(field);
                field.onClick(event, doubleClick);
                setDragging(true);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        clearFocus();
        minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isConfirmation() && getFocused() instanceof EditBox) {
            submit();
            return true;
        }
        return super.keyPressed(event);
    }

    private void submit() {
        String newName = name.getValue().strip();
        if (newName.isEmpty()) {
            invalid(name, "Enter a waypoint name");
            return;
        }
        double newX;
        double newZ;
        Integer newY;
        try {
            newX = coordinate(x.getValue());
        } catch (NumberFormatException ignored) {
            invalid(x, "Enter a valid X coordinate");
            return;
        }
        try {
            newZ = coordinate(z.getValue());
        } catch (NumberFormatException ignored) {
            invalid(z, "Enter a valid Z coordinate");
            return;
        }
        try {
            String value = y.getValue().strip();
            newY = value.isEmpty() ? null : Integer.valueOf(value);
        } catch (NumberFormatException ignored) {
            invalid(y, "Y must be a whole block coordinate");
            return;
        }

        save.accept(new MapState.Waypoint(initial.id(), newName, newX, newY, newZ, icons.get(iconIndex).id(),
                currentColor));
        onClose();
    }

    private void invalid(EditBox field, String message) {
        error = message;
        setInitialFocus(field);
        field.setCursorPosition(field.getValue().length());
        field.setHighlightPos(0);
    }

    private Component iconLabel() {
        return Component.literal(icons.get(iconIndex).name());
    }

    private static double coordinate(String value) {
        double parsed = Double.parseDouble(value.strip());
        if (!Double.isFinite(parsed) || Math.abs(parsed) > WORLD_LIMIT) {
            throw new NumberFormatException("Out of bounds");
        }
        return parsed;
    }

    private static String number(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value);
    }

    private static String displayName(String id) {
        String spaced = id.replace('-', ' ').replace('_', ' ');
        return spaced.substring(0, 1).toUpperCase(Locale.ROOT) + spaced.substring(1);
    }

    private enum IconKind { NONE, PIN, CHECK }

    private record IconOption(String id, String name) {}

    private record Swatch(String name, int argb) {}

    private final class EditorButton extends Button {
        private final boolean primary;
        private final IconKind symbol;

        EditorButton(int x, int y, int width, int height, Component label, boolean primary, IconKind symbol,
                     OnPress onPress) {
            super(x, y, width, height, label, onPress, DEFAULT_NARRATION);
            this.primary = primary;
            this.symbol = symbol;
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int centerY = y + getHeight() / 2;
            boolean focused = isHoveredOrFocused();
            if (primary) {
                AtlasTheme.primary(graphics, x, y, getWidth(), getHeight(), focused);
            } else {
                AtlasTheme.control(graphics, x, y, getWidth(), getHeight(), focused, false);
            }
            int color = primary ? AtlasTheme.GOLD_DARK : AtlasTheme.TEXT;
            int labelLeft = x + 6;
            int available = getWidth() - 12;
            switch (symbol) {
                case PIN -> {
                    renderer.drawLegendIcon(graphics, pack, layer, icons.get(iconIndex).id(), currentColor,
                            x + 10, centerY, 11);
                    AtlasTheme.icon(graphics, Icon.CHEVRON, x + getWidth() - 8, centerY, AtlasTheme.MUTED);
                    labelLeft = x + 19;
                    available -= 23;
                }
                case CHECK -> {
                    AtlasTheme.icon(graphics, Icon.CHECK, x + 12, centerY, color);
                    labelLeft = x + 22;
                    available -= 16;
                }
                case NONE -> { }
            }
            String label = font.plainSubstrByWidth(getMessage().getString(), Math.max(0, available));
            if (symbol == IconKind.NONE) {
                labelLeft = x + (getWidth() - font.width(label)) / 2;
            }
            graphics.text(font, label, labelLeft, centerY - 3, color, false);
        }
    }

    private final class SwatchButton extends Button {
        private final Swatch swatch;

        SwatchButton(int x, int y, int width, Swatch swatch) {
            super(x, y, width, 17, Component.literal(swatch.name()),
                    ignored -> currentColor = swatch.argb(), DEFAULT_NARRATION);
            this.swatch = swatch;
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            boolean selected = currentColor == swatch.argb();
            AtlasTheme.control(graphics, x, y, getWidth(), getHeight(), isHoveredOrFocused(), selected);
            int size = Math.min(9, getWidth() - 4);
            int left = x + (getWidth() - size) / 2;
            int top = y + (getHeight() - size) / 2;
            graphics.fill(left, top, left + size, top + size, swatch.argb());
        }
    }
}
