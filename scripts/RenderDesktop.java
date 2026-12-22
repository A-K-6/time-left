package dev.calendarquiet.desktop;

import com.formdev.flatlaf.fonts.inter.FlatInterFont;
import com.google.gson.Gson;
import dev.calendarquiet.core.UsageItem;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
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
                "sample", false, true, null, true, false, false, false);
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

    private static JComponent control(Container parent, String label) {
        for (Component child : parent.getComponents()) {
            if (!child.isShowing()) continue;
            if (child instanceof JCheckBox box && label.equals(box.getText())) return box;
            if (child instanceof JLabel l && label.equals(l.getText())
                    && l.getLabelFor() instanceof JComponent input) return input;
            if (child instanceof Container group) {
                var match = control(group, label);
                if (match != null) return match;
            }
        }
        return null;
    }

    // Test the preview in its own modal dialog. Never touch a real calendar or send a system alert.
    private static void reminders(TimerWindow window, Path out, String theme) throws Exception {
        SwingUtilities.invokeLater(() -> button(window, "Settings").doClick(0));
        for (int attempt = 0; attempt < 160; attempt++) {
            var ready = new FutureTask<>(() -> {
                for (var owned : window.getOwnedWindows()) {
                    if (!(owned instanceof JDialog dialog) || !dialog.isShowing()) continue;
                    dialog.validate();
                    var enabled = (JCheckBox) control(dialog, "Event reminders");
                    var timing = (JComboBox<?>) control(dialog, "Reminder time");
                    var test = button(dialog, "Test reminder");
                    if (enabled == null || timing == null || test == null || test.getHeight() == 0) continue;
                    // Wrapped text is initially measured before the viewport has its final width.
                    // Let the layout settle before judging the height or scrolling the group.
                    var group = (JComponent) enabled.getParent();
                    var last = group.getComponent(group.getComponentCount() - 1);
                    if (group.getHeight() - last.getY() - last.getHeight() > enabled.getHeight()) continue;
                    if (enabled.isSelected() || timing.isEnabled() || !"10 min before".equals(timing.getSelectedItem()))
                        throw new AssertionError("Unexpected reminder defaults");
                    enabled.doClick(0);
                    if (!timing.isEnabled() || !test.isEnabled())
                        throw new AssertionError("Cannot configure or test reminders");
                    group.scrollRectToVisible(new Rectangle(group.getSize()));
                    dialog.validate();
                    for (var item : List.of(enabled, timing, test))
                        if (!item.getVisibleRect().getSize().equals(item.getSize()))
                            throw new AssertionError("Clipped reminder setting " + item);
                    capture(dialog.getContentPane(), out.resolve(theme + "-settings.png"));
                    test.doClick(0);
                    dialog.validate();
                    var done = button(dialog.getLayeredPane(), "Done");
                    if (done == null || done.getHeight() < 32 || !done.isEnabled()
                            || !done.getVisibleRect().getSize().equals(done.getSize()))
                        throw new AssertionError("Test reminder has no usable Done action");
                    capture(dialog.getLayeredPane(), out.resolve(theme + "-reminder.png"));
                    done.doClick(0);
                    if (button(dialog.getLayeredPane(), "Done") != null)
                        throw new AssertionError("Done left the preview open");
                    dialog.dispose();
                    return true;
                }
                return false;
            });
            SwingUtilities.invokeAndWait(ready);
            if (ready.get()) return;
            Thread.sleep(25);
        }
        throw new AssertionError("Cannot reach event reminders in Settings");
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

    private static JTabbedPane tabs(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JTabbedPane pane) return pane;
            if (child instanceof Container group) {
                var nested = tabs(group);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    // Synthetic views cover the current setup, denial and retry without opening System Settings.
    // The installed SQLite reader is exercised independently by check-system-history.py.
    private static void systemHistory(TimerWindow window, ForegroundRecorder recorder, Path out, String theme)
            throws Exception {
        recorder.edit(log -> {
            log.enableMonitoring(true);
            log.addApp(LocalDate.now(), "sample.editor", "Editor", 75_000);
            log.addApp(LocalDate.now(), "sample.browser", "Browser", 30_000);
            log.enableMonitoring(false);
            return kotlin.Unit.INSTANCE;
        }).get();
        var denied = new AtomicBoolean(true);
        var source = new SystemHistory(27, day -> {
            if (denied.get()) throw new SecurityException();
            return List.of(new UsageItem("example.editor", "Editor", 145_000),
                    new UsageItem("example.finder", "Finder", 27_000),
                    new UsageItem("example.notes", "Notes", 500));
        }, () -> { throw new AssertionError("Should not open real settings"); });
        SwingUtilities.invokeLater(() -> HistoryKt.showHistory(window, source, recorder, List::of));
        for (String action : List.of("Read app usage", "Retry", "Refresh")) {
            for (int attempt = 0;; attempt++) {
                if (attempt == 180) throw new AssertionError("Missing System history action " + action);
                var ready = new FutureTask<>(() -> {
                    for (Window child : window.getOwnedWindows()) {
                        if (!(child instanceof JDialog dialog) || !dialog.isShowing()) continue;
                        var tabs = tabs(dialog);
                        if (tabs == null || !tabs.getTitleAt(0).contains("2")) continue;
                        tabs.setSelectedIndex(2);
                        dialog.validate();
                        var read = button(dialog, action);
                        if (read == null || !read.isEnabled()) continue;
                        for (var b : List.of(read, button(dialog, "Open Screen Time"))) {
                            if (b.getHeight() == 0 || !b.getVisibleRect().getSize().equals(b.getSize()))
                                throw new AssertionError("Clipped history control " + b.getText()
                                        + " at " + b.getBounds() + ", visible " + b.getVisibleRect());
                        }
                        String state = switch (action) {
                            case "Retry" -> "blocked";
                            case "Refresh" -> "usage";
                            default -> "setup";
                        };
                        capture(dialog.getContentPane(), out.resolve(theme + "-history-" + state + ".png"));
                        if (action.equals("Refresh")) {
                            dialog.dispose();
                        } else {
                            if (action.equals("Retry")) denied.set(false);
                            read.doClick(0);
                        }
                        return true;
                    }
                    return false;
                });
                SwingUtilities.invokeAndWait(ready);
                if (ready.get()) break;
                Thread.sleep(25);
            }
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
                waitForStack(window);
                SwingUtilities.invokeAndWait(() -> {
                    window.validate();
                    if (window.getWidth() > 520) throw new AssertionError("Window cannot narrow to 520");
                    paint(window, out.resolve(theme + "-narrow.png"));
                });
                reminders(window, out, theme);
                firstRunDevices(window, out.resolve(theme + "-devices.png"));
                systemHistory(window, model.getForeground(), out, theme);
            } finally {
                SwingUtilities.invokeAndWait(window::dispose);
            }
        }
    }
}
