import dev.calendarquiet.core.Identity;
import dev.calendarquiet.desktop.LoginStartup;
import java.nio.file.Files;
import java.nio.file.Path;

/** Drive the installed client's startup setting only inside the smoke test's private home. */
final class StartupFixture {
    public static void main(String[] args) throws Exception {
        var home = Path.of(System.getProperty("user.home"));
        var profile = Path.of(args[0]);
        if (!Files.isSameFile(home, Path.of(args[1])) || !profile.normalize().startsWith(home)
                || !Files.isRegularFile(home.resolve(".startup-test")))
            throw new IllegalArgumentException("Expected a disposable home");
        var login = LoginStartup.current(profile);
        if (args[2].equals("off")) {
            login.setEnabled(false);
            return;
        }
        Files.createDirectories(profile.getParent());
        Files.createDirectory(profile);
        new Identity(profile.toFile());
        String peer = new Identity(Files.createDirectory(home.resolve("peer")).toFile()).getId();
        Files.writeString(profile.resolve("nearby.properties"),
                "enabled=true\npeer." + peer + "=Phone\nport=" + Integer.parseInt(args[2]) + "\n");
        Files.writeString(profile.resolve("calendar.json"), "{\"useDevice\":false}");
        login.setEnabled(true);
        if (!login.status().getReady()) throw new AssertionError(login.status().getMessage());
    }
}
