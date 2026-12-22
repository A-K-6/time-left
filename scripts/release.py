#!/usr/bin/env python3
"""Stable GitHub releases. No arguments prints a local, read-only plan."""
import argparse
from datetime import datetime, timezone
import hashlib
from html.parser import HTMLParser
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
SITE = "https://a-k-6.github.io/time-left/"
AREAS = ("android", "macos", "linux", "companions")
VERDICTS = ("approve", "reject", "blocked")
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
    require(packages.is_dir() and not packages.is_symlink(), "Stage the packages first")
    files = list(packages.iterdir())
    require({p.name for p in files} == {*assets(version), "SHA256SUMS.txt"} and
            all(p.is_file() and not p.is_symlink() for p in files), "Unexpected staged package set")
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
    for platform, run_id in (("linux", linux), ("macos", macos)):
        run = json.loads(output("gh", "api", f"repos/{REPO}/actions/runs/{run_id}"))
        check_run(run, platform, sha)
    for run_id, artifacts in [(linux, ["linux-x86_64", "linux-aarch64"]),
                              (macos, ["macos-installer", "macos-native"])]:
        for name in artifacts:
            subprocess.run(["gh", "run", "download", str(run_id), "-R", REPO,
                            "--name", name, "--dir", directory], check=True)


def signing_inputs(directory, keystore):
    require(os.environ.get("ANDROID_HOME"), "Set ANDROID_HOME before staging")
    tools = Path(os.environ["ANDROID_HOME"], "build-tools/35.0.0")
    key = keystore.resolve(strict=True)
    require(key.is_file() and check.ROOT not in key.parents, "Use a keystore outside this checkout")
    require(all(os.access(tools / name, os.X_OK) for name in ("apksigner", "zipalign", "aapt2")),
            "Install Android Build Tools 35.0.0 first")
    sums = (directory / "SHA256SUMS.txt").read_text()
    require(sums == manifest(directory, APKS), "Unsigned APKs changed after verification")
    return key, tools, sums


def sign(directory, target, version, key, tools, sums):
    signer = tools / "apksigner"
    require(sums == manifest(directory, APKS), "Unsigned APKs changed during download")
    for name in APKS:
        dest = target / apk_name(name, version)
        subprocess.run([signer, "sign", "--ks", key, "--out", dest, directory / name], check=True)
        certificates = output(signer, "verify", "--print-certs", dest)
        require(f"Signer #1 certificate SHA-256 digest: {CERT}" in certificates.splitlines(),
                "Wrong Android signer")
        subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", dest], check=True)
        print(output(tools / "aapt2", "dump", "badging", dest).splitlines()[0])
        # APK v4 sidecars are for incremental installation only.
        dest.with_suffix(".apk.idsig").unlink(missing_ok=True)


def review(args, directory, sha, version, sums):
    """One local QA decision per reviewer. Outstanding objections survive a rebuild."""
    raw = (directory / "stage.json").read_bytes()
    stage = json.loads(raw)
    require(stage["commit"] == sha and stage["version"] == version and
            stage["manifest"] == hashlib.sha256(sums).hexdigest(), "Staged build changed")
    token = sha + "." + hashlib.sha256(raw).hexdigest()
    print("Candidate", token)
    log = directory.parent / f"v{version}-reviews.jsonl"

    def validate(entry):
        reviewer = entry["by"].strip().casefold()
        evidence = entry["evidence"]
        require(reviewer and reviewer not in {"pm", *stage["writers"]}, "Independent QA required")
        require(entry["verdict"] in VERDICTS and evidence and evidence.keys() <= set(AREAS)
                and all(value.strip() for value in evidence.values()), "Record QA evidence")
        if entry["verdict"] == "approve":
            require(evidence.keys() == set(AREAS), "QA needs Android, macOS, Linux and companion evidence")
        return reviewer

    latest = {}
    if log.exists():
        with log.open(encoding="utf-8") as entries:
            for line in entries:
                entry = json.loads(line)
                if entry["at"] == token:
                    validate(entry)
                latest[entry["by"].strip().casefold()] = entry
    if args.step == "review":
        evidence = {area: getattr(args, area) for area in AREAS if getattr(args, area) is not None}
        if args.verdict:
            require(args.at == token and args.by, "Use --by and --at with the exact reviewed candidate")
            entry = dict(at=token, by=args.by.strip(), verdict=args.verdict, evidence=evidence,
                         recorded=datetime.now(timezone.utc).isoformat())
            latest[validate(entry)] = entry
            with log.open("a", encoding="utf-8") as file:
                print(json.dumps(entry, ensure_ascii=False), file=file)
        else:
            require(not (args.by or args.at or evidence), "Choose a QA verdict")
    open_reviews = [e for e in latest.values() if e["verdict"] != "approve"]
    for entry in open_reviews:
        print("Recheck", entry["by"], entry["verdict"], entry["evidence"])
    approved = not open_reviews and any(e["at"] == token for e in latest.values())
    print("QA approved" if approved else "QA incomplete")
    if args.step == "publish":
        require(approved, "Publication needs independent QA on these packages")


class ReleaseLinks(HTMLParser):
    def __init__(self):
        super().__init__()
        self.links = set()

    def handle_starttag(self, tag, attrs):
        href = dict(attrs).get("href")
        if tag == "a" and href and href.startswith(f"https://github.com/{REPO}/releases/"):
            self.links.add(href)


def check_site(tag, names):
    page = ReleaseLinks()
    page.feed(output("curl", "-qfsSL", "--retry", "3", SITE))
    base = f"https://github.com/{REPO}/releases"
    expected = {f"{base}/download/{tag}/{name}" for name in [*names, "SHA256SUMS.txt"]}
    expected.add(f"{base}/tag/{tag}")
    require(page.links == expected, f"Website release links differ for {tag}: {sorted(page.links ^ expected)}")
    print("Verified website links for", tag, "including release notes and", len(names) + 1, "downloads")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    steps = parser.add_subparsers(dest="step")
    prepare_cli = steps.add_parser("prepare", help="check and build unsigned packages locally")
    prepare_cli.add_argument("--offline", action="store_true")
    stage = steps.add_parser("stage", help="collect native builds and sign Android packages")
    stage.add_argument("--linux", required=True, type=int)
    stage.add_argument("--macos", required=True, type=int)
    stage.add_argument("--sign", required=True, type=Path, metavar="EXTERNAL_KEYSTORE")
    stage.add_argument("--writer", action="append", default=[], help="additional implementer ID, repeatable")
    qa = steps.add_parser("review", help="show QA status or record one independent verdict")
    qa.add_argument("verdict", choices=VERDICTS, nargs="?")
    qa.add_argument("--at", metavar="CANDIDATE")
    qa.add_argument("--by", metavar="REVIEWER")
    for area in AREAS:
        qa.add_argument("--" + area, metavar="EVIDENCE")
    publish = steps.add_parser("publish", help="create the approved GitHub release and verify downloads")
    publish.add_argument("--confirm-tag", required=True)
    steps.add_parser("verify", help="retry anonymous downloads without publishing")
    steps.add_parser("site", help="check the public website links without deploying")
    args = parser.parse_args()
    os.chdir(check.ROOT)
    version = stable_version()
    tag = "v" + version
    sha = output("git", "rev-parse", "HEAD")
    names = assets(version)
    if args.step is None:
        print("Read-only plan for", tag, sha)
        print("1. prepare unsigned builds. With approval, run Linux and macOS source checks at this commit.")
        print("2. stage --linux RUN --macos RUN --sign KEYSTORE with signing approval.")
        print("3. review the exact packages once across Android, macOS, Linux and companions.")
        print(f"4. With approval, tag this commit and publish --confirm-tag {tag}. Downloads are verified automatically.")
        print("5. After separately approved website deployment, run site. Use verify to retry downloads only.")
        return
    if args.step == "site":
        check_site(tag, names)
        return

    clean = not output("git", "status", "--porcelain", "--untracked-files=all", "--ignore-submodules=none")
    directory = Path("artifacts/release") / (sha if clean else "local")
    packages = directory / "packages"
    sums = packages / "SHA256SUMS.txt"
    if args.step == "prepare":
        require(not (directory / "unsigned").exists(), "Already prepared. Move aside before rebuilding.")
        prepare(directory, version, args.offline)
        return
    require(clean, "Use the clean, reviewed release commit")
    if args.step == "publish":
        require(args.confirm_tag == tag, "Confirm the exact release tag")
    if args.step == "stage":
        require(args.linux > 0 and args.macos > 0 and all(w.strip() for w in args.writer),
                "Use positive workflow run IDs and non-empty writer IDs")
        unsigned = directory / "unsigned"
        require(unsigned.is_dir() and not packages.exists(), "Prepare first, stage only once")
        signing = signing_inputs(unsigned, args.sign)
        with tempfile.TemporaryDirectory(dir=directory) as tmp:
            target = Path(tmp)
            collect(target, sha, args.linux, args.macos)
            package_companions(target, version)
            require({p.name for p in target.iterdir()} == set(names[len(APKS):]), "Unexpected package set")
            sign(unsigned, target, version, *signing)
            (target / sums.name).write_text(manifest(target, names))
            checked = verified_manifest(target, version)
            stage_record = dict(commit=sha, version=version, linux=args.linux, macos=args.macos,
                                writers=[w.strip().casefold() for w in args.writer],
                                manifest=hashlib.sha256(checked).hexdigest())
            (directory / "stage.json").write_text(json.dumps(stage_record, indent=2) + "\n")
            target.rename(packages)
        print("Review packages and test upgrades in", packages)
    else:
        checked = verified_manifest(packages, version)

    if args.step != "verify":
        review(args, directory, sha, version, checked)
        if args.step != "publish":
            return
        require(output("gh", "api", f"repos/{REPO}/commits/{tag}", "--jq", ".sha") == sha,
                "Tag must already point at the reviewed commit")
        subprocess.run(["gh", "release", "create", tag, "-R", REPO, "--verify-tag",
                        "--title", f"Time Left {version}", "--notes-file", f"RELEASE_{version}_NOTES.md", sums,
                        *(packages / name for name in names)], check=True)
        print("GitHub release created. If downloads fail, retry only scripts/release.py verify.", flush=True)
    with tempfile.TemporaryDirectory() as tmp:
        for name in [sums.name, *names]:
            subprocess.run(["curl", "-qfsSL", "--retry", "3", "-o", Path(tmp, name),
                            f"https://github.com/{REPO}/releases/download/{tag}/{name}"], check=True)
        require(Path(tmp, sums.name).read_bytes() == checked == manifest(Path(tmp), names).encode(),
                "Published bytes differ")
        print("Verified anonymous downloads against staged checksums.")
        print("Check the website separately with scripts/release.py site after approved deployment.")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, TypeError, AttributeError, subprocess.CalledProcessError) as error:
        sys.exit(f"Release check failed: {error}")
