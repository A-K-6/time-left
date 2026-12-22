"""Offline release rehearsal. All tools except Git are local test doubles."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import unittest

from git_fixture import GitFixture
import release


EVIDENCE = ("--android", "APK upgrade", "--macos", "both CPUs",
            "--linux", "both CPUs", "--companions", "permissions")


class ReleaseRehearsal(GitFixture):
    def setUp(self):
        super().setUp()
        root = self.root
        (root / ".gitignore").write_text("artifacts/\n")
        source = Path(__file__).resolve().parents[1]
        for name in ("scripts/release.py", "scripts/check.py", "app/build.gradle.kts",
                     "browser-extension/manifest.json", "browser-extension/background.js",
                     "browser-extension/settings.html", "browser-extension/settings.css",
                     "browser-extension/settings.js", "browser-extension/README.md",
                     "desktop/gnome/metadata.json", "desktop/gnome/README.md", "desktop/gnome/extension.js",
                     "desktop/src/main/resources/time-left-version.txt", "desktop/packaging/Info.plist"):
            (root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(source / name, root / name)
        self.git("add", ".")
        self.git("commit", "-qm", "candidate")
        self.version = (root / "desktop/src/main/resources/time-left-version.txt").read_text().strip()
        self.tag = "v" + self.version
        self.names = release.assets(self.version)
        self.publish = ("publish", "--confirm-tag", self.tag)
        self.calls = root / "artifacts/calls"
        self.key = root.parent / "empty-fixture"
        self.key.touch()
        self.bin = root / "artifacts/bin"
        self.bin.mkdir(parents=True)
        (self.bin / "git").symlink_to(shutil.which("git"))
        self.tool(self.bin / "gh", '''
echo "$1" >> artifacts/calls
case "$1 $2" in
  "api "*/actions/runs/*)
    case "$2" in */1) os=linux ;; */2) os=macos ;; *) exit 1 ;; esac
    printf '{"path":".github/workflows/check-%s-release.yml","head_sha":"%s","conclusion":"success","display_title":"macOS source"}' "$os" "$(git rev-parse HEAD)" ;;
  "run download") /bin/cp "artifacts/$7/"* "$9/" ;;
  "api "*/commits/*) if [ -f artifacts/wrong-tag ]; then echo stale; else git rev-parse HEAD; fi ;;
  "release create") echo "$@" > artifacts/release-command ;;
  *) exit 1 ;;
esac''')
        self.tool(self.bin / "curl", '''
if [ "$4" = "-o" ]; then
    /bin/cp "$PACKAGES/$(/usr/bin/basename "$6")" "$5"
    if [ -f artifacts/bad-download ]; then echo corrupt >> "$5"; fi
else /bin/cat artifacts/site.html; fi''')
        sdk = self.bin / "build-tools/35.0.0"
        sdk.mkdir(parents=True)
        self.tool(sdk / "apksigner", f'''
case "$1" in
  sign) /bin/cp "$6" "$5"; : > "$5.idsig" ;;
  verify) echo "Signer #1 certificate SHA-256 digest: {release.CERT}" ;;
  *) exit 1 ;;
esac''')
        self.tool(sdk / "zipalign", "exit 0")
        self.tool(sdk / "aapt2", "echo 'test package'")
        for artifact, files in {"macos-installer": [5], "macos-native": [6, 7],
                                "linux-x86_64": [8, 10], "linux-aarch64": [9, 11]}.items():
            folder = root / "artifacts" / artifact
            folder.mkdir()
            for index in files:
                (folder / self.names[index]).write_text(artifact)
        self.packages = root / "artifacts/not-staged"

    def tool(self, path, body):
        path.write_text("#!/bin/sh\nset -eu\n" + body + "\n")
        path.chmod(0o755)

    def cli(self, *args, ok=True):
        result = subprocess.run([sys.executable, "-B", "scripts/release.py", *args],
                                env=dict(os.environ, PATH=str(self.bin), ANDROID_HOME=str(self.bin),
                                         PACKAGES=str(self.packages)), cwd=self.root, text=True, capture_output=True)
        output = result.stdout + result.stderr
        self.assertNotIn("Traceback", output)
        self.assertEqual(result.returncode == 0, ok, output)
        return output.strip()

    def prepare_fixture(self):
        path = self.root / "artifacts/release" / self.git("rev-parse", "HEAD")
        self.packages = path / "packages"
        unsigned = path / "unsigned"
        unsigned.mkdir(parents=True)
        for name in release.APKS:
            (unsigned / name).write_text(name)
        (unsigned / "SHA256SUMS.txt").write_text(release.manifest(unsigned, release.APKS))
        return unsigned

    def stage(self, *args):
        self.prepare_fixture()
        output = self.cli("stage", "--linux", "1", "--macos", "2", "--sign", self.key, *args)
        self.calls.unlink()
        self.assertEqual({p.name for p in self.packages.iterdir()}, {*self.names, "SHA256SUMS.txt"})
        token = self.cli("review").splitlines()[0].split()[-1]
        self.assertIn(token, output)
        return token

    def approve(self, token, by="qa", ok=True):
        return self.cli("review", "approve", "--at", token, "--by", by, *EVIDENCE, ok=ok)

    def test_bad_key_or_changed_inputs_fail_before_remote_work(self):
        unsigned = self.prepare_fixture()
        stage = ("stage", "--linux", "1", "--macos", "2", "--sign")
        self.cli(*stage, self.root / ".gitignore", ok=False)
        self.assertFalse(self.calls.exists())
        (unsigned / release.APKS[0]).write_text("wrong build")
        self.cli(*stage, self.key, ok=False)
        self.assertFalse(self.calls.exists())

    def test_both_runs_checked_before_downloading_any_installer(self):
        self.prepare_fixture()
        self.cli("stage", "--linux", "1", "--macos", "1", "--sign", self.key, ok=False)
        self.assertEqual(self.calls.read_text().splitlines(), ["api", "api"])
        self.assertFalse(self.packages.exists())

    def test_one_review_then_publication_and_read_only_retry(self):
        token = self.stage()
        self.assertIn("QA", self.cli(*self.publish, ok=False))
        self.cli(*self.publish, "--delivery=--help", ok=False)
        self.approve(token)
        self.cli("publish", "--confirm-tag", "v0.0.0", ok=False)
        self.assertFalse(self.calls.exists())
        self.assertIn("site", self.cli(*self.publish))
        command = (self.root / "artifacts/release-command").read_text()
        self.assertIn("--verify-tag", command)
        self.assertIn("SHA256SUMS.txt", command)
        self.assertNotIn("stage.json", command)
        self.assertNotIn(".idsig", command)
        (self.packages.parent / "stage.json").unlink()
        self.cli(*self.publish, ok=False)
        self.assertIn("Verified anonymous", self.cli("verify"))
        self.assertEqual(self.calls.read_text().splitlines(), ["api", "release"])

    def test_no_self_approval_partial_or_dirty_review(self):
        token = self.stage("--writer", "dev")
        for writer in ("pm", " DEV ", " "):
            self.approve(token, by=writer, ok=False)
        for i in range(0, len(EVIDENCE), 2):
            self.cli("review", "approve", "--by", "qa", "--at", token,
                     *EVIDENCE[:i], *EVIDENCE[i + 2:], ok=False)
        self.cli("review", "reject", "--by", "qa", "--at", token, "--linux", " ", ok=False)
        self.cli(*self.publish, ok=False)
        self.approve(token)
        (self.root / "untracked").touch()
        self.approve(token, ok=False)
        self.cli(*self.publish, ok=False)
        self.assertFalse(self.calls.exists())

    def test_pasted_evidence_preserves_unicode_line_and_paragraph_separators(self):
        token = self.stage()
        self.cli("review", "approve", "--by", "qa", "--at", token,
                 "--android", "tablet\u2028تأیید\u2029phone", *EVIDENCE[2:])
        self.assertIn("QA approved", self.cli("review"))
        self.cli(*self.publish)

    def test_wrong_remote_tag_and_failed_download_have_distinct_recovery(self):
        self.approve(self.stage())
        wrong = self.root / "artifacts/wrong-tag"
        wrong.touch()
        self.assertIn("Tag must already point", self.cli(*self.publish, ok=False))
        self.assertEqual(self.calls.read_text().splitlines(), ["api"])
        wrong.unlink()
        corrupt = self.root / "artifacts/bad-download"
        corrupt.touch()
        failure = self.cli(*self.publish, ok=False)
        self.assertIn("Published bytes differ", failure)
        self.assertIn("scripts/release.py verify", failure)
        corrupt.unlink()
        self.cli("verify")
        self.assertEqual(self.calls.read_text().splitlines(), ["api", "api", "release"])

    def test_open_findings_survive_new_commit_until_rechecked(self):
        token = self.stage()
        self.approve(token)
        self.cli("review", "reject", "--at", token, "--by", "privacy", "--android", "title visible")
        self.cli(*self.publish, ok=False)
        self.git("commit", "--allow-empty", "-qm", "fix")
        new = self.stage()
        self.assertNotEqual(token, new)
        self.approve(token, ok=False)
        self.approve(new)
        self.assertIn("title visible", self.cli("review"))
        self.cli(*self.publish, ok=False)
        self.cli("review", "blocked", "--at", new, "--by", "Privacy", "--android", "device offline")
        self.cli(*self.publish, ok=False)
        self.assertFalse(self.calls.exists())
        self.approve(new, by="privacy")
        self.cli(*self.publish)

    def test_changed_bytes_checksums_or_source_receipt_block_release(self):
        token = self.stage()
        self.approve(token)
        extra = self.packages / "unexpected"
        extra.touch()
        self.cli(*self.publish, ok=False)
        extra.unlink()
        receipt = self.packages.parent / "stage.json"
        original = receipt.read_text()
        receipt.write_text(json.dumps({**json.loads(original), "linux": 3}))
        self.cli(*self.publish, ok=False)
        receipt.write_text(original)
        (self.packages / self.names[0]).write_text("replacement")
        self.cli(*self.publish, ok=False)
        (self.packages / "SHA256SUMS.txt").write_text(release.manifest(self.packages, self.names))
        self.cli(*self.publish, ok=False)
        self.approve(token, ok=False)
        self.assertFalse(self.calls.exists())

    def test_site_checks_public_links_without_staging_or_authentication(self):
        base = f"https://github.com/{release.REPO}/releases"
        links = [f"{base}/tag/{self.tag}"] + [
            f"{base}/download/{self.tag}/{name}" for name in [*self.names, "SHA256SUMS.txt"]]
        for urls in (links, links[1:], links[:-1], links + [f"{base}/download/v0.9.8/old.apk"]):
            (self.root / "artifacts/site.html").write_text("".join(f'<a href="{u}">link</a>' for u in urls))
            self.cli("site", ok=urls == links)
        self.assertFalse(self.calls.exists())


if __name__ == "__main__":
    unittest.main()
