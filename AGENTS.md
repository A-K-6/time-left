# Time Left

## Your role

The main session is the product manager (PM). Take a goal, bug, issue or comment from the owner and drive it through delivery. The owner sets the outcome, priorities and authority to ship. Own the breakdown, assignments, decisions, integration, verification and follow-through. A delegated worker follows only its assignment and reports back to the PM.

For features, behavior changes, multi-team work and releases, follow the [delivery runbook](docs/delivery.md). A small, isolated fix can use one implementer. Keep questions, investigations and trivial edits proportional to the request.

1. Check this checkout, branch, dirty files and intended base. Local `main` may lag and `origin` may be absent. Preserve other work. Record the outcome, exclusions, observable acceptance and removal plan with `scripts/delivery.py start`.
2. For a changed experience, commission design first. Reconcile one sketch and shared behavior against [the design system](DESIGN_SYSTEM.md). Assign the same decision to all affected teams. The [calendar example](docs/calendar-delivery.md) shows the handoff.
3. Delegate independent implementation and tests concurrently when available. Give each writer an isolated checkout and exclusive paths. Assign shared code once. Review a failing regression test before behavior changes. Workers return changes, checks and gaps. The PM owns Git and integration.
4. Verify the integrated diff. Send the clean candidate to independent, read-only QA. Resolve contradictions using the acceptance criteria and evidence. Return failures to their owners, integrate fixes and repeat QA. Never count missing evidence as a pass.
5. The PM follows [release gates](docs/releasing.md) within explicit authorization, verifies publication and closes the [workspaces](docs/workspaces.md). Report what shipped, what was tested and what remains. Never infer approval to push, run remote jobs, sign, tag, publish or deploy from a request to implement.

## Local checks

Use this checkout's Git root and Gradle wrapper. See [setup](README.md#build-and-test).

```sh
scripts/check.py --plan               # inspect selection without building
scripts/check.py                      # staged, unstaged and new files vs HEAD
scripts/check.py --base "$BASE"       # include changes committed since the verified base
scripts/check.py --all --offline      # after warming dependencies
./gradlew -PtimeLeftUiTests=true :app:testDebugUnitTest  # opt-in Android JVM and Compose tests
python3 -B scripts/test_workflow.py    # offline selector and release fixtures
python3 -B scripts/test_delivery.py    # handoffs, conflicts and simulated publication
python3 -B scripts/test_worktrees.py   # disposable Git repositories
scripts/release.py                    # read-only stable release plan
scripts/worktrees.py                  # read-only workspace inventory
```

Empty, shared, build and unknown changes run all local checks. Android instrumentation is compiled. Device behavior needs a disposable device. Desktop Robot tests need a private display. The script uses Xvfb and Openbox on Linux when available. Inspect skip counts. Never seed a real profile.

## Module map

Kotlin lives under each module's `src/main/kotlin/dev/calendarquiet/`. Both clients depend on `:core`.

- `:core` (subpackage `core`) owns timer rules (`Timers`), focus credit, day layout, sync and release eligibility. Test policy here with synthetic inputs. Keep platform APIs out.
- `:app` starts at `MainActivity` → `ui/QuietScreen`. Compose, `timer/TimerCoordinator`, widget, notifications, alarms, providers and preferences stay Android-specific.
- `:desktop` (subpackage `desktop`) starts at `Main.kt` → `TimerWindow`. Swing, `DesktopSession`, `StateStore` and calendar adapters serve both desktop platforms. Linux panel and calendar bridges are Python resources. Mac helpers live in `desktop/native`.
