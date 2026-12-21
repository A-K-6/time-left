#!/usr/bin/env bash
# Run under xvfb-run on native Linux with the directory containing both packages.
set -euo pipefail
arch=$(uname -m)
case "$arch" in
    x86_64) deb_arch=amd64; machine="Advanced Micro Devices X86-64" ;;
    aarch64) deb_arch=arm64; machine=AArch64 ;;
    *) echo "Unsupported Linux architecture: $arch" >&2; exit 1 ;;
esac

check_image() {
    local root=$1 file header
    test -x "$root/bin/Time Left"
    test -s "$root/lib/runtime/lib/server/libjvm.so"
    for file in "$root/bin/Time Left" "$root/lib/runtime/lib/server/libjvm.so"; do
        header=$(LC_ALL=C readelf -h "$file")
        if ! grep -Eq "Machine: +$machine$" <<<"$header" ||
            ! grep -Eq 'Class: +ELF64$' <<<"$header" ||
            ! grep -Eq 'Data: +.*little endian$' <<<"$header"; then
            echo "Expected a native $arch ELF binary at $file" >&2
            exit 1
        fi
    done
}

# Give the builder both filename suffixes only after validating the app image.
if [[ ${1:-} == --image ]]; then
    check_image "${2:?expected a jpackage image}"
    echo "$arch $deb_arch"
    exit 0
fi

out=$(cd "${1:?expected a release directory}" && pwd)
cd "$(dirname "$0")/.."
release=$(cat desktop/src/main/resources/time-left-version.txt)
version="${release%-rc.*}-1"
if [[ $release == *-rc.* ]]; then version="${release%-rc.*}-0.${release#*-}"; fi
deb="$out/time-left_${version}_${deb_arch}.deb"
test "$(dpkg-deb -f "$deb" Package)" = "time-left"
test "$(dpkg-deb -f "$deb" Architecture)" = "$deb_arch"
test "$(dpkg-deb -f "$deb" Version)" = "$version"
depends=$(dpkg-deb -f "$deb" Depends)
for dep in python3-gi libnotify-bin libxss1 x11-utils gir1.2-ecal-2.0 evolution-data-server gir1.2-dbusmenu-glib-0.4; do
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
tar -xzf "$out/time-left-linux-$arch.tar.gz" -C "$tmp"
dpkg-deb -x "$deb" "$tmp/deb"
export HOME="$tmp" XDG_STATE_HOME="$tmp" JAVA_TOOL_OPTIONS="-Duser.home=$tmp"
scripts/check-desktop-upgrade.sh seed "$tmp/time-left"
for root in "$tmp/Time Left" "$tmp/deb/opt/time-left"; do
    check_image "$root"
    for file in "$root/bin/Time Left" "$root/lib/runtime/lib/server/libjvm.so"; do
        deps=$(ldd "$file")
        [[ $deps != *"not found"* ]]
    done
    lib="$root/lib/app"
    test "$(unzip -p "$lib/desktop.jar" time-left-version.txt)" = "$release"
    unzip -tq "$lib/desktop.jar" dev/calendarquiet/desktop/EventEditor.class
    unzip -tq "$lib/desktop.jar" panel.py
    unzip -tq "$lib/desktop.jar" reminder.py dev/calendarquiet/desktop/EventReminderPopup.class
    unzip -tq "$lib/desktop.jar" foreground.py
    unzip -tq "$lib/desktop.jar" bluetooth.py
    unzip -tq "$lib/core.jar" dev/calendarquiet/core/ScreenTime.class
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
