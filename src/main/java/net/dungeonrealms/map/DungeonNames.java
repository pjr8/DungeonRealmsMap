package net.dungeonrealms.map;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.dungeonrealms.map.mixin.BossHealthOverlayAccessor;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

/** Reads the name of a dungeon from its player-facing title, announcement, or progress bar. */
final class DungeonNames {
    private static final List<Name> NAMES = List.of(
            new Name("bandit_trove", "The Bandit Trove", "Bandit Trove"),
            new Name("conjurers_chapel", "The Conjurer's Chapel", "Conjurers Chapel"),
            new Name("varenglade", "Varenglade", "Varenglade"),
            new Name("infernal_abyss", "The Infernal Abyss", "Infernal Abyss"),
            new Name("crystal_void", "Towers of the Crystalline Void", "Crystal Void"));
    private static final String ENTERED = "You have entered ";
    private static final Pattern BOSS_NAME = Pattern.compile("^(.+?) - Killed [0-9]+/[0-9]+(?: - .*)?$");
    private static final Pattern HUD_GLYPHS = Pattern.compile("\\p{Co}+");
    private static final Pattern HUD_TIME = Pattern.compile("(?:^| +)[0-9]+[ywdhms](?: +[0-9]+[ywdhms])*$");
    private static final FontDescription HUD_FONT = new FontDescription.Resource(
            Identifier.fromNamespaceAndPath("dungeonrealms", "hud"));
    private static final int OBJECTIVES_ANCHOR = 9;
    private static final int HUD_LINE_HEIGHT = 9;
    private static final int MAX_CARD_LINES = 4;
    private static final char SKULL = '\uE035';

    private DungeonNames() {}

    static String idForTitle(String title) {
        for (Name name : NAMES) {
            if (name.title().equals(title)) {
                return name.id();
            }
        }
        return null;
    }

    static String fromTitle(Component title) {
        return title == null ? null : canonical(ChatFormatting.stripFormatting(title.getString()).strip());
    }

    static String fromAnnouncement(String message) {
        String line = ChatFormatting.stripFormatting(message).lines().findFirst().orElse("").strip();
        if (line.startsWith("[Dungeon] ")) {
            line = line.substring("[Dungeon] ".length());
        }
        if (!line.startsWith(ENTERED) || !line.endsWith(".")) {
            return null;
        }
        return canonical(line.substring(ENTERED.length(), line.length() - 1));
    }

    static String fromBossBars(Minecraft client, Map<UUID, Component> staleBars) {
        var overlay = (BossHealthOverlayAccessor) client.gui.hud.getBossOverlay();
        String resolved = null;
        for (var entry : overlay.dungeonrealmsmap$events().entrySet()) {
            Component title = entry.getValue().getName();
            if (title == staleBars.get(entry.getKey())) {
                continue;
            }
            String name = fromBossBar(title);
            if (name != null) {
                if (resolved != null && !resolved.equals(name)) {
                    return null;
                }
                resolved = name;
            }
        }
        return resolved;
    }

    private static String fromBossBar(Component title) {
        if (HUD_FONT.equals(title.getStyle().getFont())) {
            return fromHudCard(title);
        }
        Matcher match = BOSS_NAME.matcher(ChatFormatting.stripFormatting(title.getString()).strip());
        return match.matches() ? canonical(match.group(1)) : null;
    }

    private static String fromHudCard(Component title) {
        Map<Integer, CardRow> rows = new TreeMap<>();
        title.<Void>visit((style, text) -> {
            if (style.getColor() != null) {
                int color = style.getColor().getValue();
                if ((color >>> 16 & 255) == OBJECTIVES_ANCHOR) {
                    int row = color >>> 8 & 255;
                    String visible = HUD_GLYPHS.matcher(text).replaceAll("").strip();
                    boolean skull = text.indexOf(SKULL) >= 0;
                    if (skull || !visible.isEmpty()) {
                        rows.computeIfAbsent(row, key -> new CardRow()).append(visible, skull);
                    }
                }
            }
            return Optional.empty();
        }, Style.EMPTY);

        String resolved = null;
        for (var entry : rows.entrySet()) {
            if (!entry.getValue().skull) {
                continue;
            }
            String name = cardName(rows, entry.getKey());
            if (name != null) {
                if (resolved != null && !resolved.equals(name)) {
                    return null;
                }
                resolved = name;
            }
        }
        return resolved;
    }

    private static String cardName(Map<Integer, CardRow> rows, int firstRow) {
        StringBuilder name = new StringBuilder();
        for (int line = 0; line < MAX_CARD_LINES; line++) {
            CardRow row = rows.get(firstRow + line * HUD_LINE_HEIGHT);
            if (row == null || (line > 0 && row.skull) || row.text.isEmpty()) {
                break;
            }
            appendPart(name, row.text);
            String resolved = canonical(name.toString());
            if (resolved != null) {
                return resolved;
            }
        }
        return null;
    }

    private static void appendPart(StringBuilder text, CharSequence part) {
        if (!part.isEmpty()) {
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(part);
        }
    }

    private static String canonical(String text) {
        for (Name name : NAMES) {
            if (name.title().equalsIgnoreCase(text) || name.announcement().equalsIgnoreCase(text)) {
                return name.title();
            }
        }
        return null;
    }

    private record Name(String id, String title, String announcement) {}

    private static final class CardRow {
        private final StringBuilder text = new StringBuilder();
        private boolean skull;

        void append(String value, boolean hasSkull) {
            skull |= hasSkull;
            appendPart(text, HUD_TIME.matcher(value).replaceFirst(""));
        }
    }
}
