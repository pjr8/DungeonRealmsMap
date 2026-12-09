package net.dungeonrealms.map;

import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;

/** Original atlas silhouettes, drawn as crisp pixel runs with the world map's palette. */
final class AtlasMarkerArt {
    private AtlasMarkerArt() {}

    static Symbol forIcon(String packId, MapPack.Icon icon, String iconId, boolean settlement) {
        if (icon != null && !icon.path().isEmpty()) {
            return null;
        }
        if ("waypoint".equals(iconId)) {
            return Symbol.PIN;
        }
        if (!"dungeonrealms".equals(packId)) {
            return null;
        }
        return switch (iconId) {
            case "dungeon_entrances" -> Symbol.GATE;
            case "altar" -> Symbol.ALTAR;
            case "markets" -> Symbol.MARKET;
            case "bank" -> Symbol.BANK;
            case "anvil" -> Symbol.ANVIL;
            case "dungeoneer" -> Symbol.DUNGEONEER;
            case "npc" -> Symbol.NPC;
            case "territory" -> Symbol.SHIELD;
            case "chaotic" -> Symbol.BOLT;
            case "stronghold" -> Symbol.KEEP;
            case "named" -> settlement ? Symbol.TOWN : Symbol.LANDMARK;
            case "elite" -> Symbol.ELITE;
            case "death" -> Symbol.DEATH;
            default -> null;
        };
    }

    static void draw(GuiGraphicsExtractor graphics, Symbol symbol, int left, int top, int width, int height,
                     int color, boolean emphasized) {
        int main = opaque(color);
        int edge = AtlasTheme.INK;
        int shade = mix(main, edge, 0.38);
        int shine = mix(main, AtlasTheme.TEXT, 0.61);
        int halo = emphasized ? AtlasTheme.GOLD : edge;
        for (Run run : symbol.runs) {
            int paint = switch (run.tone) {
                case '*' -> shine;
                case '#' -> main;
                case '+' -> shade;
                case '-' -> edge;
                default -> halo;
            };
            int x1 = left + scale(run.start, width, symbol.size);
            int x2 = left + scale(run.end, width, symbol.size);
            int y1 = top + scale(run.top, height, symbol.size);
            int y2 = top + scale(run.bottom, height, symbol.size);
            if (x1 < x2 && y1 < y2) {
                graphics.fill(x1, y1, x2, y2, paint);
            }
        }
    }

    private static int scale(int value, int size, int designSize) {
        return (value * size + designSize / 2) / designSize;
    }

    private static int opaque(int color) {
        return 0xff000000 | color;
    }

    private static int mix(int from, int to, double amount) {
        int r = channel(from >>> 16 & 255, to >>> 16 & 255, amount);
        int g = channel(from >>> 8 & 255, to >>> 8 & 255, amount);
        int b = channel(from & 255, to & 255, amount);
        return 0xff000000 | r << 16 | g << 8 | b;
    }

    private static int channel(int from, int to, double amount) {
        return (int) Math.round(from + (to - from) * amount);
    }

    enum Symbol {
        GATE(17, """
                ...###...
                ..#***#..
                .##---##.
                .#+---+#.
                .#+---+#.
                .#+---+#.
                ##+---+##
                #########
                .+++++++.
                """),
        ALTAR(15, """
                ....*....
                ....*....
                ..**#**..
                ...*#*...
                ....*....
                ...#+#...
                ..#####..
                .+++++++.
                .........
                """),
        MARKET(16, """
                ..*#*#*..
                .*#*#*#*.
                *#*#*#*#*
                #*#*#*#*#
                .+.....+.
                .+.+#+.+.
                .+.###.+.
                .#######.
                .........
                """),
        BANK(15, """
                .........
                ..*****..
                .*#####+.
                .*#####+.
                .---*---.
                .###*##+.
                .######+.
                ..+++++..
                .........
                """),
        ANVIL(15, """
                .........
                ..******.
                ****###+.
                .*####+..
                ..+##+...
                ...##....
                ..*##+...
                .#####++.
                .+++++++.
                """),
        DUNGEONEER(15, """
                ......**.
                .....*#*.
                ....*#+..
                ...*#+...
                ..**+....
                .*+#+....
                ..#.+*...
                .#.......
                *........
                """),
        NPC(14, """
                ...***...
                ..*###+..
                ..*###+..
                ...##+...
                ...+++...
                ..*###*..
                .*#####+.
                .##+-+#+.
                ..+++++..
                """),
        SHIELD(15, """
                .*******.
                .#######.
                .###+###.
                .#++#++#.
                .###+###.
                ..##+##..
                ...#+#...
                ....#....
                .........
                """),
        BOLT(15, """
                .....**..
                ....*#...
                ...*#....
                ..*####..
                ..####+..
                ....#+...
                ...#+....
                ..#+.....
                ..+......
                """),
        KEEP(17, """
                .*..*..*.
                .#..#..#.
                .#**#**#.
                .#######.
                .##---##.
                .##-+-##.
                .##---##.
                #+++++++#
                #########
                """),
        LANDMARK(12, """
                .........
                ....*....
                ...***...
                ..**#**..
                .**###**.
                ..**#**..
                ...***...
                ....*....
                .........
                """),
        TOWN(15, """
                ....*....
                ...***...
                ..**#**..
                .*#####*.
                ..#---#..
                ..#-*-#..
                ..#-+-#..
                .++###++.
                .........
                """),
        ELITE(15, """
                .**...**.
                .##***##.
                ..#####..
                .##---##.
                .#-#-#-#.
                ..#####+.
                ...#-#...
                ...+#+...
                .........
                """),
        DEATH(15, """
                ..*****..
                .**###**.
                .#######.
                .#--#--#.
                .#--#--#.
                ..##-##..
                ..#-#-#..
                ..+++++..
                .........
                """),
        PIN(17, """
                ...*.....
                ...****..
                ..*####+.
                ..*#*##+.
                ..*#####.
                ..*+++...
                ..*......
                ..#......
                ..+......
                """),
        PLAYER(17, """
                ....*....
                ....*....
                ...***...
                ...*#*...
                ..**#**..
                ..*###*..
                .**###**.
                .#++-++#.
                #+.....+#
                """);

        private final int markerSize;
        private final int size;
        private final List<Run> runs;

        Symbol(int markerSize, String design) {
            this.markerSize = markerSize;
            String[] rows = design.strip().split("\\R");
            size = rows.length + 2;
            char[][] pixels = new char[size][size];
            for (int row = 0; row < size; row++) {
                for (int column = 0; column < size; column++) {
                    int x = column - 1;
                    int y = row - 1;
                    pixels[row][column] = pixel(rows, x, y);
                    if (pixels[row][column] == '.' && neighbor(rows, x, y)) {
                        pixels[row][column] = '~';
                    }
                }
            }
            List<Run> ordered = new ArrayList<>();
            for (int row = 0; row < size; row++) {
                int start = 0;
                while (start < size) {
                    char tone = pixels[row][start];
                    int end = start + 1;
                    while (end < size && pixels[row][end] == tone) {
                        end++;
                    }
                    if (tone != '.') {
                        addRun(ordered, start, end, row, tone);
                    }
                    start = end;
                }
            }
            runs = List.copyOf(ordered);
        }

        private static void addRun(List<Run> ordered, int start, int end, int row, char tone) {
            for (int i = ordered.size() - 1; i >= 0; i--) {
                Run previous = ordered.get(i);
                if (previous.bottom == row && previous.start == start && previous.end == end
                        && previous.tone == tone) {
                    ordered.set(i, new Run(start, end, previous.top, row + 1, tone));
                    return;
                }
            }
            ordered.add(new Run(start, end, row, row + 1, tone));
        }


        int markerSize() {
            return markerSize;
        }

        double anchorX() {
            return this == PIN ? 0.36 : 0.5;
        }

        double anchorY() {
            return this == PIN ? 0.9 : 0.5;
        }

        private static char pixel(String[] rows, int x, int y) {
            return y < 0 || y >= rows.length || x < 0 || x >= rows[y].length() ? '.' : rows[y].charAt(x);
        }

        private static boolean neighbor(String[] rows, int x, int y) {
            return pixel(rows, x - 1, y) != '.' || pixel(rows, x + 1, y) != '.'
                    || pixel(rows, x, y - 1) != '.' || pixel(rows, x, y + 1) != '.';
        }
    }

    private record Run(int start, int end, int top, int bottom, char tone) {}
}
