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

    private static JButton primary(Container parent) {
        for (Component child : parent.getComponents()) {
            if (!child.isShowing()) continue;
            if (child instanceof JButton b && "Start focus".equals(b.getText())) return b;
            if (child instanceof Container group) {
                var button = primary(group);
                if (button != null) return button;
            }
        }
        return null;
    }

    private static void paint(TimerWindow window, Path file) {
        var pane = window.getContentPane();
        var button = primary(pane);
        if (button == null || !button.isEnabled() || button.getVisibleRect().height < button.getHeight()
                || button.getVisibleRect().width < button.getWidth() || button.getHeight() < 32)
            throw new AssertionError("Start focus unavailable at " + window.getSize()
                    + (button == null ? "" : " has " + button.getVisibleRect() + " for " + button.getSize()));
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
                SwingUtilities.invokeAndWait(() -> {
                    window.validate();
                    if (window.getWidth() > 520) throw new AssertionError("Window cannot narrow to 520");
                    paint(window, out.resolve(theme + "-narrow.png"));
                });
            } finally {
                SwingUtilities.invokeAndWait(window::dispose);
            }
        }
    }
}
