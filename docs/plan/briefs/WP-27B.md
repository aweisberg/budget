# WP-27B: Rebuild goes

Branch: `wp/27b-rebuild-goes`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`, and do not run `scripts/check-real`, `scripts/propose-real` or `scripts/scrub-samples`.

## Goal

Rebuild (02 §8.2) makes the database again by replaying its log through the services. Nothing about tracking spending needs it, and it taxes every change: each new kind of logged edit must also be taught to replay, and its tests are the slowest in the core. What protects the data stays: the log is append-only, the originals are archived, a snapshot is taken nightly when something changed and before every migration, apply and reparse, and reparse still carries a parser fix to files already imported.

This package only removes. Lead's decision, 2026-12-09, under the user's instruction to simplify what spending does not need.

## Read

- `CLAUDE.md`
- `docs/design/02-ingest-ledger.md` §8; `docs/plan/handoff/WP-21C.md`, `WP-21G.md`
- `docs/plan/handoff/WP-27.md` ("Also not needed")
- `core/src/main/java/budget/core/app/` (`RebuildService`, `Replay`, `Replayer`, `ReplayEvent`, `RebuildFailed`, `Unreplayable`, `Services`, `DecisionService`, `ConfigApplyService`, `LedgerComparison`, `ReparseService`), `store/` (`ChangeLog`, `ChangeEntry`, `ChangeDetail`, `ChangeKind`, `Db`, `Stores`), the imports screen, its forms and methods, `scripts/lib/e2e.py`

## Deliver

1. **The rebuild and its replay go**: `RebuildService`, `Replay`, `Replayer`, `ReplayEvent`, `RebuildFailed`, `Unreplayable`; the method `import.rebuild`, its form, its key and what the imports screen says of a last rebuild; the e2e step.
2. **What only the replay used goes with it.** Follow each of these and remove it if nothing else uses it; keep it, unchanged, if something does, and say which in the handoff note:
   - `ChangeLog.Script`, `ChangeLog.replaying`, and the script branch of `append`;
   - `DecisionService.replaying` and the `replaying` flag; `Services.replaying`;
   - `ConfigApplyService.applyKept` and the `decidedThen` it takes, through `ConfigPlanner`;
   - `ChangeEntry.saysOnlyItsDetail`; the readers on `ChangeDetail` rows that only the replay called (`Row.category()`, `rule()`, `budget()`, `account()`, `Import.offeredBy()`, `Decision.set()`), unless reparse, a screen or a test of something kept reads through them;
   - `Db.replaceWith` and what it needs in `Db`;
   - what of `LedgerComparison` reparse does not use;
   - `Stores.snapshots` if only the rebuild read through it.
3. **What old databases and folders may still hold stays readable.** A log may have `rebuild` rows and a backups folder may have `…-rebuild.sqlite3` files: `ChangeKind.REBUILD` with its detail record and `SnapshotReason.REBUILD` stay, each with one line saying that nothing writes it any more. Nothing else of the rebuild stays for this reason.

Items 1 and 2 may be one commit or several, as compiles; item 3 is part of them.

### Also goes (found by WP-27)

4. **The chart.** No client draws one: the terminal client does not ask for it, so the core has only ever sent its fallback, a list that repeats the report's `Total` row. `view/Chart.java`, the chart block in `Block` and `Screen`, the chart and its fallback list on `SpendingScreen`, and the reading of the client's `blocks` in the hello if nothing else reads it. Its own commit.
5. **`BudgetService.cell`**, its record `Allocated` and `Allocations.inMonth`. Main code uses it once, in `BudgetMethods.uncategorized`, to count a month's uncategorised transactions: count them with what the transactions list already has. The tests that used it to compare a row with the tables compare with `Allocations.monthly` or the list's own total. If a test cannot say the same thing without it, leave it and say why. Its own commit.

## Tests

- The tests of what goes, go: `RebuildServiceTest`, `ReplayEventTest`, and the cases elsewhere that are about a rebuild. Name them in the handoff note.
- `RebuildServiceTest.everyRowOfTheHistoryIsWhatItsKindHoldsWrittenAgain` protects the log's format, not the rebuild: move its assertion to where a history with every kind of row is already built (or `ChangeDetailTest`), without building a new expensive fixture for it.
- Every other test keeps its name and its assertions.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit; say how many files changed during the package and that each is the rebuild or the chart leaving a screen.
3. `scripts/e2e` exits 0.
4. `grep -rn -i 'rebuil\|replay' core/src/main/java server/src/main/java tui/budget_tui scripts` shows only what item 3 keeps; `grep -rn -i 'chart' core/src/main/java tui/budget_tui` shows nothing.
5. `git status --short` is empty afterwards.
6. In the handoff note: lines of main and of test code removed, and the core's surefire time before and after.

## Out of scope

Reparse, snapshots, the authored file and its apply: all stay as they are. Do not edit `docs/design/`: the lead does.

## Notes

No new dependencies. If removing something would change what reparse or apply does, stop that part and write the question in the handoff note.
