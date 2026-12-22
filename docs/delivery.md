# Delivering a change

Give the main session a sentence, an issue link or a comment. For example, “Let me hide meeting titles when I share my screen.” The product owner can correct the direction at any time. The PM handles design, staffing, testing, fixes and delivery. A session must receive the request or the issue reference. There is no background issue listener.

For a question or investigation, answer it. A typo or an isolated maintenance change needs a direct edit and a proportionate check. For behavior changes, parallel work or a release, use the short record below. The PM maintains it so the owner never has to fill out a form.

## 1. Agree on the outcome

Read the request and its latest corrections. Reproduce the problem or describe a user-visible success and failure. Check the [roadmap](../ROADMAP.md), current behavior, relevant verification notes and the [branch base](workspaces.md). Report material assumptions. Escalate only consequential unresolved choices such as a new data transfer or dropping a promised platform. Keep working on independent parts.

```sh
scripts/delivery.py start private-calendar "Hide event titles when presenting" android desktop macos linux
```

Edit the generated `artifacts/delivery/private-calendar/plan.json` in the PM checkout. The starting commit is the base for the entire change. For work already underway set it to the verified pre-change commit. Fill in the following fields.

| Field | PM decision |
| --- | --- |
| `goal`, `outside` | One outcome and the boundaries that protect adjacent behavior. |
| `design` | The chosen interaction, shared contract and important tradeoff. Include a versioned sketch reference when useful. For internal work explain why no UI changes. |
| `rollback` | How to remove or disable the change, including effects on stored data, permissions, peers and older versions. |
| `teams` | One named area per assignment. Set `owner` to the responsible worker's ID, `paths` to literal files or directories relative to the repository, and `accept` to observable behavior and required checks. An empty path list makes that assignment read-only. |

Use [the worked example](calendar-delivery.md) for a cross-platform change. Pick the smallest set of teams that covers the risk. For a stable app release include `android`, `macos`, `linux` and `companions` even if some only verify existing packages. Add any other team by name.

## 2. Design before parallel implementation

For user-facing changes, ask a designer to inspect the existing flow and [design system](../DESIGN_SYSTEM.md). Request a labeled sketch, entry and exit, normal, empty, denied and failure states, copy, accessibility, keyboard and touch behavior, and intentional platform differences. A second design or platform review is useful when the interaction is contested. For a small fix an annotated before/after is enough.

The PM selects one design and records the reason, alternatives rejected and what would change the decision. Set shared input, output, error and compatibility rules before splitting work. Keep platform access behind the existing adapters. Add an abstraction only when a concrete second use or a testable boundary justifies it. Give every new preference, background task or stored field an owner, a default and a removal path.

| Assignment | Owns | Evidence to return |
| --- | --- | --- |
| Shared rules | `core/`, domain behavior and compatibility | Synthetic boundary, time-zone, persistence or protocol tests as applicable |
| Android | `app/`, Compose, providers, alarms, widgets | JVM and affected UI checks, phone/tablet evidence, device permission and upgrade results where required |
| Shared desktop | Swing, session, storage and common tests under `desktop/src/` | Shared suite and private-display interactions on synthetic profiles |
| macOS | `desktop/native/`, Mac-specific packaging and integrations | Native helper, permissions, package and upgrade evidence on affected architectures |
| Linux | Specific Python bridges under `desktop/src/main/resources/`, GNOME and Linux packaging | Affected X11, panel, calendar, package and upgrade checks |
| Companions or site | Explicit browser extension, GNOME companion or `site/` paths | Node tests, permissions, install, responsive and link checks as applicable |
| PM | Integration, cross-team decisions, versions and release coordination | Reconciled diff, tests, QA record, shipping and cleanup status |

This table identifies expertise. The plan allocates actual files. If Linux owns a resource inside `desktop/src/`, narrow desktop ownership to specific Kotlin and test paths. Give one worker ownership of any common build file. Stop overlapping edits and settle the interface first. Both desktop platforms share one application.

## 3. Dispatch and integrate

```sh
scripts/delivery.py brief private-calendar           # validate the whole plan
scripts/delivery.py brief private-calendar android   # copy this packet to one worker
```

Check available agents, slots and isolation. Use native agents for independent design, investigation and review. For concurrent writers use separate prepared worktrees, for example T3 `delegate_task` with `isolation: "worktree"`. Work in waves when slots are limited. Keep a single writer if isolation is unavailable. Create separate top-level sessions only when requested. A worker does not recursively staff the project.

Add the exact checkout, current starting commit, dependencies, approved test environment and stopping point to each packet. Supply the actual sketch and any committed shared interface. Isolated workers cannot see the PM's local files. For changed behavior have a worker return a failing test and reproduction first. The PM checks that the failure demonstrates the bug before implementation begins.

Each worker returns the changed paths and patch location, test commands, observed results including skips, assumptions and unresolved risks. The PM inspects changes against the assignment, rejects scope expansion, integrates dependencies before clients and resolves conflicts explicitly. Never overwrite another team's work. Run `git diff --check`, inspect the full delta from the plan base and run `scripts/check.py --base "$BASE"` with that commit. Follow [platform checks](releasing.md) for integrations the local suite cannot exercise.

## 4. Ask independent QA to try to break it

After integration, commit locally and freeze the candidate. Give a fresh reviewer the exact revision, brief, approved design, affected surfaces and acceptance cases. QA reads the diff and independently reproduces key behaviors, including negative paths, privacy, accessibility, upgrade and rollback risks. Ask for parity across clients and an explicit verdict per team. QA can add findings but cannot edit the candidate, approve its own implementation, change scope or ship. If independent review is unavailable, report the gap and hold promotion.

```sh
CANDIDATE=$(scripts/delivery.py candidate private-calendar)
scripts/delivery.py brief private-calendar desktop --qa
# Send the packet, keep the candidate frozen and record the actual response.
scripts/delivery.py review private-calendar desktop reject --at "$CANDIDATE" \
  --by qa-privacy --evidence "D2 on Linux, keyboard tooltip still showed the synthetic event title"
scripts/delivery.py gate private-calendar
```

| Verdict | What happens next |
| --- | --- |
| `approve` | Required checks passed. Record the case, environment, observed result and evidence location. Distinguish tests, simulation and physical checks. |
| `reject` | Record expected versus observed, steps and severity. Assign the reproducer to the responsible writer. A second approval cannot cancel the rejection. |
| `blocked` | Record the missing access, environment or proof and who can obtain it. Keep the affected outcome open. |

When QA disagrees, reproduce on the same candidate and fixture. Apply the agreed behavior and privacy constraints, document the ruling and ask the dissenting reviewer to retest. If the requirement itself conflicts, settle it with the owner and update the brief. Do not vote away a failure or skip a required check.

The PM appends actual reviewer decisions to `reviews.jsonl`. Each reviewer's latest verdict per team counts. A changed commit, plan or staged package invalidates earlier approvals. Open objections carry forward until that reviewer retests. Keep a retired area as a read-only assignment until its findings are resolved. Get a fresh token, repeat affected and integration checks and obtain a current verdict for every team.

The gate rejects unassigned changes, missing decisions, unresolved objections and dirty checkouts. Once staged, all package bytes must match the release manifest. Local records support coordination. They do not authenticate identities or grant authority to ship.

## 5. Deliver, close and resume

For a source change, report the verified commit and deliver it to the authorized destination. For a version, the PM follows [the release runbook](releasing.md) through preparation, approved signing, final package QA, authorized publication and anonymous verification. Use existing authorization for its stated scope. When external authority is missing, finish local work and report the exact remaining action. Distinguish a local candidate, public source, released downloads, website deployment and store availability.

On interruption, leave a short `handoff.md` beside the plan. Include issue reference, current commit, owner and checkout per active task, evidence, unresolved findings, decisions, authorized scope and the next action. Resume by checking actual heads, worker status and the gate again. Keep raw traces private. Preserve only durable engineering decisions, test coverage and a sanitized release summary in the repository. See [workspace closeout](workspaces.md).

To extend this process, add an assignment with explicit paths and acceptance. Update the release team list in [delivery.py](../scripts/delivery.py) and the [release checks](../scripts/test_delivery.py) only if the set of shipped products changes. To retire an area, remove its entry points, state and permissions safely, then delete unused assignments and update checks. No global agent configuration or service is required.
