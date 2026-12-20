#!/usr/bin/env bash
# Run under xvfb-run on amd64 Linux with the directory containing both packages.
set -euo pipefail
out=$(cd "${1:?expected a release directory}" && pwd)
cd "$(dirname "$0")/.."
release=$(cat desktop/src/main/resources/time-left-version.txt)
version="${release%-rc.*}-1"
if [[ $release == *-rc.* ]]; then version="${release%-rc.*}-0.${release#*-}"; fi
deb="$out/time-left_${version}_amd64.deb"
test "$(dpkg-deb -f "$deb" Package)" = "time-left"
test "$(dpkg-deb -f "$deb" Architecture)" = "amd64"
test "$(dpkg-deb -f "$deb" Version)" = "$version"
depends=$(dpkg-deb -f "$deb" Depends)
for dep in python3-gi gir1.2-ecal-2.0 evolution-data-server gir1.2-dbusmenu-glib-0.4; do
    [[ ", $depends, " == *", $dep, "* ]]
done
echo "time-left $version depends on $depends"
tmp=$(mktemp -d)
pid=
stop() {
    if [[ -n $pid ]]; then
        kill "$pid" 2>/dev/null || true
        wait "$pid" 2>/dev/null || true
        pid=
    fi
}
trap 'stop; rm -rf "$tmp"' EXIT
tar -xzf "$out/time-left-linux-x86_64.tar.gz" -C "$tmp"
dpkg-deb -x "$deb" "$tmp/deb"
export HOME="$tmp" XDG_STATE_HOME="$tmp" JAVA_TOOL_OPTIONS="-Duser.home=$tmp"
scripts/check-desktop-upgrade.sh seed "$tmp/time-left"
for root in "$tmp/Time Left" "$tmp/deb/opt/time-left"; do
    test -x "$root/bin/Time Left"
    test -s "$root/lib/runtime/lib/server/libjvm.so"
    for file in "$root/bin/Time Left" "$root/lib/runtime/lib/server/libjvm.so"; do
        deps=$(ldd "$file")
        [[ $deps != *"not found"* ]]
    done
    lib="$root/lib/app"
    test "$(unzip -p "$lib/desktop.jar" time-left-version.txt)" = "$release"
    unzip -tq "$lib/desktop.jar" dev/calendarquiet/desktop/EventEditor.class
    unzip -tq "$lib/desktop.jar" panel.py
    for jar in core desktop; do
        cmp "$lib/$jar.jar" "desktop/build/install/time-left/lib/$jar.jar"
    done
    "$root/bin/Time Left" > "$tmp/launch.log" 2>&1 &
    pid=$!
    for _ in {1..150}; do
        if ! kill -0 "$pid"; then cat "$tmp/launch.log"; exit 1; fi
        if xwininfo -root -tree | grep -E 'Time Left".* [0-9]{3,4}x[0-9]{3,4}\+'; then break; fi
        sleep 0.1
    done
    xwininfo -root -tree | grep -E 'Time Left".* [0-9]{3,4}x[0-9]{3,4}\+' >/dev/null
    grep -qF "$root/lib/runtime/lib/server/libjvm.so" "/proc/$pid/maps"
    scripts/check-desktop-upgrade.sh check "$tmp/time-left"
    stop
done
