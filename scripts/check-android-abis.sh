#!/usr/bin/env bash
# Compare the unsigned -PtimeLeftAbiSplits=true APKs with a saved default release.
set -euo pipefail
python3 - "${1:?expected original unsigned APK}" "${2:-app/build/outputs/apk/release}" <<'PY'
import sys
from pathlib import Path
from zipfile import ZipFile

def payload(path):
    with ZipFile(path) as apk:
        files = {entry.filename: apk.read(entry) for entry in apk.infolist()}
        if len(files) != len(apk.infolist()):
            raise SystemExit(f"{path}: duplicate ZIP entries")
        return files

abis = ("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
base = payload(sys.argv[1])
if {name.split("/")[1] for name in base if name.startswith("lib/") and name.endswith(".so")} != set(abis):
    raise SystemExit("Expected a default APK containing all four ABIs")

for abi in (*abis, "universal"):
    path = Path(sys.argv[2]) / f"app-{abi}-release-unsigned.apk"
    actual = payload(path)
    expected = {name: data for name, data in base.items()
                if abi == "universal" or not name.startswith("lib/") or name.startswith(f"lib/{abi}/")}
    changed = sorted(name for name in actual.keys() | expected.keys() if actual.get(name) != expected.get(name))
    if changed:
        raise SystemExit(f"{path}: unexpected differences: {changed}")
    print(f"{path.name}: matches the default payload for {abi}")
PY
