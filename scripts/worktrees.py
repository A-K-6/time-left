#!/usr/bin/env python3
"""List worktrees against the current HEAD. Retirement is a preview until confirmed."""
import argparse
import os
from pathlib import Path
import subprocess
import sys


OPERATIONS = {
    "MERGE_HEAD", "CHERRY_PICK_HEAD", "REVERT_HEAD", "BISECT_START", "REBASE_HEAD",
    "rebase-apply", "rebase-merge", "sequencer", "index.lock", "HEAD.lock",
}


def git(*args, cwd=None, allow_one=False):
    result = subprocess.run(["git", "--no-optional-locks", *args], cwd=cwd, capture_output=True)
    if allow_one and result.returncode == 1 and not result.stderr:
        return None
    if result.returncode or result.stderr:
        raise RuntimeError(f"git {args[0]} failed or issued a warning")
    return os.fsdecode(result.stdout).removesuffix("\n")


def verify_checkout(tree, primary, common):
    path = Path(tree["worktree"])
    if (path.resolve(strict=True) != path or
            Path(git("rev-parse", "--show-toplevel", cwd=path)) != path or
            git("rev-parse", "--path-format=absolute", "--git-common-dir", cwd=path) != common):
        raise RuntimeError("checkout path or repository mismatch")
    admin = Path(git("rev-parse", "--absolute-git-dir", cwd=path))
    if not primary:
        # A linked checkout and its administrative directory must point at each other.
        backlink = os.fsdecode((admin / "gitdir").read_bytes()).removesuffix("\n")
        if (admin.parent != Path(common) / "worktrees" or
                (admin / backlink).resolve(strict=True) != path / ".git"):
            raise RuntimeError("worktree registration mismatch")
    if (git("rev-parse", "--verify", "HEAD", cwd=path) != tree.get("HEAD") or
            git("symbolic-ref", "-q", "HEAD", cwd=path, allow_one=True) != tree.get("branch")):
        raise RuntimeError("HEAD or branch mismatch")
    return admin


def matches_index(path, index):
    """Git status may miss nested metadata and case collisions. Check exact names on disk."""
    expected = {item.split("\t", 1)[1] for item in index if item}
    expected.add(".git")  # The linked checkout's verified registration file.

    def fail(error):
        raise error

    for parent, directories, files in os.walk(path, onerror=fail, followlinks=False):
        if ".git" in directories:
            return False
        root = Path(parent)
        files.extend(name for name in directories if (root / name).is_symlink())
        for name in files:
            relative = (root / name).relative_to(path).as_posix()
            if relative not in expected:
                return False
            expected.remove(relative)
    return not expected


def inspect_tree(tree, primary, current, common, base):
    path = Path(tree["worktree"])
    head = tree.get("HEAD", "")
    ref = tree.get("branch", "")
    branch = ref.removeprefix("refs/heads/")
    keep = []
    if primary:
        keep.append("primary")
    if path == current:
        keep.append("current")
    if not ref.startswith("refs/heads/"):
        keep.append("bare" if "bare" in tree else "detached")
    if branch in {"main", "master", "gh-pages", "release"} or branch.startswith("release/"):
        keep.append("public branch")
    if "locked" in tree:
        keep.append("locked")
    if "prunable" in tree or not path.is_dir():
        keep.append("missing or stale registration")
    elif "bare" not in tree:
        try:
            admin = verify_checkout(tree, primary, common)
            if OPERATIONS.intersection(os.listdir(admin)):
                keep.append("Git operation in progress")
            if not base:
                keep.append("current HEAD unavailable")
            elif git("merge-base", "--is-ancestor", head, base, allow_one=True) is None:
                keep.append("unmerged into current HEAD")
            # Status can hide edits to assume-unchanged or skip-worktree entries.
            index = git("ls-files", "-v", "--stage", "-z", cwd=path).split("\0")
            if any(item.startswith("S") or item[:1].islower() for item in index):
                keep.append("index flags can hide edits")
            if any(item[2:9] == "160000 " for item in index):
                keep.append("submodule may contain ignored files")
            status = git("status", "--porcelain=v1", "-z", "--no-renames", "--untracked-files=all",
                         "--ignored", "--ignore-submodules=none", cwd=path)
            kinds = {"??": "untracked files", "!!": "ignored files"}
            keep.extend(sorted({kinds.get(item[:2], "tracked changes")
                                for item in status.split("\0") if item}))
            if not keep and git("for-each-ref", "--format=%(refname)", "refs/worktree",
                                "refs/bisect", "refs/rewritten", cwd=path):
                keep.append("private worktree refs")
            if not keep and not matches_index(path, index):
                keep.append("disk contents differ from index")
        except (OSError, ValueError):
            keep.append("cannot verify checkout or registration")
        except RuntimeError as error:
            keep.append(str(error))
    return branch or ("(bare)" if "bare" in tree else "(detached)"), head, path, keep


def review(branch):
    current = Path(git("rev-parse", "--show-toplevel"))
    common = git("rev-parse", "--path-format=absolute", "--git-common-dir")
    base = git("rev-parse", "--verify", "-q", "HEAD", allow_one=True)
    records = git("worktree", "list", "--porcelain", "-z").rstrip("\0").split("\0\0")
    trees = []
    for record in records:
        fields = (field.partition(" ") for field in record.split("\0"))
        trees.append({key: value for key, _, value in fields})
    if any(not tree.get("worktree") for tree in trees):
        raise RuntimeError("invalid worktree registry")
    refs = [tree.get("branch") for tree in trees]
    target = "refs/heads/" + branch if branch is not None else None
    if target and refs.count(target) != 1:
        raise RuntimeError("expected exactly one registered checkout of that branch")
    rows = []
    paths = [Path(tree["worktree"]) for tree in trees]
    if target and paths.count(current) == 1:
        source = paths.index(current)
        verify_checkout(trees[source], source == 0, common)
    for index, tree in enumerate(trees):
        if target and refs[index] != target:
            continue
        name, head, path, keep = inspect_tree(tree, index == 0, current, common, base)
        if paths.count(current) != 1 or paths.count(path) != 1:
            keep.append("ambiguous or missing registration")
        elif trees[paths.index(current)].get("HEAD") != base:
            keep.append("current HEAD differs from registry")
        if refs[index] and refs.count(refs[index]) > 1:
            keep.append("branch checked out more than once")
        if any(path in other.parents for other in paths):
            keep.append("contains another worktree")
        rows.append((name, head, path, keep))
    return base, rows


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--retire", metavar="BRANCH", help="preview one exact local branch")
    parser.add_argument("--finished-at", metavar="FULL_SHA",
                        help="confirm finished work and remove its clean checkout")
    args = parser.parse_args()
    if args.finished_at is not None and args.retire is None:
        parser.error("--finished-at requires --retire")
    if any(name in os.environ for name in ("GIT_DIR", "GIT_WORK_TREE", "GIT_COMMON_DIR", "GIT_INDEX_FILE")):
        raise RuntimeError("unset Git directory and index overrides before inspecting worktrees")

    base, rows = review(args.retire)
    print(f"Current HEAD {base or '(unavailable)'}")
    for branch, head, path, keep in rows:
        decision = "KEEP - " + ", ".join(keep) if keep else "clean and merged"
        print(f"{branch}  {head}  {str(path)!r}  {decision}")
    if args.retire is None:
        return
    branch, head, path, keep = rows[0]
    if args.finished_at is None:
        print("Preview only." if keep else "Preview only. Confirm finished work with --finished-at FULL_SHA.")
        return
    if keep:
        raise RuntimeError("cannot retire this checkout")
    if args.finished_at != head:
        raise RuntimeError("--finished-at must match the full checkout HEAD")
    if review(branch) != (base, rows):
        raise RuntimeError("worktree or current HEAD changed during review")
    git("worktree", "remove", "--", path)
    print(f"Removed {str(path)!r}. Kept branch {branch} at {head}.")


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, ValueError) as error:
        sys.exit(f"worktrees: {error}")
