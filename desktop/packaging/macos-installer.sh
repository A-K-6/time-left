#!/bin/bash
# Package the existing app, optionally keeping just one native architecture.
set -euo pipefail
cpu=${1:-universal}
if [[ $# -gt 1 || ! $cpu =~ ^(universal|arm64|x86_64)$ ]]; then
    echo "Usage: macos-installer.sh [universal|arm64|x86_64]" >&2
    exit 2
fi
cd "$(dirname "$0")/../../artifacts/desktop"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
app="Time Left.app"
output=time-left-macos.pkg
product=(productbuild)
ditto -x -k time-left-macos.zip "$work/root"
# Keep the release check usable for the original 0.1 and 0.2 archives.
if [[ $cpu == universal && ! -d "$work/root/$app" ]]; then app="Time Left Desktop.app"; fi
contents="$work/root/$app/Contents"
info="$contents/Info.plist"
version=$(plutil -extract CFBundleShortVersionString raw "$info")
test "$(plutil -extract CFBundleIdentifier raw "$info")" = dev.calendarquiet.desktop
test -x "$contents/MacOS/TimeLeft"
for arch in arm64 x86_64; do
    java="$contents/runtime-$arch/Contents/Home/bin/java"
    test -x "$java"
    lipo "$java" -verify_arch "$arch"
    if [[ $cpu != universal && $cpu != "$arch" ]]; then
        rm -rf "$contents/runtime-$arch"
    fi
done

mkdir "$work/scripts"
if [[ $app = "Time Left.app" ]]; then
    # A stable build can upgrade a candidate with the same short version.
    version="$version.$(plutil -extract CFBundleVersion raw "$info")"
    test -x "$contents/MacOS/Calendars"
    lipo "$contents/MacOS/Calendars" -verify_arch arm64 x86_64
    # Up through 0.9.7 the main executable was a shell script.
    native=false
    if lipo -archs "$contents/MacOS/TimeLeft" >/dev/null 2>&1; then
        lipo "$contents/MacOS/TimeLeft" -verify_arch arm64 x86_64
        native=true
    fi
    if plutil -extract NSBluetoothAlwaysUsageDescription raw "$info" >/dev/null 2>&1 ||
            grep -q 'timeleft.bluetooth=' "$contents/MacOS/TimeLeft"; then
        test -x "$contents/MacOS/Bluetooth"
        lipo "$contents/MacOS/Bluetooth" -verify_arch arm64 x86_64
    fi
    # Never overwrite the separate Swift menu-bar timer or an unrelated bundle.
    cat > "$work/scripts/preinstall" <<'SCRIPT'
#!/bin/bash
set -eu
target="${3%/}/Applications/Time Left.app"
if [[ -L $target ]] || { [[ -e $target ]] &&
    [[ $(/usr/bin/plutil -extract CFBundleIdentifier raw "$target/Contents/Info.plist") != dev.calendarquiet.desktop ]]; }; then
    echo "Move the existing Time Left.app out of Applications before installing Time Left." >&2
    exit 1
fi
SCRIPT
    if [[ $cpu != universal ]]; then
        output="time-left-macos-$cpu.pkg"
        for helper in Calendars Panel Bluetooth; do
            binary="$contents/MacOS/$helper"
            # Archives up to 0.9.3 predate the optional nearby transport.
            if [[ "$helper" == Bluetooth && ! -e "$binary" ]]; then continue; fi
            lipo "$binary" -thin "$cpu" -output "$work/$helper"
            install -m 755 "$work/$helper" "$binary"
            codesign --verify "$binary"
        done
        if [[ $native == true ]]; then
            # Removing a runtime changes the resources covered by the launcher's ad hoc signature.
            lipo "$contents/MacOS/TimeLeft" -thin "$cpu" -output "$work/TimeLeft"
            install -m 755 "$work/TimeLeft" "$contents/MacOS/TimeLeft"
            codesign --force --sign - "$work/root/$app"
        fi
        cat > "$work/requirements.plist" <<PLIST
<plist version="1.0"><dict><key>arch</key><array><string>$cpu</string></array></dict></plist>
PLIST
        product+=(--product "$work/requirements.plist")
        # Installer can run Intel packages under Rosetta on Apple silicon.
        printf 'required=%s\n' "$cpu" >> "$work/scripts/preinstall"
        cat >> "$work/scripts/preinstall" <<'SCRIPT'
host=$(/usr/bin/uname -m)
if [[ $host == x86_64 && $(/usr/sbin/sysctl -in sysctl.proc_translated) == 1 ]]; then host=arm64; fi
if [[ $host != "$required" ]]; then
    echo "This installer needs $required. Download the universal Time Left installer for this Mac." >&2
    exit 1
fi
SCRIPT
    fi
    if [[ $native == true ]]; then codesign --verify "$work/root/$app"; fi
    chmod 755 "$work/scripts/preinstall"
fi

# Upgrade only this app in Applications, even if a copy exists in Downloads.
cat > "$work/component.plist" <<PLIST
<plist version="1.0">
<array><dict>
    <key>RootRelativeBundlePath</key><string>$app</string>
    <key>BundleIsRelocatable</key><false/>
    <key>BundleHasStrictIdentifier</key><true/>
    <key>BundleIsVersionChecked</key><true/>
    <key>BundleOverwriteAction</key><string>upgrade</string>
</dict></array>
</plist>
PLIST
pkgbuild --scripts "$work/scripts" --root "$work/root" --component-plist "$work/component.plist" \
    --identifier dev.calendarquiet.desktop.pkg --version "$version" \
    --install-location /Applications "$work/TimeLeft.pkg"
"${product[@]}" --package "$work/TimeLeft.pkg" "$work/$output"
mv "$work/$output" .
shasum -a 256 "$output"
