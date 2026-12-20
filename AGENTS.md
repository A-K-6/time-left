# Time Left

Use this checkout's Git root and Gradle wrapper. Keep unrelated work intact. Check the branch and base before assuming local main is current.

```sh
scripts/check.py --plan               # inspect selection without building
scripts/check.py                      # staged, unstaged and new files vs HEAD
scripts/check.py --all --offline      # after warming dependencies
python3 -B scripts/test_workflow.py    # offline selector and release fixtures
scripts/release.py                    # read-only stable release plan
```

For a branch include committed changes with `scripts/check.py --base "$(git merge-base HEAD origin/main)"` using the intended upstream. Empty, shared, build and unknown changes run all local checks. See [setup](README.md#build-and-test) once per machine.

## Where to start

Kotlin lives under each module's `src/main/kotlin/dev/calendarquiet/`. Both clients depend on `:core`.

- `:core` (subpackage `core`) owns timer rules (`Timers`), focus credit, day layout, sync and release eligibility. Test policy here with synthetic inputs. Keep platform APIs out.
- `:app` starts at `MainActivity` → `ui/QuietScreen`. Compose, `timer/TimerCoordinator`, widget, notifications, alarms, providers and preferences stay Android-specific.
- `:desktop` (subpackage `desktop`) starts at `Main.kt` → `TimerWindow`. Swing, `DesktopSession`, `StateStore` and calendar adapters live here. Linux panel and calendar bridges are Python resources. Mac helpers live in `desktop/native`.

Android checks compile instrumentation. Device behavior needs a disposable device. Desktop Robot tests need a private display. The script uses Xvfb on Linux when available. Check skip counts. Never seed a real profile. Use [platform checks](VERIFICATION_0.9.1.md#reproduce) for changed integrations.

Follow [release gates](docs/releasing.md). Get explicit authorization before remote runs, signing, tagging, publishing or deployment.
