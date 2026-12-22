# Time Left

The main session owns the result. Work in this checkout by default. Answer questions directly. For a change, follow the [short workflow](docs/delivery.md).

1. Confirm the branch, starting commit and existing edits. Local `main` can lag and `origin` can be absent. Preserve other work.
2. Reproduce the problem. For behavior changes, see a failing test before the fix. For UI, use the [design system](DESIGN_SYSTEM.md) and check the rendered result.
3. Make the smallest complete change, inspect the diff and run `scripts/check.py`. Report the result, evidence and any gaps.

Work alone unless independent work will save time or reduce risk. Use at most two helpers total, including the reviewer. Isolate concurrent writers by [checkout and path](docs/workspaces.md). Keep one owner for shared Swing on Linux and Mac.

For high-risk changes or releases, use one independent read-only review. Group findings and recheck affected paths with the same reviewer. For a [release](docs/releasing.md), review the exact packages. Require explicit permission for pushes, hosted jobs, signing, tagging, publication and deployment.

## Local checks

```sh
scripts/check.py                 # uncommitted changes
scripts/check.py --base "$BASE"  # include committed changes
scripts/check.py --plan          # preview selection
scripts/check.py --all --offline # full checks with a warm cache
```

Use the [local setup](README.md#build-and-test), private profiles and synthetic data. Report skips. Compiling instrumentation does not exercise a device.

## Module map

- `:core` owns shared timer rules, focus credit, day layout, sync and release eligibility.
- `:app` owns Android UI, timers, widgets, alarms and providers. Start at `MainActivity` and `QuietScreen`.
- `:desktop` owns Swing, storage and calendar adapters. Start at `Main.kt` and `TimerWindow`. Platform helpers live in `desktop/native` and desktop resources.
