#!/bin/bash
# Package the existing dual-architecture app without rebuilding it.
set -euo pipefail
cd "$(dirname "$0")/../../artifacts/desktop"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
app="Time Left Desktop.app"
ditto -x -k time-left-macos.zip "$work/root"
info="$work/root/$app/Contents/Info.plist"
version=$(plutil -extract CFBundleShortVersionString raw "$info")
test "$(plutil -extract CFBundleIdentifier raw "$info")" = dev.calendarquiet.desktop
test -x "$work/root/$app/Contents/MacOS/TimeLeft"
for arch in arm64 x86_64; do
    test -x "$work/root/$app/Contents/runtime-$arch/Contents/Home/bin/java"
done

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
pkgbuild --root "$work/root" --component-plist "$work/component.plist" \
    --identifier dev.calendarquiet.desktop.pkg --version "$version" \
    --install-location /Applications "$work/TimeLeft.pkg"
productbuild --package "$work/TimeLeft.pkg" "$work/time-left-macos.pkg"
mv "$work/time-left-macos.pkg" .
shasum -a 256 time-left-macos.pkg
