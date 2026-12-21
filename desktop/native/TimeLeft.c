// Run the bundled JVM inside the app's native process. Replacing the process
// image with bin/java loses the bundle identity used by macOS privacy controls.
#include <dlfcn.h>
#include <limits.h>
#include <mach-o/dyld.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#if defined(__arm64__)
#define RUNTIME "runtime-arm64"
#elif defined(__x86_64__)
#define RUNTIME "runtime-x86_64"
#else
#error Unsupported Mac CPU
#endif

// The pinned JDK 17 launcher ABI (src/java.base/share/native/libjli/java.h).
typedef int (*Launch)(int, char **, int, const char **, int, const char **,
                      const char *, const char *, const char *, const char *,
                      unsigned char, unsigned char, unsigned char, int);
static Launch launch;

static int run(int argc, char **argv) {
    // Enable classpath wildcard expansion for the packaged app/*.jar files.
    return launch(argc, argv, 0, NULL, 0, NULL, "17", "17", "TimeLeft", "java", 0, 1, 0, 0);
}

static char *path(const char *prefix, const char *contents, const char *suffix) {
    char *result = NULL;
    if (asprintf(&result, "%s%s%s", prefix, contents, suffix) < 0) exit(1);
    return result;
}

int main(int argc, char **argv) {
    // macOS libjli reserves the first thread for Cocoa and calls main again
    // on a second thread with the prepared arguments. Add our options only once.
    if (launch) return run(argc, argv);

    char executable[PATH_MAX], contents[PATH_MAX];
    uint32_t size = sizeof executable;
    if (argc < 1 || _NSGetExecutablePath(executable, &size) || !realpath(executable, contents)) return 1;
    const char suffix[] = "/MacOS/TimeLeft";
    size_t length = strlen(contents);
    if (length < sizeof suffix || strcmp(contents + length - (sizeof suffix - 1), suffix)) return 1;
    contents[length - (sizeof suffix - 1)] = 0;

    void *library = dlopen(path("", contents, "/" RUNTIME "/Contents/Home/lib/libjli.dylib"),
                           RTLD_NOW | RTLD_GLOBAL);
    if (!library || !(launch = (Launch)dlsym(library, "JLI_Launch"))) {
        fputs("Time Left could not load its bundled Java runtime.\n", stderr);
        return 1;
    }
    char *options[] = {
        path("", contents, suffix),
        path("-Dtimeleft.launcher=", contents, suffix),
        path("-Dtimeleft.panel=", contents, "/MacOS/Panel"),
        path("-Dtimeleft.calendars=", contents, "/MacOS/Calendars"),
        path("-Dtimeleft.bluetooth=", contents, "/MacOS/Bluetooth"),
        "-Xdock:name=Time Left", path("-Xdock:icon=", contents, "/Resources/TimeLeft.icns"),
        "-cp", path("", contents, "/app/*"), "dev.calendarquiet.desktop.MainKt"
    };
    size_t fixed = sizeof options / sizeof options[0];
    char **args = calloc(fixed + argc, sizeof *args);
    if (!args) return 1;
    memcpy(args, options, sizeof options);
    memcpy(args + fixed, argv + 1, argc * sizeof *argv); // Includes the terminating NULL.
    return run((int)fixed + argc - 1, args);
}
