# Workspace closeout

The PM owns the integration checkout. A worker owns one bounded change until the PM has integrated it and checked the result. A quiet session, old timestamp or merged commit does not establish that a checkout is disposable.

## Before dispatch

Run these commands from the intended integration checkout.

```sh
git status --short --branch
git remote -v
git rev-parse HEAD
scripts/worktrees.py
```

Verify the intended upstream before choosing a base. With no remote configured, `git ls-remote https://github.com/A-K-6/time-left.git refs/heads/main` reads public main. Honor an explicitly selected base. Fast-forward only a clean checkout within scope. Preserve unpublished commits and other checked-out branches. Record the full starting commit, owner, worktree path and assigned files in the PM handoff. Check for an existing owner before dispatch.

Give parallel writers isolated worktrees from the reviewed starting commit. Keep a single writer per path. Share dependency caches as described in [setup](../README.md#build-and-test). Keep disposable profiles, test calendars, generated files and logs separate. A worker must never need the release keystore.

## At handoff

1. Stop the worker and its tests, watchers and local services. Confirm the associated session has finished and its manager allows detaching the worktree. Leave any active or uncertain session intact.
2. Collect the patch including new files, the test results and outstanding risks. Compare it with the agreed file list and review it in the PM checkout. Verify the integrated commit and retain a way to restore it. A squash or cherry-pick can leave a source commit outside the integration history. Keep that branch for deliberate review.
3. Save durable decisions, bug reproductions and sanitized verification evidence. Keep private QA records needed for a future release with the PM. Account for untracked and ignored data before removing any checkout, including this project's ignored `artifacts/` folder. Do not copy secrets into Git.
4. Stop task-owned processes before moving or discarding their outputs. Inspect the specific directory first. Move evidence or unknown files to approved storage. Only discard files known to be disposable for this task, with authority to do so. Never mass-clean siblings, global Gradle or SDK caches, unrelated temporary files, Git checkpoints or session history.

```sh
# Inspect one worker privately, including ignored files and pending changes.
git --no-optional-locks -C "$WORKER" status --short --ignored=matching --untracked-files=normal
git -C "$WORKER" diff --stat HEAD
git -C "$WORKER" log --oneline "$INTEGRATED_HEAD"..HEAD
```

For example, after checking that the worker's `artifacts/` contains only this item's test evidence, move it to a fresh directory in the PM checkout. Recheck the worker before retirement. Treat generated `.gradle/`, `.kotlin/` and module `build/` outputs separately from evidence, local properties and credentials.

```sh
hold=$(mktemp -d "$PWD/artifacts/delivery/${ITEM:?}/worker.XXXXXXXX") &&
  mv -- "${WORKER:?}/artifacts" "$hold/"
```

## Retire one finished worktree

From the checkout containing the integrated work, review the inventory. It compares with **the current HEAD**, even when `main` is missing or stale. Supply the exact local worker branch. Review its path, full commit and reasons to keep it.

```sh
scripts/worktrees.py
scripts/worktrees.py --retire "$BRANCH"                              # preview
scripts/worktrees.py --retire "$BRANCH" --finished-at "$REVIEWED_SHA"
scripts/worktrees.py
```

The third command confirms the worker has finished and removes one clean, merged linked checkout. Use the full worker commit you reviewed, never a freshly substituted value. The script rechecks the registration, head, branch, ancestry and local files. It retains primary, current, public, detached, locked, dirty, ignored, unmerged and unverifiable checkouts. It also checks for private worktree refs and compares files on disk with the index to catch nested repositories and hidden files. Git cannot make the final inspection and removal atomic. Never run this against a concurrent writer.

The branch and commits remain available for recovery. After verifying the result and confirming no owner needs the local branch, use `git branch -d -- "$BRANCH"` only for an authorized, merged task branch. Leave remote branches and stale registrations alone until reviewed separately. Never force a removal. Report the worktrees retired and give a reason and next action for each remaining task-owned checkout.
