#!/usr/bin/env bash
# Build self-contained packages. Run from any directory with JDK 17.
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-}" in
    linux|macos) platform=$1 ;;
    *) echo "Usage: desktop/package.sh linux|macos" >&2; exit 2 ;;
esac
if [[ -n ${JAVA_HOME:-} ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
./gradlew --build-cache :desktop:installDist
lib="$PWD/desktop/build/install/time-left/lib"
# Keep the full channel name in the app. Native package versions must be numeric.
release=$(cat desktop/src/main/resources/time-left-version.txt)
[[ $release =~ ^[0-9]+\.[0-9]+\.[0-9]+(-rc\.[1-9][0-9]*)?$ ]] || exit 1
version=${release%-rc.*}
revision=1
if [[ $release != "$version" ]]; then revision="0.${release#*-}"; fi
out="${TIME_LEFT_OUTPUT:-$PWD/artifacts/desktop}"
build=$(mktemp -d "$PWD/desktop/build/package.XXXXXX")
trap 'rm -rf "$build"' EXIT
mkdir -p "$out"
java -Djava.awt.headless=true -cp "$lib/*" desktop/packaging/Icons.java "$build"

if [[ $platform == linux ]]; then
    [[ $(uname -s) == Linux ]] || { echo "Run the Linux build on Linux." >&2; exit 1; }
    jpackage --type app-image --dest "$build" --name "Time Left" --app-version "$version" \
        --input "$lib" --main-jar desktop.jar --main-class dev.calendarquiet.desktop.MainKt \
        --icon "$build/TimeLeft.png" --add-modules java.desktop,jdk.unsupported,jdk.localedata,jdk.charsets,java.net.http,jdk.httpserver,jdk.crypto.ec
    read -r arch deb_arch < <(scripts/check-linux-packages.sh --image "$build/Time Left")
    if command -v dpkg-deb >/dev/null && command -v fakeroot >/dev/null; then
        jpackage --type deb --name "Time Left" --app-image "$build/Time Left" --dest "$build" \
            --app-version "$version" --linux-app-release "$revision" --linux-shortcut \
            --linux-package-deps "python3-gi, libnotify-bin, libxss1, x11-utils, gir1.2-ecal-2.0, evolution-data-server, gir1.2-dbusmenu-glib-0.4" --linux-package-name time-left \
            --linux-app-category utils --linux-menu-group Utility --vendor "Time Left" --icon "$build/TimeLeft.png" \
            --description "Focus, break and calendar countdowns"
        deb="$build/time-left_${version}-${revision}_${deb_arch}.deb"
        test "$(dpkg-deb -f "$deb" Architecture)" = "$deb_arch"
        mv "$deb" "$out/"
    fi
    tar -C "$build" -czf "$out/time-left-linux-$arch.tar.gz" "Time Left"
else
    # Native calendar, menu bar and Bluetooth helpers for both architectures.
    [[ $(uname -s) == Darwin ]] || { echo "Build on macOS with Xcode command line tools." >&2; exit 1; }
    # Share only the pinned downloads across worktrees. Verify before every extraction.
    cache="${XDG_CACHE_HOME:-$HOME/.cache}/time-left/runtimes"
    contents="$build/Time Left.app/Contents"
    mkdir -p "$cache" "$contents"/{MacOS,Resources,app}
    cp desktop/packaging/Info.plist "$contents/"
    plutil -replace CFBundleShortVersionString -string "$version" "$contents/Info.plist"
    for cpu in arm64 x86_64; do
        xcrun clang -O2 -Wall -Wextra -Werror -target "$cpu-apple-macos12.0" \
            desktop/native/TimeLeft.c -o "$build/TimeLeft-$cpu"
        xcrun swiftc -O -target "$cpu-apple-macos12.0" desktop/native/Calendars.swift -o "$build/Calendars-$cpu"
        xcrun clang -O2 -fobjc-arc -target "$cpu-apple-macos12.0" -framework AppKit -framework Foundation \
            desktop/native/Panel.m -o "$build/Panel-$cpu"
        xcrun clang -O2 -fobjc-arc -fblocks -target "$cpu-apple-macos12.0" \
            -framework CoreBluetooth -framework CoreFoundation -framework Foundation \
            desktop/native/Bluetooth.m -o "$build/Bluetooth-$cpu"
    done
    for helper in Calendars Panel Bluetooth; do
        xcrun lipo -create "$build/$helper-arm64" "$build/$helper-x86_64" -output "$contents/MacOS/$helper"
        codesign --force --sign - "$contents/MacOS/$helper"
    done
    cp "$build/TimeLeft.icns" "$contents/Resources/"
    cp "$lib"/*.jar "$contents/app/"
    for arch in aarch64 x64; do
        case "$arch" in
            aarch64) sha=398046289ca1acef2d3800d74c55a31f08b2fee32a17ee7c1c4e4ad7489f8311; name=arm64 ;;
            x64) sha=5b92ba9954ca63470e896cb50acd17c94dc95d03208803617d04dc53ea2c845b; name=x86_64 ;;
        esac
        file="OpenJDK17U-jre_${arch}_mac_hotspot_17.0.21.1_2.tar.gz"
        if [[ ! -f $cache/$file ]]; then
            curl -fLSs --retry 3 "https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.21.1%2B2/$file" -o "$build/$file"
            mv "$build/$file" "$cache/$file"
        fi
        printf '%s  %s\n' "$sha" "$cache/$file" | shasum -a 256 -c -
        runtime="$contents/runtime-$name"
        mkdir -p "$runtime"
        tar -xzf "$cache/$file" -C "$runtime" --strip-components=1
        test -x "$runtime/Contents/Home/bin/java"
        xcrun lipo "$runtime/Contents/Home/lib/libjli.dylib" -verify_arch "$name"
    done
    # Signing the main executable also seals the bundle. Finish all nested code and resources first.
    xcrun lipo -create "$build/TimeLeft-arm64" "$build/TimeLeft-x86_64" -output "$contents/MacOS/TimeLeft"
    codesign --force --sign - "$build/Time Left.app"
    codesign --verify "$build/Time Left.app"
    (cd "$build" && zip -qry time-left-macos.zip "Time Left.app")
    mv "$build/time-left-macos.zip" "$out/"
fi
echo "Packages written to $out"
