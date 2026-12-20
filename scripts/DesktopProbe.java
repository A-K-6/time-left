import java.awt.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.concurrent.*;
import javax.swing.*;

/** Use scripts/benchmark-desktop.sh under a dedicated Xvfb display. */
public final class DesktopProbe {
    private static <T> T edt(Callable<T> read) throws Exception {
        FutureTask<T> job = new FutureTask<>(read);
        EventQueue.invokeLater(job);
        return job.get(10, TimeUnit.SECONDS);
    }

    private static JButton find(Container parent, String label) {
        for (Component child : parent.getComponents()) {
            if (!child.isShowing()) continue;
            if (child instanceof JButton b && label.equals(b.getText()) && b.isEnabled()) return b;
            if (child instanceof Container group) {
                JButton result = find(group, label);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static void waitFor(Callable<Boolean> ready) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!edt(ready)) {
            if (System.nanoTime() > end) throw new TimeoutException("Timed out waiting for the timer");
            Thread.sleep(2);
        }
    }

    private static JFrame timer;
    private static void sample(String name, long from) {
        System.out.printf(java.util.Locale.ROOT, "%s_ms %.2f%n", name, (System.nanoTime() - from)/1e6);
    }

    public static void main(String[] args) throws Exception {
        // Never start in the user's profile. The script creates an empty one for every run.
        Path profile = Path.of(System.getenv("XDG_STATE_HOME"));
        if (!System.getProperty("os.name").equals("Linux") || !profile.isAbsolute() ||
                !Files.isRegularFile(profile.resolve(".benchmark")) || Files.exists(profile.resolve("time-left")))
            throw new IllegalStateException("Use an isolated, empty test profile");
        long start = System.nanoTime();
        Class.forName("dev.calendarquiet.desktop.MainKt").getMethod("main").invoke(null);
        waitFor(() -> {
            for (Window w : Window.getWindows()) {
                if (w instanceof JFrame f && f.isShowing() && find(f, "Start focus") != null) {
                    timer = f;
                    RepaintManager.currentManager(f).paintDirtyRegions();
                    Toolkit.getDefaultToolkit().sync();
                    return true;
                }
            }
            return false;
        });
        sample("startup", start);
        for (int i = 0; i < 4; i++) {
            edt(() -> { timer.setVisible(false); return null; });
            long warm = System.nanoTime();
            edt(() -> {
                timer.setVisible(true);
                RepaintManager.currentManager(timer).paintDirtyRegions();
                Toolkit.getDefaultToolkit().sync();
                return null;
            });
            sample("reshow", warm);
        }
        String[] actions = {"Start focus", "Pause", "Resume", "Reset"};
        String[] after = {"Pause", "Resume", "Pause", "Start focus"};
        for (int repeat = 0; repeat < 5; repeat++) {
            for (int i = 0; i < actions.length; i++) {
                String action = actions[i], next = after[i];
                long t = System.nanoTime();
                edt(() -> { find(timer, action).doClick(0); return null; });
                waitFor(() -> find(timer, next) != null);
                sample("action", t);
            }
        }
        if (args.length > 0) {
            var os = (com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
            Thread.sleep(2000);
            long cpu = os.getProcessCpuTime();
            Thread.sleep(Integer.parseInt(args[0]));
            System.out.println("idle_cpu_ms " + (os.getProcessCpuTime() - cpu)/1_000_000);
            System.out.println("heap_bytes " + ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
        }
        // Keep calendar initialization outside the timer-only and idle samples.
        if (edt(() -> find(timer, "Open calendar") != null)) {
            for (int i = 0; i < 4; i++) {
                long open = System.nanoTime();
                edt(() -> { find(timer, "Open calendar").doClick(0); return null; });
                waitFor(() -> find(timer, "Week") != null);
                edt(() -> {
                    RepaintManager.currentManager(timer).paintDirtyRegions();
                    Toolkit.getDefaultToolkit().sync();
                    return null;
                });
                sample(i == 0 ? "calendar_first" : "calendar_reshow", open);
                edt(() -> { find(timer, "‹  Timer").doClick(0); return null; });
                waitFor(() -> find(timer, "Open calendar") != null);
            }
        }
        edt(() -> { timer.dispose(); return null; });
    }
}
