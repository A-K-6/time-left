# Delivering a change

Give the main session one outcome or an [issue](https://github.com/A-K-6/time-left/issues/new?template=product.md). The same session owns the change through verification.

## Make the change

1. Check `git status --short --branch` and the intended base. Save `BASE=$(git rev-parse HEAD)` before editing. Include earlier work by using its actual starting commit instead.
2. Reproduce a failure and define what success looks like. For UI, sketch the interaction and its recovery in the session. See the [calendar example](calendar-delivery.md).
3. Review a failing regression test, fix it, inspect the diff including new files, then run `scripts/check.py --base "$BASE"`. Verify the affected interaction. Report the commit, what passed and what remains.

Workflow-only changes run offline Python tests. App or desktop source edits run their module checks. Shared, build, unknown and empty changes run all local checks. Add `--plan` to preview.

## When extra help matters

Stay in one checkout by default. Use up to two helpers total only for independent work. Give each a concrete result and exclusive scope. [Isolate parallel writers](workspaces.md). Keep Git and integration with the main session.

For privacy, data loss, migrations or a [release](releasing.md), reserve one helper for a single independent review of the clean result. If releasing, combine this with package review. Batch findings, fix them together and have the same reviewer recheck the affected paths. A missing required check stays open. Skip routine planning files and per-platform sign-offs.

If interrupted, leave a short private note with the commit, evidence, open findings, permissions and next step. Otherwise finish when the outcome is verified.
