package dev.calendarquiet.desktop;

import com.formdev.flatlaf.fonts.inter.FlatInterFont;
import com.google.gson.Gson;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import javax.imageio.ImageIO;
import javax.swing.*;

/** Paint only the installed client's content, never the runner's desktop. */
public final class RenderDesktop {
    private static DesktopModel sample(boolean dark) throws IOException {
        Path dir = Files.createTempDirectory("time-left-render-");
        long start = System.currentTimeMillis() + 45 * 60_000L;
        Files.writeString(dir.resolve("timer.properties"), "sound=false\ndark=" + dark
                + "\ndailyGoal=4\nday." + LocalDate.now() + "=3\n");
        var demo = new Appointment("time-left:local", "Design review", start, start + 40 * 60_000L,
                "sample", false, true, null, true, false, false);
        Files.writeString(dir.resolve("calendar.json"),
                new Gson().toJson(Map.of("useDevice", false, "appointments", List.of(demo))));
        StateStore store = new StateStore(dir);
        return new DesktopModel(store, store.load(), () -> kotlin.Unit.INSTANCE);
    }

    private static JButton button(Container parent, String label) {
        for (Component child : parent.getComponents()) {
            if (!child.isShowing()) continue;
            if (child instanceof JButton b && label.equals(b.getText())) return b;
            if (child instanceof Container group) {
                var button = button(group, label);
                if (button != null) return button;
            }
        }
        return null;
    }

    private static void paint(TimerWindow window, Path file) {
        var pane = window.getContentPane();
        var button = button(pane, "Start focus");
        if (button == null || !button.isEnabled() || button.getVisibleRect().height < button.getHeight()
                || button.getVisibleRect().width < button.getWidth() || button.getHeight() < 32)
            throw new AssertionError("Start focus unavailable at " + window.getSize()
                    + (button == null ? "" : " has " + button.getVisibleRect() + " for " + button.getSize()));
        capture(pane, file);
    }

    private static void capture(Container pane, Path file) {
        var image = new BufferedImage(pane.getWidth(), pane.getHeight(), BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            pane.printAll(graphics);
            ImageIO.write(image, "png", file.toFile());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        } finally {
            graphics.dispose();
        }
    }

    // Swing can deliver the resize event before the vertical viewport has
    // recomputed its extent. Capture only once Today is reachable below the dial.
    private static void waitForStack(TimerWindow window) throws Exception {
        for (int attempt = 0; attempt < 80; attempt++) {
            var ready = new FutureTask<>(() -> {
                window.validate();
                var button = button(window.getContentPane(), "Start focus");
                if (button == null) return false;
                var workspace = SwingUtilities.getAncestorOfClass(Workspace.class, button);
                if (workspace == null || workspace.getHeight() < workspace.getPreferredSize().height)
                    return false;
                var agenda = workspace.getComponent(1);
                return agenda.getY() > 0 && agenda.getHeight() > 0 &&
                        agenda.getY() + agenda.getHeight() <= workspace.getHeight();
            });
            SwingUtilities.invokeAndWait(ready);
            if (ready.get()) return;
            Thread.sleep(25);
        }
        throw new AssertionError("Narrow timer did not expose a scrollable agenda");
    }

    private static void firstRunDevices(TimerWindow window, Path file) throws Exception {
        SwingUtilities.invokeLater(() -> button(window, "Devices").doClick(0));
        for (int attempt = 0; attempt < 160; attempt++) {
            var ready = new FutureTask<>(() -> {
                for (var owned : window.getOwnedWindows()) {
                    if (!(owned instanceof JDialog dialog) || !dialog.isShowing()) continue;
                    dialog.validate();
                    var sync = button(dialog, "Turn on local sync");
                    var startup = button(dialog, "Start at login");
                    if (sync == null || startup == null || startup.getHeight() == 0) continue;
                    if (!sync.isEnabled() || startup.isEnabled())
                        throw new AssertionError("Unexpected first-run sync or startup choice");
                    for (var b : List.of(sync, startup)) {
                        if (!b.getVisibleRect().getSize().equals(b.getSize()))
                            throw new AssertionError("Clipped control: " + b.getText());
                    }
                    capture(dialog.getContentPane(), file);
                    dialog.dispose();
                    return true;
                }
                return false;
            });
            SwingUtilities.invokeAndWait(ready);
            if (ready.get()) return;
            Thread.sleep(25);
        }
        throw new AssertionError("Cannot reach startup in Devices");
    }

    public static void main(String[] args) throws Exception {
        Path out = Files.createDirectory(Path.of(args[0]));
        SwingUtilities.invokeAndWait(() -> {
            FlatInterFont.installBasic();
            FlatInterFont.installSemiBold();
        });
        for (boolean dark : new boolean[]{false, true}) {
            var model = sample(dark);
            String theme = dark ? "dark" : "light";
            var create = new FutureTask<>(() -> {
                AppearanceKt.installAppearance(dark);
                var frame = new TimerWindow(model, false);
                frame.showWindow();
                return frame;
            });
            SwingUtilities.invokeAndWait(create);
            var window = create.get();
            try {
                SwingUtilities.invokeAndWait(() -> {
                    window.validate();
                    paint(window, out.resolve(theme + ".png"));
                    window.setSize(520, 600);
                });
                waitForStack(window);
                SwingUtilities.invokeAndWait(() -> {
                    window.validate();
                    if (window.getWidth() > 520) throw new AssertionError("Window cannot narrow to 520");
                    paint(window, out.resolve(theme + "-narrow.png"));
                });
                firstRunDevices(window, out.resolve(theme + "-devices.png"));
            } finally {
                SwingUtilities.invokeAndWait(window::dispose);
            }
        }
    }
}
