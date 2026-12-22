# Optional worktrees

Most changes stay in the current checkout. Use this guide only for parallel writers or when asked to retire a workspace.

## Before parallel work

Run `git status --short --branch`, `git remote -v` and `scripts/worktrees.py`. Verify the intended base. If needed, read public main with `git ls-remote https://github.com/A-K-6/time-left.git refs/heads/main`. Preserve unpublished work.

Give each writer a separate checkout at the verified commit and exclusive paths. Share [dependency caches](../README.md#build-and-test). Isolate profiles, test calendars, builds and logs. Keep signing credentials outside worker checkouts.

## Retire one finished worktree

Review the complete patch, integrate it and verify the result. Confirm the owner and session manager are finished. Stop task-owned processes. Inspect local files, including ignored evidence and private refs. Preserve anything valuable or uncertain. Never force cleanup.

```sh
git --no-optional-locks -C "$WORKER" status --short --ignored=matching
git -C "$WORKER" log --oneline HEAD --not "$INTEGRATED_HEAD"
scripts/worktrees.py --retire "$BRANCH"  # preview from the integration checkout
```

Only after reviewing the path, branch and full worker commit, run `scripts/worktrees.py --retire "$BRANCH" --finished-at "$REVIEWED_SHA"`. Check `scripts/worktrees.py` again. The script removes only a clean, merged linked checkout and preserves its branch. Leave active, locked, unmerged, hidden or uncertain work intact. A squash or cherry-pick can leave a source commit unmerged.
