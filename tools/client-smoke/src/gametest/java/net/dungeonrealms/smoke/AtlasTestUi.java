package net.dungeonrealms.smoke;

import com.mojang.blaze3d.platform.InputConstants;
import java.awt.image.BufferedImage;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;

/** Drives actual client input and confines test-only reflection to the atlas boundary. */
final class AtlasTestUi {
    static final int HUD_FRAME = 0x45616a;

    private AtlasTestUi() {}

    static void search(ClientGameTestContext context, Screen screen, String query, String expected,
                               boolean captureResults) {
        inputSearch(context, screen, query);
        if (captureResults) {
            context.takeScreenshot(expected.equals("Cyrennica") ? "city-search-results" : "poi-search-results");
        }
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        context.waitFor(client -> {
            Object selected = field(screen, "selectedFeature");
            return selected != null && expected.equals(call(selected, "name"));
        }, 160);
        check(true, "Search ranked and selected " + expected);
    }

    static void inputSearch(ClientGameTestContext context, Screen screen, String query) {
        EditBox edit = context.computeOnClient(client -> screen.children().stream()
                .filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow());
        click(context, edit.getX() + 8, edit.getY() + edit.getHeight() / 2.0);
        context.runOnClient(client -> edit.setValue(""));
        context.getInput().typeChars(query);
        check(context.computeOnClient(client -> edit.getValue().equals(query)), "Typed search " + query);
    }

    static Screen openAtlas(ClientGameTestContext context) {
        context.getInput().pressKey(InputConstants.KEY_M);
        context.waitFor(client -> screenMatches(client.gui.screen(), "MapScreen")
                && field(client.gui.screen(), "layer") != null, 300);
        context.waitTicks(14);
        return context.computeOnClient(client -> client.gui.screen());
    }

    static void closeAtlas(ClientGameTestContext context, Screen screen) {
        clickAction(context, screen, "Close atlas");
        context.waitFor(client -> client.gui.screen() == null);
        context.waitTicks(8);
    }

    static void teleport(ClientGameTestContext context, TestSingleplayerContext world,
                                 double x, double y, double z, float yaw) {
        world.getServer().runCommand(String.format(Locale.ROOT, "tp @a %.1f %.1f %.1f %.1f 0", x, y, z, yaw));
        context.waitFor(client -> client.player != null && Math.abs(client.player.getX() - x) < 1
                && Math.abs(client.player.getZ() - z) < 1, 300);
        world.getConnection().waitForChunksRender();
        context.waitTicks(10);
    }

    static void setGui(ClientGameTestContext context, int width, int height, int scale) {
        context.runOnClient(client -> client.options.guiScale().set(scale));
        context.getInput().resizeWindow(width, height);
        context.waitTicks(5);
        context.runOnClient(client -> {
            var window = client.getWindow();
            window.setGuiScale(scale);
            Screen open = client.gui.screen();
            int guiWidth = window.getGuiScaledWidth();
            int guiHeight = window.getGuiScaledHeight();
            if (open != null && (open.width != guiWidth || open.height != guiHeight)) {
                open.resize(guiWidth, guiHeight);
            }
        });
        context.waitTicks(8);
    }

    static boolean screenMatches(Screen screen, String name) {
        return screen != null && screen.getClass().getSimpleName().equals(name);
    }

    static void clickAction(ClientGameTestContext context, Screen screen, String... accepted) {
        RenderedAction action = requireAction(context, screen, accepted);
        click(context, action.centerX(), action.centerY());
    }

    static RenderedAction requireAction(ClientGameTestContext context, Screen screen, String... accepted) {
        RenderedAction action = findAction(context, screen, accepted);
        if (action == null) {
            List<?> labels = context.computeOnClient(client ->
                    ((List<?>) field(screen, "actions")).stream().map(hit -> call(hit, "label")).toList());
            throw new AssertionError("Missing " + List.of(accepted) + " in rendered actions " + labels);
        }
        return action;
    }

    static RenderedAction findAction(ClientGameTestContext context, Screen screen, String... accepted) {
        return context.computeOnClient(client -> {
            List<?> actions = (List<?>) field(screen, "actions");
            for (Object action : actions.reversed()) {
                if (call(action, "press") == null) {
                    continue;
                }
                String label = ((String) call(action, "label")).toLowerCase(Locale.ROOT);
                if (List.of(accepted).stream().map(candidate -> candidate.toLowerCase(Locale.ROOT))
                        .noneMatch(candidate -> label.equals(candidate) || label.startsWith(candidate + " "))) {
                    continue;
                }
                Object rect = call(action, "rect");
                return new RenderedAction((int) call(rect, "left"), (int) call(rect, "top"),
                        (int) call(rect, "right"), (int) call(rect, "bottom"));
            }
            return null;
        });
    }

    record RenderedAction(int left, int top, int right, int bottom) {
        double centerX() {
            return (left + right) / 2.0;
        }

        double centerY() {
            return (top + bottom) / 2.0;
        }
    }

    static void click(ClientGameTestContext context, double x, double y) {
        move(context, x, y);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(4);
    }

    static void move(ClientGameTestContext context, double x, double y) {
        double[] raw = context.computeOnClient(client -> {
            var window = client.getWindow();
            return new double[] {
                x * window.getScreenWidth() / window.getGuiScaledWidth(),
                y * window.getScreenHeight() / window.getGuiScaledHeight()
            };
        });
        context.getInput().setCursorPos(raw[0], raw[1]);
    }

    static boolean hasColor(Path screenshot, int rgb, int minimumPixels) throws Exception {
        BufferedImage image = ImageIO.read(screenshot.toFile());
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getRGB(x, y) & 0xffffff) == rgb && --minimumPixels == 0) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean hasTerrainOnLeft(Path screenshot) throws Exception {
        BufferedImage image = ImageIO.read(screenshot.toFile());
        var colors = new HashSet<Integer>();
        for (int x = image.getWidth() / 30; x < image.getWidth() * 3 / 13; x += 7) {
            for (int y = image.getHeight() / 4; y < image.getHeight() * 3 / 4; y += 7) {
                colors.add(image.getRGB(x, y) & 0xffffff);
            }
        }
        return colors.size() > 45;
    }

    static List<?> atlasCaptions(Object controller) {
        return list(call(atlasPlan(controller), "layout"), "captions");
    }

    static Object atlasPlan(Object controller) {
        return field(call(controller, "renderer"), "fullscreenPlan");
    }

    static List<?> list(Object object, String name) {
        return (List<?>) call(object, name);
    }

    static Object field(Object object, String name) {
        try {
            Field field = object.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(object);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(name, exception);
        }
    }

    static Object call(Object object, String name, Object... args) {
        Method selected = null;
        for (Method method : object.getClass().getDeclaredMethods()) {
            if (!method.getName().equals(name) || !matches(method.getParameterTypes(), args)) {
                continue;
            }
            if (selected != null) {
                throw new IllegalStateException("Ambiguous test selector " + object.getClass().getSimpleName() + "." + name);
            }
            selected = method;
        }
        String selector = object.getClass().getSimpleName() + "." + name;
        if (selected == null) {
            throw new IllegalStateException("Missing test selector " + selector);
        }
        try {
            selected.setAccessible(true);
            return selected.invoke(object, args);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(selector, exception);
        }
    }

    private static boolean matches(Class<?>[] parameters, Object[] arguments) {
        if (parameters.length != arguments.length) {
            return false;
        }
        for (int index = 0; index < parameters.length; index++) {
            Class<?> parameter = parameters[index];
            Object argument = arguments[index];
            if (argument == null ? parameter.isPrimitive()
                    : !MethodType.methodType(parameter).wrap().returnType().isInstance(argument)) {
                return false;
            }
        }
        return true;
    }

    static void check(boolean passed, String text) {
        if (!passed) {
            throw new AssertionError(text);
        }
        System.out.println("Verified: " + text);
    }
}
