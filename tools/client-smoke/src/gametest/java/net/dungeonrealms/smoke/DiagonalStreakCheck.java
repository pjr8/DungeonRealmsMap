package net.dungeonrealms.smoke;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import javax.imageio.ImageIO;

/** Detects the reported bundle of long, thin dark diagonals in the atlas interior. */
final class DiagonalStreakCheck {
    private static final int COLUMN_STEP = 2;

    private DiagonalStreakCheck() {}

    static boolean hasStreaks(Path screenshot) throws IOException {
        BufferedImage image = ImageIO.read(screenshot.toFile());
        int width = image.getWidth();
        int height = image.getHeight();
        int left = width / 20;
        int right = width - left;
        int top = height / 10;
        int bottom = height * 9 / 10;
        int spacing = Math.max(2, Math.round(height / 300f));
        int[][] luminance = readLuminance(image, left, right, top - spacing * 2, bottom + spacing * 2);
        boolean[][] dark = new boolean[height][width];
        int[] darkX = new int[(right - left + 1) / COLUMN_STEP * (bottom - top)];
        int[] darkY = new int[darkX.length];
        int darkCount = 0;

        for (int y = top; y < bottom; y++) {
            for (int x = left; x < right; x += COLUMN_STEP) {
                int current = luminance[y][x];
                int near = Math.min(luminance[y - spacing][x], luminance[y + spacing][x]);
                int far = Math.min(luminance[y - 2 * spacing][x], luminance[y + 2 * spacing][x]);
                int surrounding = Math.max(near, far);
                if (surrounding >= 43 && surrounding - current >= 17 && current * 100 <= surrounding * 73) {
                    dark[y][x] = true;
                    darkX[darkCount] = x;
                    darkY[darkCount++] = y;
                }
            }
        }

        // Vote for diagonals, then confirm each candidate covers most of one continuous span.
        int columns = (right - left) / COLUMN_STEP;
        int minVotes = Math.max(12, columns * 15 / 100);
        boolean[] span = new boolean[columns / 5];
        int[] votes = new int[width * 2 + height + 1];
        for (int sign : new int[]{-1, 1}) {
            for (double angle = 0.12; angle <= 0.65; angle += 1.8 / width) {
                double slope = angle * sign;
                Arrays.fill(votes, 0);
                for (int index = 0; index < darkCount; index++) {
                    int intercept = (int) Math.round(darkY[index] - darkX[index] * slope + width);
                    votes[intercept]++;
                }
                int previous = -5;
                int matchingLines = 0;
                for (int row = 1; row < votes.length - 1; row++) {
                    if (row - previous < 5 || votes[row - 1] + votes[row] + votes[row + 1] < minVotes) {
                        continue;
                    }
                    if (matchesSpan(dark, span, row - width, slope, left, right, top, bottom)) {
                        previous = row;
                        if (++matchingLines == 5) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static int[][] readLuminance(BufferedImage image, int left, int right, int top, int bottom) {
        int[][] light = new int[image.getHeight()][image.getWidth()];
        for (int y = top; y < bottom; y++) {
            for (int x = left; x < right; x += COLUMN_STEP) {
                int rgb = image.getRGB(x, y);
                int red = (rgb >> 16) & 255;
                int green = (rgb >> 8) & 255;
                int blue = rgb & 255;
                light[y][x] = (54 * red + 183 * green + 19 * blue) >> 8;
            }
        }
        return light;
    }

    private static boolean matchesSpan(boolean[][] dark, boolean[] span, int intercept, double slope,
                                       int left, int right, int top, int bottom) {
        int matches = 0;
        for (int x = left; x < right; x += COLUMN_STEP) {
            int y = (int) Math.round(intercept + x * slope);
            boolean hit = y > top && y < bottom - 2 && (dark[y - 1][x] || dark[y][x] || dark[y + 1][x]);
            int column = (x - left) / COLUMN_STEP;
            int slot = column % span.length;
            if (column >= span.length && span[slot]) {
                matches--;
            }
            span[slot] = hit;
            if (hit) {
                matches++;
            }
            if (column >= span.length - 1 && matches >= span.length * 68 / 100) {
                return true;
            }
        }
        return false;
    }
}
