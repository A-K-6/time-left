"""Exercise the actual worktree command only in disposable Git repositories."""
from pathlib import Path
import subprocess
import sys
import unittest

from git_fixture import GitFixture


SCRIPT = Path(__file__).with_name("worktrees.py").resolve()


class WorktreesTest(GitFixture):
    def setUp(self):
        super().setUp()
        (self.root / ".gitignore").write_text("artifacts/\n.env\nbuild/\n")
        self.git("add", ".gitignore")
        self.git("commit", "-qm", "base")
        self.head = self.git("rev-parse", "HEAD")
        self.worker = self.root.parent / "checkout with spaces"
        self.branch = "t3/calendar"
        self.git("worktree", "add", "-qb", self.branch, self.worker)

    def command(self, *args, cwd=None, ok=True):
        result = subprocess.run([sys.executable, "-B", SCRIPT, *args],
                                cwd=cwd or self.root, capture_output=True, text=True)
        self.assertEqual(result.returncode == 0, ok, result.stdout + result.stderr)
        return result.stdout + result.stderr

    def refuse(self, branch=None, head=None, cwd=None):
        output = self.command("--retire", branch or self.branch, "--finished-at",
                              head or self.head, cwd=cwd, ok=False)
        self.assertNotIn("Traceback", output)
        self.assertTrue(self.worker.is_dir())
        self.assertTrue(self.root.is_dir())
        return output

    def test_inventory_and_preview_do_not_remove_then_exact_removal_keeps_branch(self):
        report = self.command()
        for value in (self.branch, self.head, str(self.worker), "main"):
            self.assertIn(value, report)
        self.command("--retire", self.branch)
        self.assertTrue(self.worker.exists())
        self.command("--retire", self.branch, "--finished-at", self.head)
        self.assertFalse(self.worker.exists())
        self.assertEqual(self.git("rev-parse", self.branch), self.head)
        self.assertNotIn(self.branch, self.git("worktree", "list"))

    def test_dirty_untracked_ignored_and_staged_files_survive(self):
        for name in (".env", "artifacts/review.json", "app/build/output", "new\nfile"):
            with self.subTest(name=name):
                path = self.worker / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("private fixture")
                output = self.refuse()
                self.assertNotIn("private fixture", output)
                self.assertEqual(path.read_text(), "private fixture")
                path.unlink()
                if path.parent != self.worker:
                    path.parent.rmdir()
        (self.worker / ".gitignore").write_text("change")
        self.refuse()
        self.git("add", ".gitignore", cwd=self.worker)
        self.refuse()

    def test_stale_preview_and_unmerged_commits(self):
        self.command("--retire", self.branch)
        self.git("commit", "-qm", "worker only", "--allow-empty", cwd=self.worker)
        changed = self.git("rev-parse", "HEAD", cwd=self.worker)
        self.refuse(head=changed)
        self.git("merge", "--ff-only", self.branch)
        self.refuse()
        self.refuse(head=changed[:8])

    def test_protect_primary_current_locked_detached_and_missing(self):
        self.refuse(branch="main", cwd=self.worker)
        self.refuse(cwd=self.worker)
        self.refuse(branch="absent")
        self.git("worktree", "lock", self.worker)
        self.refuse()
        self.git("worktree", "unlock", self.worker)
        self.git("switch", "--detach", "-q", cwd=self.worker)
        self.refuse()
        self.assertIn("detached", self.command().lower())

    def test_protect_public_branches_even_in_linked_checkouts(self):
        self.git("branch", "-m", "manager")
        for name in ("main", "gh-pages", "release/v1.0.0"):
            with self.subTest(name=name):
                self.git("branch", "-m", name, cwd=self.worker)
                self.refuse(branch=name)

    def test_hidden_changes_and_active_operations_are_retained(self):
        admin = Path(self.git("rev-parse", "--absolute-git-dir", cwd=self.worker))
        (admin / "MERGE_HEAD").write_text(self.head + "\n")
        self.assertIn("operation", self.refuse())
        (admin / "MERGE_HEAD").unlink()
        self.git("update-index", "--assume-unchanged", ".gitignore", cwd=self.worker)
        (self.worker / ".gitignore").write_text("private change")
        self.assertIn("index flags", self.refuse())

    def test_missing_checkout_is_reported_without_pruning(self):
        moved = self.root.parent / "offline checkout"
        self.worker.rename(moved)
        self.assertIn("missing", self.command().lower())
        self.command("--retire", self.branch, "--finished-at", self.head, ok=False)
        self.assertIn(self.branch, self.git("worktree", "list", "--porcelain"))
        self.assertTrue(moved.is_dir())


if __name__ == "__main__":
    unittest.main()
