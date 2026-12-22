package dev.calendarquiet.desktop;

import com.formdev.flatlaf.fonts.inter.FlatInterFont;
import dev.calendarquiet.core.FocusTiming;
import dev.calendarquiet.core.TimerKind;
import dev.calendarquiet.core.TimerState;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.nio.file.*;
import java.time.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import javax.swing.*;
import kotlin.Unit;

import static dev.calendarquiet.desktop.WorkspaceKt.ui;
import static java.awt.event.KeyEvent.*;
import static java.awt.event.MouseEvent.*;

/** Run with -Duser.timezone=Etc/UTC and an empty -Duser.home. Pass a new directory inside or beside that home. */
public final class CheckCalendar {
    private static final long DAY = 86_400_000L;
    private static final String FOCUS = "Start focus \u00b7 25 min";
    private static final String COPY = "Copy\u2026";
    private static final CalendarSource SOURCE =
            new CalendarSource(DeviceCalendarsKt.SYSTEM + "fixture", "Fixture", 0x346DB0, true, true, false);
    private final AtomicInteger reads = new AtomicInteger(), writes = new AtomicInteger();
    private final List<CalendarFocus> focusRequests = new ArrayList<>();
    private volatile boolean revoked;
    private int watches, shortcut;
    private ScheduleModel model;
    private JFrame window;
    private Timeline grid;
    private CalendarActions actions;
    private Appointment original;

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }

    private static void edt(Runnable action) throws Exception {
        edt(Executors.callable(action));
    }

    private void await(String stage, BooleanSupplier ready) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            if (edt(() -> !model.getLoading() && !model.getWorking() && ready.getAsBoolean())) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Calendar timed out waiting for " + stage);
    }

    private static <T> Stream<T> showing(Container root, Class<T> type) {
        return Arrays.stream(root.getComponents()).filter(Component::isShowing).flatMap(c -> Stream.concat(
                type.isInstance(c) ? Stream.of(type.cast(c)) : Stream.empty(),
                c instanceof Container child ? showing(child, type) : Stream.empty()));
    }

    private void open(Path directory, boolean device) {
        var monday = LocalDate.now().with(DayOfWeek.MONDAY).plusWeeks(1);
        long start = monday.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
        original = new Appointment(device ? SOURCE.getId() : ScheduleKt.LOCAL, device ? "Protected review" : "Review",
                start, start + 3_600_000, "original", false, true, device ? "v1" : null, true, false, false, false);
        model = new ScheduleModel(directory, null, (ranges, hidden) -> {
            reads.incrementAndGet();
            if (revoked) throw new SecurityException("Synthetic revocation");
            return new DeviceData(List.of(SOURCE), List.of(original));
        }, (before, after) -> {
            writes.incrementAndGet();
            throw new AssertionError("Unexpected device write");
        }, changed -> { watches++; return null; }, null, path -> { throw new AssertionError("Unexpected file"); });
        check(!model.getHasExternalCalendar() && model.getEvents().isEmpty(), "Expected an empty calendar");
        var panel = new CalendarPanel(model, () -> Unit.INSTANCE, () -> true,
                item -> Unit.INSTANCE, request -> { focusRequests.add(request); return Unit.INSTANCE; });
        model.setOnChange(() -> { panel.update(); return Unit.INSTANCE; });
        window = new JFrame();
        window.setUndecorated(true);
        window.setAutoRequestFocus(false);
        window.setContentPane(panel);
        window.setSize(ui(1024), ui(680));
        window.setVisible(true);
        grid = showing(panel, Timeline.class).findFirst().orElseThrow();
        actions = showing(panel, CalendarActions.class).findFirst().orElseThrow();
        shortcut = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        model.start();
        panel.open();
        key(VK_J, 0); // Next week, so Monday morning always has a full focus offer.
        if (device) model.useDevice(true, CheckCalendar::saved);
        else model.edit(null, original, CheckCalendar::saved);
    }

    private static Unit saved(String error) {
        check(error == null, "Could not seed calendar: " + error);
        return Unit.INSTANCE;
    }

    private void key(int code, int modifiers) {
        var event = new KeyEvent(grid, KEY_PRESSED, System.currentTimeMillis(), modifiers, code, CHAR_UNDEFINED);
        check(SwingUtilities.processKeyBindings(event), "Unhandled " + KeyStroke.getKeyStrokeForEvent(event));
    }

    private void mouse(int id, int day, int modifiers) {
        if (id == MOUSE_PRESSED) ((JViewport) grid.getParent()).setViewPosition(new Point(0, 8 * ui(64)));
        int x = ui(57) + (grid.getWidth() - ui(57)) * (2 * day + 1) / 14;
        int y = 19 * ui(64) / 2; // 09:30, away from either resize handle
        check(grid.getVisibleRect().contains(x, y), "09:30 outside the calendar viewport");
        grid.dispatchEvent(new MouseEvent(grid, id, System.currentTimeMillis(), modifiers, x, y,
                id == MOUSE_DRAGGED ? 0 : 1, false, id == MOUSE_DRAGGED ? NOBUTTON : BUTTON1));
    }

    private void select() {
        mouse(MOUSE_PRESSED, 0, BUTTON1_DOWN_MASK);
        mouse(MOUSE_RELEASED, 0, 0);
        check(original.equals(grid.getSelected()), "Monday click failed to select the original");
    }

    private void verifyCopy(int days) {
        var rows = model.getEvents();
        var copy = grid.getSelected();
        check(rows.size() == 2 && rows.contains(original) && copy != null && rows.contains(copy) &&
                ScheduleKt.LOCAL.equals(copy.getCalendar()) && !copy.getId().isBlank() &&
                !original.getId().equals(copy.getId()) && original.getTitle().equals(copy.getTitle()) &&
                copy.getStart() == original.getStart() + days * DAY && copy.getEnd() == original.getEnd() + days * DAY,
                "Expected a new selected copy +" + days + "d and unchanged original, got " + rows.size() + " rows");
    }

    private void checkControls(List<String> errors) {
        window.validate();
        var buttons = showing(actions, JButton.class).toList();
        var bounds = new ArrayList<Rectangle>();
        for (var name : List.of(FOCUS, COPY, "Edit", "Delete", "Undo local", "Shortcuts", "Event list")) {
            var button = buttons.stream().filter(b -> name.equals(b.getText())).findFirst().orElse(null);
            if (button == null || !button.isEnabled()) {
                errors.add(name + " missing or disabled at " + actions.getWidth());
                continue;
            }
            var rect = SwingUtilities.convertRectangle(button.getParent(), button.getBounds(), actions);
            if (bounds.stream().anyMatch(rect::intersects)) errors.add(name + " overlaps another action at " + rect);
            bounds.add(rect);
            var visible = button.getVisibleRect();
            int minHeight = ui(name.equals(FOCUS) ? 48 : 32);
            if (button.getWidth() < button.getPreferredSize().width || button.getHeight() < minHeight ||
                    !visible.getSize().equals(button.getSize())) {
                errors.add(name + " clipped at footer width " + actions.getWidth() + ": visible "
                        + visible.width + "x" + visible.height + ", expected "
                        + button.getPreferredSize().width + "x" + Math.max(minHeight, button.getHeight()));
            }
        }
    }

    private void keyboard() throws Exception {
        // Report layout failures after checking the keyboard can still undo the copy.
        var errors = new ArrayList<String>();
        edt(() -> {
            select();
            key(VK_D, 0);
            check(showing(window, JButton.class).anyMatch(b -> b.isSelected() && "Day".equals(b.getText())),
                    "D did not open Day view");
            check(original.equals(grid.getSelected()) && showing(actions, JButton.class)
                    .anyMatch(b -> b.isEnabled() && FOCUS.equals(b.getText())), "No Day focus offer");
            key(VK_D, shortcut | SHIFT_DOWN_MASK);
        });
        await("next-day copy", () -> model.getEvents().size() == 2);
        edt(() -> {
            verifyCopy(1);
            checkControls(errors);
            window.setSize(ui(640), ui(680));
        });
        await("640-unit window", () -> window.getContentPane().getWidth() == ui(640));
        edt(() -> {
            checkControls(errors);
            key(VK_Z, shortcut);
        });
        await("Undo local", () -> model.getEvents().equals(List.of(original)));
        System.out.printf("Day focus, %1$s+Shift+D copied 1 event, %1$s+Z restored 1 original%n",
                KeyEvent.getModifiersExText(shortcut));
        check(errors.isEmpty(), String.join("\n", errors));
    }

    private void focus(Path directory) throws Exception {
        var book = directory.resolve("calendar.json");
        var before = Files.readString(book);
        var modified = Files.getLastModifiedTime(book);
        edt(() -> {
            select();
            var panel = (CalendarPanel) window.getContentPane();
            var idle = new DesktopState(new TimerState().withDurations(17, null, null, null),
                    false, null, false, PanelMode.TIMERS, new ReminderSettings(), Map.of());
            // Hold the real proposal pending at a fixed 11m30s before the selected appointment.
            long now = original.getStart() - 11 * 60_000L - 30_000L;
            panel.tick(now, idle);
            check(focusRequests.isEmpty() && showing(actions, JButton.class)
                    .anyMatch(b -> b.isEnabled() && "Start focus \u00b7 11 min".equals(b.getText())),
                    "Expected the 11-minute offer before pressing F");
            key(VK_F, 0);
            check(focusRequests.size() == 1 && showing(actions, JButton.class)
                    .anyMatch(b -> !b.isEnabled() && "Starting\u2026".equals(b.getText())), "F did not enter pending focus");
            key(VK_F, 0);
            check(focusRequests.size() == 1, "Repeated F submitted more than one pending request");
            var request = focusRequests.get(0);
            check(request.getItem() == grid.getSelected() && request.getProposal().getTiming() == FocusTiming.BEFORE &&
                    request.getProposal().getMinutes() == 11, "Expected 11 whole minutes before the selected event");
            var running = request.start(idle, now);
            var timer = running.getTimers().getActive();
            check(timer != null && timer.getKind() == TimerKind.FOCUS && "Focus".equals(timer.getTitle()) &&
                    timer.getCanPause() && !timer.isPaused() && timer.getPlannedBreakMinutes() == null &&
                    timer.getStartedAt() == now && timer.getDurationMillis() == 11 * 60_000L &&
                    running.getTimers().getFocusMinutes() == 17, "Expected a private 11-minute focus with preset still 17");
            check(running.equals(request.start(running, now + 1)), "Replaying the proposal replaced an active timer");
            panel.tick(now, running);
            panel.focusFinished(null);
            key(VK_F, 0);
            check(focusRequests.size() == 1 && showing(actions, JButton.class)
                    .anyMatch(b -> b.isEnabled() && "View timer".equals(b.getText())), "Active focus offered another start");
            check(!model.getWorking() && model.getEvents().equals(List.of(original)), "Focus changed the calendar");
        });
        check(before.equals(Files.readString(book)) && modified.equals(Files.getLastModifiedTime(book)),
                "Focus rewrote the local calendar");
        System.out.println("F twice produced 1 focus request, 11 minutes, preset 17, repeat ignored, calendar unchanged");
    }

    private void dragToWednesday(boolean cancel) {
        mouse(MOUSE_PRESSED, 0, BUTTON1_DOWN_MASK);
        mouse(MOUSE_DRAGGED, 1, BUTTON1_DOWN_MASK);
        mouse(MOUSE_DRAGGED, 2, BUTTON1_DOWN_MASK | ALT_DOWN_MASK);
        if (cancel) key(VK_ESCAPE, 0);
        mouse(MOUSE_RELEASED, 2, 0); // Option/Alt is no longer down. The drag must remember it.
    }

    private void drag() throws Exception {
        edt(() -> {
            dragToWednesday(true);
            check(!model.getWorking() && model.getEvents().equals(List.of(original)), "Escape committed a drag");
            dragToWednesday(false);
        });
        await("Wednesday copy", () -> model.getEvents().size() == 2);
        edt(() -> verifyCopy(2));
        System.out.println("Option/Alt-drag cancelled once, then copied 1 event to Wednesday");
    }

    private JDialog editor() {
        return Arrays.stream(window.getOwnedWindows()).filter(w -> w.isShowing() && w instanceof JDialog)
                .map(JDialog.class::cast).findFirst().orElse(null);
    }

    private boolean exposesTitle(Container root) {
        return showing(root, JComponent.class).anyMatch(c -> {
            var context = c.getAccessibleContext();
            return Stream.of(c instanceof JTextField field ? field.getText() : null,
                    c instanceof JLabel label ? label.getText() : null, c.getToolTipText(),
                    context == null ? null : context.getAccessibleName(),
                    context == null ? null : context.getAccessibleDescription())
                    .anyMatch(text -> text != null && text.contains(original.getTitle()));
        });
    }

    private void revoke() throws Exception {
        edt(this::select);
        // The real editor runs a nested modal event loop.
        SwingUtilities.invokeLater(() -> key(VK_D, shortcut));
        await("protected duplicate editor", () -> editor() != null && "Duplicate event".equals(editor().getTitle()));
        edt(() -> {
            check(showing(editor(), JTextField.class).anyMatch(t -> original.getTitle().equals(t.getText())) &&
                    showing(editor(), JButton.class).anyMatch(b -> b.isEnabled() && "Save".equals(b.getText())),
                    "Expected the protected title and a live duplicate action before revocation");
            revoked = true;
            model.refresh();
        });
        await("revocation", () -> model.getIssue() != null && model.getDeviceSources().isEmpty() &&
                model.getEvents().isEmpty() && model.getTimerEvents().isEmpty());
        edt(() -> {
            var dialog = editor();
            boolean title = exposesTitle(window) || dialog != null && exposesTitle(dialog);
            boolean save = dialog != null && showing(dialog, JButton.class)
                    .anyMatch(b -> b.isEnabled() && "Save".equals(b.getText()));
            boolean action = showing(actions, JButton.class).anyMatch(b -> b.isEnabled() &&
                    List.of(FOCUS, COPY, "Edit", "Details", "Delete").contains(b.getText()));
            check(!title && !save && !action && grid.getSelected() == null && !model.getCanUndo(),
                    "Revoked duplicate retained title=" + title + ", enabled Save=" + save +
                            ", selection action=" + action + ", selected=" + (grid.getSelected() != null));
        });
    }

    private void run(String stage, Path directory) throws Exception {
        boolean device = stage.equals("revocation");
        try {
            edt(() -> open(directory, device));
            await("initial event", () -> model.getEvents().equals(List.of(original)));
            switch (stage) {
                case "keyboard" -> keyboard();
                case "focus" -> focus(directory);
                case "drag" -> drag();
                case "revocation" -> revoke();
                default -> throw new AssertionError(stage);
            }
            check(writes.get() == 0 && (device ? reads.get() >= 2 && watches > 0 : reads.get() == 0 && watches == 0),
                    "Unexpected synthetic adapter calls");
        } finally {
            edt(() -> {
                if (model != null) model.close();
                if (window != null) window.dispose();
            });
            System.out.printf("%s: synthetic reads=%d watches=%d writes=%d%n", stage, reads.get(), watches, writes.get());
        }
    }

    private static Path scratch(String[] args) throws Exception {
        check(args.length == 1 && "Etc/UTC".equals(System.getProperty("user.timezone")) &&
                System.getProperty("timeleft.calendars") == null, "Use Etc/UTC, no calendar helper and one scratch path");
        Path home = Path.of(System.getProperty("user.home")), output = Path.of(args[0]);
        check(home.isAbsolute() && home.getParent() != null && home.equals(home.normalize())
                && output.equals(output.normalize()) && !home.equals(output)
                && (home.equals(output.getParent()) || home.getParent().equals(output.getParent()))
                && !Files.isSymbolicLink(home), "Use a fresh directory inside or beside an isolated user.home");
        try (var files = Files.list(home)) {
            check(files.allMatch(output::equals), "Expected empty user.home");
        }
        if (Files.notExists(output, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(output);
        check(Files.isDirectory(output, LinkOption.NOFOLLOW_LINKS), "Expected a real output directory");
        try (var files = Files.list(output)) {
            check(files.findAny().isEmpty(), "Refusing to reuse a calendar directory");
        }
        return output;
    }

    public static void main(String[] args) throws Exception {
        var output = scratch(args);
        check(!GraphicsEnvironment.isHeadless(), "Calendar smoke requires a display (use Xvfb on Linux)");
        Locale.setDefault(Locale.US);
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> { error.printStackTrace(); System.exit(1); });
        edt(() -> {
            FlatInterFont.installBasic();
            FlatInterFont.installSemiBold();
            AppearanceKt.installAppearance(false);
        });
        System.out.println("Installed Swing bindings and mouse events only. No physical input, EventKit or EDS.");
        int failures = 0;
        for (String stage : List.of("keyboard", "focus", "drag", "revocation")) {
            try {
                new CheckCalendar().run(stage, Files.createDirectory(output.resolve(stage)));
            } catch (Exception | AssertionError failure) {
                failures++;
                var cause = failure.getCause() == null ? failure : failure.getCause();
                System.err.println("FAILED " + stage + ": " + cause);
                if (!(cause instanceof AssertionError)) failure.printStackTrace();
            }
        }
        check(failures == 0, failures + " of 4 calendar stages failed");
        System.out.println("Passed 4 of 4 calendar stages");
    }
}
