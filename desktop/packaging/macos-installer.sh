#!/bin/bash
# Package the existing dual-architecture app without rebuilding it.
set -euo pipefail
cd "$(dirname "$0")/../../artifacts/desktop"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
app="Time Left.app"
ditto -x -k time-left-macos.zip "$work/root"
# Keep the release check usable for the original 0.1 and 0.2 archives.
if [[ ! -d "$work/root/$app" ]]; then app="Time Left Desktop.app"; fi
info="$work/root/$app/Contents/Info.plist"
version=$(plutil -extract CFBundleShortVersionString raw "$info")
test "$(plutil -extract CFBundleIdentifier raw "$info")" = dev.calendarquiet.desktop
test -x "$work/root/$app/Contents/MacOS/TimeLeft"
for arch in arm64 x86_64; do
    test -x "$work/root/$app/Contents/runtime-$arch/Contents/Home/bin/java"
done

mkdir "$work/scripts"
if [[ $app = "Time Left.app" ]]; then
    # A stable build can upgrade a candidate with the same short version.
    version="$version.$(plutil -extract CFBundleVersion raw "$info")"
    test -x "$work/root/$app/Contents/MacOS/Calendars"
    lipo "$work/root/$app/Contents/MacOS/Calendars" -verify_arch arm64 x86_64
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
productbuild --package "$work/TimeLeft.pkg" "$work/time-left-macos.pkg"
mv "$work/time-left-macos.pkg" .
shasum -a 256 time-left-macos.pkg
