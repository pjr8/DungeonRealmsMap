package net.dungeonrealms.map;

import java.util.List;
import net.dungeonrealms.map.AtlasNearbyElite.Encounter;
import net.dungeonrealms.map.AtlasNearbyElite.KillProgress;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix3x2fStack;

/** Displays the possible equipment drops of the named elite in the current area. */
final class AtlasEliteHud {
    private static final int HEADER = 19;
    private static final int NAME_HEIGHT = 10;
    private static final int DROP_HEIGHT = 20;
    private static final int BOTTOM = 3;
    private static final int PADDING = 6;
    private static final int LABEL_OFFSET = 27;
    private static final int COMPACT_HEADER = 16;
    private static final int COMPACT_NAME_HEIGHT = 9;
    private static final int COMPACT_DROP_HEIGHT = 13;
    private static final int COMPACT_BOTTOM = 2;
    private static final int COMPACT_LABEL_OFFSET = 21;
    private static final int PROGRESS_HEIGHT = 15;

    private final AtlasLootView loot = new AtlasLootView();
    private Contents contents;

    static int height(Encounter encounter, boolean showName, boolean compact) {
        if (encounter == null) {
            return 0;
        }
        int rowHeight = compact ? COMPACT_DROP_HEIGHT : DROP_HEIGHT;
        int progressHeight = encounter.progress() == null ? 0 : PROGRESS_HEIGHT;
        return headerHeight(showName, compact) + progressHeight + encounter.point().gear().size() * rowHeight
                + (compact ? COMPACT_BOTTOM : BOTTOM);
    }

    private static int headerHeight(boolean showName, boolean compact) {
        int nameHeight = compact ? COMPACT_NAME_HEIGHT : NAME_HEIGHT;
        return (compact ? COMPACT_HEADER : HEADER) + (showName ? nameHeight : 0);
    }

    void draw(GuiGraphicsExtractor graphics, Font font, MapPack.Layer layer, Encounter encounter, boolean showName,
              int x, int y, int width, boolean compact) {
        MapPack.Point elite = encounter.point();
        KillProgress progress = encounter.progress();
        int height = height(encounter, showName, compact);
        int accent = AtlasTheme.featureColor(layer, elite);
        AtlasTheme.panel(graphics, x, y, width, height);

        int headingY = y + (compact ? 3 : 5);
        int textWidth = width - PADDING * 2;
        if (showName) {
            graphics.text(font, AtlasUi.crop(font, elite.name(), textWidth), x + PADDING, headingY,
                    AtlasTheme.TEXT, false);
            headingY += compact ? COMPACT_NAME_HEIGHT : NAME_HEIGHT;
        }
        if (progress != null) {
            drawProgress(graphics, font, progress, x + PADDING, headingY, textWidth, accent);
            headingY += PROGRESS_HEIGHT;
        }
        drawHeading(graphics, font, layer, elite, accent, x + PADDING, headingY, textWidth);

        int rowY = y + headerHeight(showName, compact) + (progress == null ? 0 : PROGRESS_HEIGHT);
        int rowHeight = compact ? COMPACT_DROP_HEIGHT : DROP_HEIGHT;
        int labelOffset = compact ? COMPACT_LABEL_OFFSET : LABEL_OFFSET;
        AtlasTheme.hairline(graphics, x + PADDING, rowY - 3, textWidth);
        for (Drop drop : drops(font, elite, width - labelOffset - PADDING)) {
            int iconSize = compact ? 12 : 18;
            AtlasTheme.chamfer(graphics, x + PADDING - 1, rowY + 1, iconSize, iconSize, AtlasTheme.INK);
            drawDropIcon(graphics, drop.gear(), x + PADDING, rowY + 2, compact);
            drawDropName(graphics, font, drop, x + labelOffset, rowY, rowHeight);
            rowY += rowHeight;
        }
    }

    private static void drawProgress(GuiGraphicsExtractor graphics, Font font, KillProgress progress,
                                     int x, int y, int width, int accent) {
        String count = progress.kills() + "/" + progress.total();
        int countWidth = font.width(count);
        int room = width - countWidth - 5;
        String label = font.width("Spawn progress") <= room ? "Spawn progress" : "Kills";
        if (font.width(label) <= room) {
            graphics.text(font, label, x, y, AtlasTheme.MUTED, false);
        }
        graphics.text(font, count, x + width - countWidth, y, AtlasTheme.TEXT, false);
        int barTop = y + 10;
        graphics.fill(x, barTop, x + width, barTop + 2, AtlasTheme.INK);
        int fill = (int) Math.round((double) width * progress.kills() / progress.total());
        if (fill > 0) {
            graphics.fill(x, barTop, x + fill, barTop + 2, accent);
        }
    }

    private void drawDropIcon(GuiGraphicsExtractor graphics, MapPack.GearDrop gear, int x, int y, boolean compact) {
        if (!compact) {
            loot.drawItem(graphics, gear, x, y);
            return;
        }
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.translate(x, y).scale(0.625f);
            loot.drawItem(graphics, gear, 0, 0);
        } finally {
            pose.popMatrix();
        }
    }

    private static void drawHeading(GuiGraphicsExtractor graphics, Font font, MapPack.Layer layer, MapPack.Point elite,
                                    int accent, int x, int y, int width) {
        String heading = "Possible drops";
        if (font.width(heading) > width) {
            heading = "Drops";
        }
        Integer level = AtlasEliteLevels.level(layer, elite);
        if (level != null) {
            String label = "Lv. " + level;
            int labelWidth = font.width(label);
            if (font.width(heading) + labelWidth + 6 <= width) {
                graphics.text(font, label, x + width - labelWidth, y, AtlasTheme.CYAN, false);
            }
        }
        graphics.text(font, AtlasUi.crop(font, heading, width), x, y, accent, false);
    }

    private List<Drop> drops(Font font, MapPack.Point elite, int width) {
        if (contents == null || contents.elite() != elite || contents.font() != font || contents.width() != width) {
            contents = new Contents(elite, font, width, elite.gear().stream()
                    .map(item -> wrap(font, item, width)).toList());
        }
        return contents.drops();
    }

    private static Drop wrap(Font font, MapPack.GearDrop item, int width) {
        Component name = Component.literal(item.name().replace('\n', ' ').replace('\r', ' '));
        int wrapWidth = width;
        List<FormattedCharSequence> lines = font.split(name, wrapWidth);
        // Keep the complete name in a two-line row, including long names at compact minimap sizes.
        while (lines.size() > 2) {
            wrapWidth += Math.max(4, width / 8);
            lines = font.split(name, wrapWidth);
        }
        return new Drop(item, lines, (float) width / wrapWidth);
    }

    private static void drawDropName(GuiGraphicsExtractor graphics, Font font, Drop drop, int x, int rowY,
                                     int rowHeight) {
        int lineHeight = font.lineHeight;
        int textHeight = drop.lines().size() * lineHeight;
        float scale = Math.min(drop.scale(), (float) (rowHeight - 1) / textHeight);
        float y = rowY + (rowHeight - textHeight * scale) / 2;
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.translate(x, y).scale(scale);
            int baseline = 0;
            for (FormattedCharSequence line : drop.lines()) {
                graphics.text(font, line, 0, baseline, AtlasTheme.TEXT, false);
                baseline += lineHeight;
            }
        } finally {
            pose.popMatrix();
        }
    }

    private record Contents(MapPack.Point elite, Font font, int width, List<Drop> drops) {}

    private record Drop(MapPack.GearDrop gear, List<FormattedCharSequence> lines, float scale) {}
}
