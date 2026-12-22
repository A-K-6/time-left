#!/usr/bin/env python3
"""Stable GitHub releases. No arguments prints a local, read-only plan."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import plistlib
import re
import shutil
import subprocess
import sys
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

sys.dont_write_bytecode = True
import check

REPO = "A-K-6/time-left"
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
APKS = ["app-release-unsigned.apk", *(f"app-{abi}-release-unsigned.apk" for abi in ABIS)]
CERT = "f9ad31170beb5e197415c471917c82f94d7efdf4f7bff0db9267e6ce6dbb99c6"
BUILD = check.ALL + [":core:nearbyProbes", ":desktop:installDist", ":app:lintDebug",
                     ":app:lintRelease", ":app:assembleRelease", ":app:bundleRelease"]
SPLITS = [":app:assembleRelease", "-PtimeLeftAbiSplits=true"]


def apk_name(name, version):
    return name.replace("app", f"time-left-{version}").replace("-release-unsigned", "")


def companions(version):
    return [f"time-left-{name}-{version}.zip" for name in
            ("browser", "browser-firefox-android", "gnome")]


def package_companions(directory, version):
    """Build archives from an explicit allowlist. Exclude local files and test fixtures."""
    def archive(name, source, paths, generated=None):
        with ZipFile(directory / name, "x") as package:
            for path in paths:
                package.writestr(ZipInfo(path), Path(source, path).read_bytes(), compress_type=ZIP_DEFLATED)
            for path, content in (generated or {}).items():
                package.writestr(ZipInfo(path), content, compress_type=ZIP_DEFLATED)

    desktop, android, gnome = companions(version)
    browser = Path("browser-extension")
    common = ["background.js", "settings.html", "settings.js", "settings.css", "README.md"]
    manifest = json.loads((browser / "manifest.json").read_text())
    require(manifest["version"] == version, "Browser version mismatch")
    archive(desktop, browser, common + ["manifest.json"])
    manifest["permissions"] = ["activeTab", "scripting", "storage", "idle", "alarms"]
    manifest["optional_host_permissions"] = ["https://*/*"]
    manifest["browser_specific_settings"]["gecko_android"] = {"strict_min_version": "142.0"}
    del manifest["background"]["service_worker"]
    archive(android, browser, common, {"manifest.json": json.dumps(manifest, indent=2, ensure_ascii=False) + "\n"})
    archive(gnome, "desktop/gnome", ["metadata.json", "extension.js", "README.md"])


def assets(version):
    return [apk_name(name, version) for name in APKS] + [
        "time-left-macos.pkg", "time-left-macos-arm64.pkg", "time-left-macos-x86_64.pkg",
        "time-left-linux-x86_64.tar.gz", "time-left-linux-aarch64.tar.gz",
        f"time-left_{version}-1_amd64.deb", f"time-left_{version}-1_arm64.deb"] + companions(version)


def manifest(directory, names):
    return "".join(f"{hashlib.sha256((directory / name).read_bytes()).hexdigest()}  {name}\n"
                   for name in sorted(names))


def output(*cmd):
    return subprocess.check_output(cmd, text=True).strip()


def require(condition, message):
    if not condition:
        sys.exit(message)


def stable_version():
    version = Path("desktop/src/main/resources/time-left-version.txt").read_text().strip()
    info = plistlib.loads(Path("desktop/packaging/Info.plist").read_bytes())
    require(re.fullmatch(r"\d+\.\d+\.\d+", version) and info["CFBundleShortVersionString"] == version
            and json.loads(Path("browser-extension/manifest.json").read_text())["version"] == version
            and f'versionName = "{version}"' in Path("app/build.gradle.kts").read_text(),
            "Expected matching stable Android, desktop, Mac and browser versions")
    return version


def verified_manifest(packages, version):
    sums = (packages / "SHA256SUMS.txt").read_bytes()
    require(sums == manifest(packages, assets(version)).encode(), "Changed staged packages")
    return sums


def prepare(directory, version, offline):
    check.run(BUILD, release=True, offline=offline)
    apk = Path("app/build/outputs/apk/release")
    metadata = json.loads((apk / "output-metadata.json").read_text())
    require(metadata["applicationId"] == "dev.calendarquiet" and
            metadata["elements"][0]["versionName"] == version, "Wrong Android build")
    directory.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=directory) as tmp:
        base = Path(tmp, APKS[0])
        shutil.copyfile(apk / base.name, base)
        shutil.copyfile("app/build/outputs/bundle/release/app-release.aab", Path(tmp, "app-release.aab"))
        check.run(SPLITS, offline=offline)
        subprocess.run(["scripts/check-android-abis.sh", base], check=True)
        for name in APKS[1:]:
            shutil.copyfile(apk / name, Path(tmp, name))
        Path(tmp, "SHA256SUMS.txt").write_text(manifest(Path(tmp), APKS))
        Path(tmp).rename(directory / "unsigned")
    print("Verified unsigned builds in", directory / "unsigned")


def check_run(run, platform, sha):
    require(run["path"] == f".github/workflows/check-{platform}-release.yml" and
            run["head_sha"] == sha and run["conclusion"] == "success" and
            (platform != "macos" or run["display_title"] == "macOS source"),
            f"Need successful {platform} source workflow for {sha}")


def collect(directory, sha, linux, macos):
    for platform, run_id, artifacts in [
        ("linux", linux, ["linux-x86_64", "linux-aarch64"]),
        ("macos", macos, ["macos-installer", "macos-native"]),
    ]:
        run = json.loads(output("gh", "api", f"repos/{REPO}/actions/runs/{run_id}"))
        check_run(run, platform, sha)
        for name in artifacts:
            subprocess.run(["gh", "run", "download", str(run_id), "-R", REPO,
                            "--name", name, "--dir", directory], check=True)


def sign(directory, target, version, keystore):
    tools = Path(os.environ["ANDROID_HOME"], "build-tools/35.0.0")
    signer = tools / "apksigner"
    key = keystore.resolve(strict=True)
    require(check.ROOT not in key.parents, "Use a keystore outside this checkout")
    require((directory / "SHA256SUMS.txt").read_text() == manifest(directory, APKS),
            "Unsigned APKs changed after verification")
    for name in APKS:
        dest = target / apk_name(name, version)
        subprocess.run([signer, "sign", "--ks", key, "--out", dest, directory / name], check=True)
        certificates = output(signer, "verify", "--print-certs", dest)
        require(f"Signer #1 certificate SHA-256 digest: {CERT}" in certificates.splitlines(),
                "Wrong Android signer")
        subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", dest], check=True)
        print(output(tools / "aapt2", "dump", "badging", dest).splitlines()[0])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    steps = parser.add_subparsers(dest="step")
    steps.add_parser("prepare").add_argument("--offline", action="store_true")
    stage = steps.add_parser("stage")
    stage.add_argument("--linux", required=True, type=int)
    stage.add_argument("--macos", required=True, type=int)
    stage.add_argument("--sign", required=True, type=Path, metavar="EXTERNAL_KEYSTORE")
    publish = steps.add_parser("publish")
    publish.add_argument("--confirm-tag", required=True)
    publish.add_argument("--delivery", required=True, help="work item with independent package QA")
    steps.add_parser("verify")
    args = parser.parse_args()
    os.chdir(check.ROOT)
    version = stable_version()
    tag = "v" + version
    sha = output("git", "rev-parse", "HEAD")
    names = assets(version)
    if args.step is None:
        print("Read-only plan for", tag, sha)
        check.run(BUILD, release=True, plan=True)
        check.run(SPLITS, plan=True)
        print("Check ABI payloads. Stage from successful Linux and macOS source runs at this SHA.")
        print("After signing, run scripts/delivery.py gate NAME --release on the reviewed packages.")
        print("Publication needs separate approval, an existing tag and anonymous verification.")
        print(*names, "SHA256SUMS.txt", sep="\n")
        return

    clean = not output("git", "status", "--porcelain", "--untracked-files=all")
    directory = Path("artifacts/release") / (sha if clean else "local")
    packages = directory / "packages"
    sums = packages / "SHA256SUMS.txt"
    if args.step == "prepare":
        require(not (directory / "unsigned").exists(), "Already prepared. Move aside before rebuilding.")
        prepare(directory, version, args.offline)
        return
    require(clean, "Use the clean, reviewed release commit")
    if args.step == "stage":
        unsigned = directory / "unsigned"
        require(unsigned.is_dir() and not packages.exists(), "Prepare first, stage only once")
        with tempfile.TemporaryDirectory(dir=directory) as tmp:
            target = Path(tmp)
            collect(target, sha, args.linux, args.macos)
            package_companions(target, version)
            require({p.name for p in target.iterdir()} == set(names[len(APKS):]), "Unexpected package set")
            sign(unsigned, target, version, args.sign)
            (target / sums.name).write_text(manifest(target, names))
            target.rename(packages)
        print("Review packages, test upgrades and approve before publication:", packages)
        return

    verified_manifest(packages, version)
    if args.step == "publish":
        require(args.confirm_tag == tag, "Confirm the exact release tag")
        require(subprocess.run([sys.executable, "-B", "scripts/delivery.py", "gate", "--release",
                                "--", args.delivery]).returncode == 0, "Publication needs QA approval")
        require(output("gh", "api", f"repos/{REPO}/commits/{tag}", "--jq", ".sha") == sha,
                "Tag must already point at the reviewed commit")
        subprocess.run(["gh", "release", "create", tag, "-R", REPO, "--verify-tag",
                        "--title", f"Time Left {version}", "--notes-file", f"RELEASE_{version}_NOTES.md", sums,
                        *(packages / name for name in names)], check=True)
    with tempfile.TemporaryDirectory() as tmp:
        for name in [sums.name, *names]:
            subprocess.run(["curl", "-qfsSL", "--retry", "3", "-o", Path(tmp, name),
                            f"https://github.com/{REPO}/releases/download/{tag}/{name}"], check=True)
        require(Path(tmp, sums.name).read_bytes() == sums.read_bytes() and
                manifest(Path(tmp), names) == sums.read_text(), "Published bytes differ")
        print("Verified anonymous downloads against staged checksums.")


if __name__ == "__main__":
    main()
