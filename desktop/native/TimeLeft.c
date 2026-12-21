// Give macOS a native bundle executable to identify when privacy controls
// apply to the bundled JVM and its helpers. Keep the same PID on exec.
#include <limits.h>
#include <mach-o/dyld.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#if defined(__arm64__)
#define RUNTIME "runtime-arm64"
#elif defined(__x86_64__)
#define RUNTIME "runtime-x86_64"
#else
#error Unsupported Mac CPU
#endif

static char *path(const char *prefix, const char *contents, const char *suffix) {
    char *result = NULL;
    if (asprintf(&result, "%s%s%s", prefix, contents, suffix) < 0) exit(1);
    return result;
}

int main(int argc, char **argv) {
    char executable[PATH_MAX], contents[PATH_MAX];
    uint32_t size = sizeof executable;
    if (argc < 1 || _NSGetExecutablePath(executable, &size) || !realpath(executable, contents)) return 1;
    const char suffix[] = "/MacOS/TimeLeft";
    size_t length = strlen(contents);
    if (length < sizeof suffix || strcmp(contents + length - (sizeof suffix - 1), suffix)) return 1;
    contents[length - (sizeof suffix - 1)] = 0;

    char *launch[] = {
        path("", contents, "/" RUNTIME "/Contents/Home/bin/java"),
        path("-Dtimeleft.launcher=", contents, suffix),
        path("-Dtimeleft.panel=", contents, "/MacOS/Panel"),
        path("-Dtimeleft.calendars=", contents, "/MacOS/Calendars"),
        path("-Dtimeleft.bluetooth=", contents, "/MacOS/Bluetooth"),
        "-Xdock:name=Time Left", path("-Xdock:icon=", contents, "/Resources/TimeLeft.icns"),
        "-cp", path("", contents, "/app/*"), "dev.calendarquiet.desktop.MainKt"
    };
    size_t fixed = sizeof launch / sizeof launch[0];
    char **args = calloc(fixed + argc, sizeof *args);
    if (!args) return 1;
    memcpy(args, launch, sizeof launch);
    memcpy(args + fixed, argv + 1, argc * sizeof *argv); // Includes the terminating NULL.
    execv(args[0], args);
    perror("Time Left could not start Java");
    return 1;
}
