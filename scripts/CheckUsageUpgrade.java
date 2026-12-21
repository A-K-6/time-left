import dev.calendarquiet.core.ScreenTime;
import dev.calendarquiet.core.UsageItem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/** Run with the previous and current app libraries in check-desktop-upgrade.sh's fresh profile. */
final class CheckUsageUpgrade {
    public static void main(String[] args) throws Exception {
        var state = Path.of(args[1]);
        var stamp = Long.parseLong(Files.readString(state.resolve(".test-epoch")).trim());
        var day = Instant.ofEpochMilli(stamp).atZone(ZoneId.systemDefault()).toLocalDate();
        boolean seed = args[0].equals("seed");
        var folder = state.resolve("screen-time");
        if (seed ? !Files.notExists(folder) : !args[0].equals("check") || !Files.isDirectory(folder))
            throw new IllegalArgumentException("Expected a disposable upgrade fixture");
        try (var saved = new ScreenTime(state.toFile(), LocalDate::now)) {
            if (seed) {
                saved.enableMonitoring(true);
                saved.addApp(day, "example.editor", "Editor", 2_000);
                saved.addApp(day, "example.notes", "Notes", 500);
                saved.addApp(day, "example.editor", "Editor", 3_000);
                saved.enableMonitoring(false);
                saved.mark("example.notes", false, true);
            }
            var report = saved.localDay(day);
            var apps = List.of(new UsageItem("example.editor", "Editor", 5_000),
                    new UsageItem("example.notes", "Notes", 500));
            if (saved.getMonitoring() || saved.getSharing() || saved.getSitesEnabled()
                    || report.getUnreadable() || !Long.valueOf(5_500).equals(report.getScreenMs())
                    || report.getDistractingMs() != 500 || !report.getApps().equals(apps))
                throw new AssertionError("App durations, marks or recording preferences changed");
        }
        if (!seed) System.out.println("Preserved both app times, the local mark and recording choices");
    }
}
