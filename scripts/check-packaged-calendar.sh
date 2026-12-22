#!/usr/bin/env bash
# Only on a disposable desktop. Exercise Swing with the installed JARs and a synthetic source.
set -euo pipefail
root=${1:?Pass the installed app directory}
case "$(uname -s)" in
    Darwin)
        lib="$root/Contents/app"
        compiler="$(/usr/libexec/java_home -v 17)/bin/javac"
        runtime="$root/Contents/runtime-$(uname -m)/Contents/Home/bin/java"
        ;;
    Linux)
        # jpackage strips the java launcher on Linux. Use the build JDK with the packaged JARs.
        lib="$root/lib/app"
        compiler=javac
        runtime=java
        ;;
    *) exit 2 ;;
esac
test "$(unzip -p "$lib/desktop.jar" time-left-version.txt)" = "$(cat desktop/src/main/resources/time-left-version.txt)"
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
mkdir -p "$scratch"/{classes,home,tmp,state}
export HOME="$scratch/home" XDG_STATE_HOME="$scratch/state" TMPDIR="$scratch/tmp"
unset JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS
"$compiler" -proc:none --release 17 -cp "$lib/*" -d "$scratch/classes" scripts/CheckCalendar.java
"$runtime" -Duser.home="$HOME" -Djava.io.tmpdir="$TMPDIR" -Duser.timezone=Etc/UTC \
    -cp "$lib/*:$scratch/classes" dev.calendarquiet.desktop.CheckCalendar "$scratch/test"
