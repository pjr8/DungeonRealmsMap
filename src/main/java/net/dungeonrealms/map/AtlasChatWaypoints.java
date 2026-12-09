package net.dungeonrealms.map;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

/** Adds local waypoint actions to the displayed copy of incoming chat. */
public final class AtlasChatWaypoints {
    private static final Identifier WAYPOINT = Identifier.fromNamespaceAndPath(DungeonRealmsMapClient.ID, "waypoint");
    private static final String LOCAL_TOKEN = UUID.randomUUID() + "/";
    private static final HoverEvent HINT = new HoverEvent.ShowText(Component.translatable("chat.dungeonrealmsmap.waypoint"));
    private static final String BLOCK = AtlasSearch.BLOCK;
    private static final String GAP = "[,\\h]+";
    private static final String AXIS_GAP = "\\h*[:=]?\\h*";
    private static final String INTEGER = "[+-]?\\d+";
    private static final Pattern LABELED = Pattern.compile("(?i)(?<![\\p{L}\\p{N}_])x" + AXIS_GAP + BLOCK + GAP
            + "(?:y" + AXIS_GAP + INTEGER + GAP + ")?z" + AXIS_GAP + BLOCK + "(?![\\p{L}\\p{N}_]|\\.\\d)");
    private static final Pattern TRIPLE = Pattern.compile("(?i)(?:^|[>:\\[»]|\\b(?:coords?|coordinates?|waypoint|at)\\b"
            + "\\h*[:=]?)\\h*(" + BLOCK + GAP + INTEGER + GAP + BLOCK + ")(?=\\h*(?:$|]|[!?]|[.,](?!\\h*\\d)))");

    private static MapController controller;

    private record Link(int start, int end) {}

    private record Span(int start, int end, Style style) {
        boolean overlaps(int from, int to) {
            return start < to && end > from;
        }
    }

    private AtlasChatWaypoints() {}

    static void register(MapController mapController) {
        controller = mapController;
    }

    /** Adds waypoint links while preserving existing chat actions. */
    public static GuiMessage forDisplay(GuiMessage message) {
        if (controller == null || controller.liveLayer() == null || message.source() == GuiMessageSource.SYSTEM_CLIENT) {
            return message;
        }

        StringBuilder rendered = new StringBuilder();
        List<Span> spans = new ArrayList<>();
        message.content().visit((style, part) -> {
            int start = rendered.length();
            rendered.append(part);
            spans.add(new Span(start, rendered.length(), style));
            return Optional.empty();
        }, Style.EMPTY);

        String text = rendered.toString();
        List<Link> links = new ArrayList<>();
        collectLinks(LABELED.matcher(text), 0, links);
        collectLinks(TRIPLE.matcher(text), 1, links);
        if (links.isEmpty()) {
            return message;
        }
        links.sort(Comparator.comparingInt(Link::start));

        MutableComponent linked = Component.empty();
        int cursor = 0;
        for (Link link : links) {
            if (link.start() < cursor) {
                continue;
            }
            ClickEvent action = new ClickEvent.Custom(WAYPOINT,
                    Optional.of(StringTag.valueOf(LOCAL_TOKEN + text.substring(link.start(), link.end()))));
            boolean hasAction = spans.stream().anyMatch(span -> span.style().getClickEvent() != null
                    && span.overlaps(link.start(), link.end()));
            if (hasAction) {
                appendRange(linked, text, spans, cursor, link.end(), null);
                linked.append(Component.translatable("chat.dungeonrealmsmap.waypoint_action")
                        .withStyle(waypointStyle(Style.EMPTY, action)));
            } else {
                appendRange(linked, text, spans, cursor, link.start(), null);
                appendRange(linked, text, spans, link.start(), link.end(), action);
            }
            cursor = link.end();
        }
        if (cursor == 0) {
            return message;
        }
        appendRange(linked, text, spans, cursor, text.length(), null);
        return new GuiMessage(message.addedTime(), linked, message.signature(), message.source(), message.tag());
    }

    private static void collectLinks(Matcher matcher, int group, List<Link> links) {
        while (matcher.find()) {
            if (AtlasSearch.coordinates(matcher.group(group)) != null) {
                links.add(new Link(matcher.start(group), matcher.end(group)));
            }
        }
    }

    private static void appendRange(MutableComponent result, String text, List<Span> spans, int start, int end,
                                    ClickEvent action) {
        if (start >= end) {
            return;
        }
        for (Span span : spans) {
            if (!span.overlaps(start, end)) {
                continue;
            }
            Style style = action == null ? span.style() : waypointStyle(span.style(), action);
            result.append(Component.literal(text.substring(Math.max(start, span.start()), Math.min(end, span.end())))
                    .withStyle(style));
        }
    }

    private static Style waypointStyle(Style style, ClickEvent action) {
        Style link = style.withClickEvent(action).withUnderlined(true);
        if (style.getColor() == null) {
            link = link.withColor(ChatFormatting.AQUA);
        }
        if (style.getHoverEvent() == null) {
            link = link.withHoverEvent(HINT);
        }
        return link;
    }

    /** Handles waypoint links locally and consumes the custom action before vanilla sends it. */
    public static boolean handleClick(Style style) {
        if (!(style.getClickEvent() instanceof ClickEvent.Custom action) || !WAYPOINT.equals(action.id())) {
            return false;
        }
        String payload = action.payload().flatMap(Tag::asString).orElse("");
        if (!payload.startsWith(LOCAL_TOKEN)) {
            return false;
        }
        if (controller != null) {
            AtlasSearch.Coordinates coordinates = AtlasSearch.coordinates(payload.substring(LOCAL_TOKEN.length()));
            if (coordinates != null) {
                MapPack.Layer target = controller.setSharedWaypoint(coordinates);
                if (target != null) {
                    Minecraft.getInstance().gui.hud.setOverlayMessage(
                            Component.translatable("chat.dungeonrealmsmap.waypoint_set", target.name()), false);
                }
            }
        }
        return true;
    }
}
