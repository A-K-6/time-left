package dev.calendarquiet.desktop;

import com.formdev.flatlaf.fonts.inter.FlatInterFont;
import com.google.gson.Gson;
import dev.calendarquiet.core.CalendarEvent;
import dev.calendarquiet.core.DayTimelineKt;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.image.BufferedImage;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.function.IntConsumer;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import kotlin.Unit;

/**
 * Run under Xvfb with java -cp 'desktop/build/install/time-left/lib/*' scripts/CalendarInteractionProbe.java.
 * The same source can run against the previous distribution. All inputs are synthetic.
 * Timings include layout and raster work on the EDT, excluding display presentation and I/O.
 */
public final class CalendarInteractionProbe {
    private static final LocalDate MONDAY = LocalDate.of(2026, 3, 2);
    private static final ZoneId ZONE = ZoneId.of("America/New_York");
    private static final int WIDTH = 980, HEIGHT = 560;
    private static volatile Object result;

    private static List<Appointment> fortnight() {
        var gson = new Gson();
        var events = new ArrayList<Appointment>();
        String[] names = {"Planning", "Design review · جلسه طراحی و مرور برنامه", "Lunch", "Reading group",
                "Open workshop with the product and engineering teams", "Stand-up", "Studio time"};
        // Two working weeks including a 23-hour Sunday. Several short blocks and a midday overlap.
        for (int d = 0; d < 14; d++) {
            var date = MONDAY.plusDays(d);
            for (int i = 0; i < 25; i++) {
                boolean allDay = i == 24;
                int slot = i >= 9 && i < 14 ? 12 * 60 + (i - 9) * 3 : 7 * 60 + 30 * i;
                var start = allDay ? date.atStartOfDay(ZONE) : date.atTime(slot / 60, slot % 60).atZone(ZONE);
                var end = allDay ? date.plusDays(1).atStartOfDay(ZONE) : start.plusMinutes(i % 6 == 1 ? 5 : 45);
                // Use the on-disk fields so additive constructor changes do not break comparisons.
                events.add(gson.fromJson(gson.toJson(Map.of(
                        "calendar", "studio", "title", names[(d + i) % names.length], "id", d + "/" + i,
                        "start", start.toInstant().toEpochMilli(), "end", end.toInstant().toEpochMilli(),
                        "busy", true, "editable", true, "allDay", allDay)), Appointment.class));
            }
        }
        return events;
    }

    private static void measure(String name, IntConsumer action) {
        var times = new long[240];
        for (int i = 0; i < times.length + 80; i++) {
            long start = System.nanoTime();
            action.accept(i);
            if (i >= 80) times[i - 80] = System.nanoTime() - start;
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "%s n=%d p50=%.4f p95=%.4f ms%n",
                name, times.length, (times[119] + times[120]) / 2e6, times[227] / 1e6);
    }

    private static void run(List<Appointment> events) {
        FlatInterFont.installBasic();
        FlatInterFont.installSemiBold();
        AppearanceKt.installAppearance(false);
        var sources = List.of(new CalendarSource("studio", "Studio", 0x344EDE, true, true, false));
        var grid = new Timeline(selection -> Unit.INSTANCE, change -> Unit.INSTANCE,
                (old, draft) -> Unit.INSTANCE, date -> Unit.INSTANCE);
        var viewport = new JViewport();
        viewport.setSize(WIDTH, HEIGHT);
        viewport.setView(grid);
        grid.setSize(WIDTH, grid.getPreferredSize().height);
        viewport.setViewSize(new Dimension(WIDTH, grid.getHeight()));
        var image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setClip(0, 0, WIDTH, HEIGHT);
            var day = new ArrayList<CalendarEvent>();
            for (int i = 0; i < 25; i++) day.add(events.get(i).forTimer(i));
            measure("shared-day-layout", i -> result = DayTimelineKt.dayTimeline(day, MONDAY, ZONE, 28f));
            measure("week-navigation", i -> grid.showDays(MONDAY.plusWeeks(i % 2), 7, events, sources));
            measure("unchanged-week", i -> grid.showDays(MONDAY, 7, events, sources));
            measure("scroll-paint", i -> {
                viewport.setViewPosition(new Point(0, 420 + Math.abs(50 - i % 100) * 5));
                viewport.paint(graphics);
            });
            measure("selection-paint", i -> {
                grid.setSelection(List.of(events.get(i % 7 * 25 + 10)));
                viewport.paint(graphics);
            });
            // Catch an empty or incorrectly sized viewport before accepting the numbers.
            int[] pixels = image.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH);
            if (grid.getSelected() == null || viewport.getViewPosition().y == 0 ||
                    Arrays.stream(pixels).distinct().limit(16).count() < 16)
                throw new AssertionError("Viewport did not render the selected week");
        } finally {
            graphics.dispose();
        }
    }

    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone(ZONE));
        Locale.setDefault(Locale.US);
        var events = fortnight();
        SwingUtilities.invokeAndWait(() -> run(events));
    }
}
