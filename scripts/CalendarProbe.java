import dev.calendarquiet.core.CalendarDatesKt;
import dev.calendarquiet.core.CalendarEvent;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** After :desktop:installDist, run java -cp 'desktop/build/install/time-left/lib/*' scripts/CalendarProbe.java. */
public class CalendarProbe {
    private static final YearMonth month = YearMonth.of(2026, 3);
    private static final ZoneId zone = ZoneId.of("America/New_York");

    private static Map<LocalDate, List<CalendarEvent>> reference(List<CalendarEvent> input) {
        var days = new LinkedHashMap<LocalDate, List<CalendarEvent>>();
        var order = Comparator.comparing(CalendarEvent::getAllDay).reversed().thenComparingLong(CalendarEvent::getStart);
        for (int i = 1; i <= month.lengthOfMonth(); i++) {
            var date = month.atDay(i);
            var events = new ArrayList<CalendarEvent>();
            for (var event : input) if (CalendarDatesKt.occursOn(event, date, zone)) events.add(event);
            events.sort(order);
            days.put(date, events);
        }
        return days;
    }

    private static void measure(String name, Map<LocalDate, List<CalendarEvent>> expected,
                                Supplier<Map<LocalDate, List<CalendarEvent>>> group) {
        double[] times = new double[30];
        for (int i = -5; i < times.length; i++) {
            long start = System.nanoTime();
            var value = group.get();
            if (i >= 0) times[i] = (System.nanoTime() - start) / 1e6;
            if (!expected.equals(value)) throw new AssertionError("Different calendar rows");
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "%s · p50 %.3f p95 %.3f max %.3f ms%n",
            name, (times[14] + times[15]) / 2, times[28], times[29]);
    }

    public static void main(String[] args) {
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        for (int count : new int[]{500, 10000}) {
            var events = new ArrayList<CalendarEvent>();
            for (int i = 0; i < count; i++) {
                long at = start + (i * 1711L % (31 * 1440)) * 60000;
                events.add(new CalendarEvent(i, 1, "Work", "", at, at + 1800000, i % 25 == 0, false, true, null));
            }
            var expected = reference(events);
            measure(count + " reference", expected, () -> reference(events));
            measure(count + " month", expected, () -> CalendarDatesKt.calendarMonth(events, month, zone));
        }
    }
}
