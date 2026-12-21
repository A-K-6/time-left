import dev.calendarquiet.core.UsageItem;
import dev.calendarquiet.desktop.BrowserHistory;
import dev.calendarquiet.desktop.SystemHistory;
import dev.calendarquiet.desktop.SystemHistoryKt;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/** Exercise the installed reader in a disposable home. Never run against the account's history. */
final class CheckSystemHistory {
    public static void main(String[] args) throws Exception {
        Path home = Path.of(System.getProperty("user.home"));
        if (!Files.isSameFile(home, Path.of(args[0])) || !Files.isRegularFile(home.resolve(".history-test")))
            throw new IllegalArgumentException("Expected a disposable home");
        LocalDate day = LocalDate.parse(args[1]);
        String expected = args[2];
        List<UsageItem> rows;
        boolean mac = args[3].equals("mac");
        if (expected.equals("browser")) {
            var history = new BrowserHistory(home, home.resolve(".config"), mac);
            var profiles = history.profiles();
            if (profiles.size() != 2) throw new AssertionError("Expected two disposable profiles");
            for (var profile : profiles) {
                String host = profile.getFirefox() ? "research.example" : "work.example";
                var totals = Map.of(day, List.of(new UsageItem(host, host, 7_000)));
                if (!totals.equals(history.read(profile)))
                    throw new AssertionError("Incorrect measured time for " + profile.getBrowser());
            }
            return;
        }
        try {
            if (mac) {
                var history = new SystemHistory();
                if (history.getMacVersion() == null) throw new AssertionError("Not a Mac");
                if (expected.equals("settings") && "github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))) {
                    history.getOpenScreenTime().invoke();
                    return;
                }
                rows = history.getRead().invoke(day);
            } else {
                var db = home.resolve("Library/Application Support/Knowledge/knowledgeC.db");
                var zone = ZoneId.systemDefault();
                long from = day.atStartOfDay(zone).toInstant().toEpochMilli();
                long until = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
                rows = SystemHistoryKt.macUsage(db, from, until, args[3],
                        ids -> Map.of("com.apple.finder", "Finder"));
            }
        } catch (Exception failure) {
            var issue = SystemHistoryKt.historyIssue(failure);
            if (!expected.equals(issue.name())) throw new AssertionError("Expected " + expected + ", got " + issue);
            return;
        }
        if ("empty".equals(expected) && rows.isEmpty()) return;
        if (expected.equals("23h") || expected.equals("25h")) {
            long hours = expected.equals("23h") ? 23 : 25;
            if (rows.size() != 1 || !rows.get(0).getId().equals("org.example.AllDay") ||
                    rows.get(0).getMs() != hours * 3_600_000)
                throw new AssertionError("Wrong length for the " + expected + " local day");
            return;
        }
        if (!"usage".equals(expected) || rows.size() != 3) throw new AssertionError("Unexpected report for " + expected);
        var finder = rows.get(0);
        if (!finder.getId().equals("com.apple.finder") || finder.getMs() != 7_000 ||
                finder.getName().equals(finder.getId()) || finder.getName().isBlank())
            throw new AssertionError("Direct event or local app name missing");
        if (!rows.get(1).equals(new UsageItem("org.example.TestEditor", "org.example.TestEditor", 5_000)) ||
                !rows.get(2).equals(new UsageItem("Notes", "Notes", 500)))
            throw new AssertionError("Incorrect visit union, device filter or short visit");
    }
}
