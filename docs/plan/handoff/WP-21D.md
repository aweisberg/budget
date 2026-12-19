# WP-21D handoff

Branch `wp/21d-review-fixes`. Complete: four commits, one for each fix, this note, and the lead's second pass
(the start rule looks at the oldest unsaved change).

## Done
- **1. The home is the owner's alone (ST1, ST3).** `budget.core.store.OwnerOnly` is the one place that states the
  modes (`Mode.FOLDER` 0700, `WRITTEN` 0600, `KEPT` 0400) and makes owner-only things: `folder` (make with the
  missing folders above it, or tighten), `write` (temporary name, write, force, mode, atomic move, folder sync),
  `part` and `clearParts` (the empty temporary file a snapshot is filled into, and what a kill left), `sync`,
  `syncFolder`, `database` (the file is made empty and 0600 before SQLite opens it, or tightened with `-wal` and
  `-shm`), and `tightenHome` (the sweep at start). `ArchiveStore`, `AppliedFiles` and `BackupService` use it and
  declare no mode of their own; `Db.open` calls `database`, so every database a `Db` opens, the rebuilt one and
  the one `replaceWith` puts in place included, is 0600. `ConfigLoader` makes a missing home through it.
  `Core.start` begins with `tightenHome`: one INFO line with the counts when anything was tightened, a
  `StartupException` naming the home when something cannot be.
  `Sha256.hex` replaces the three private copies (ST3).
  Tests: `OwnerOnlyTest`; `ArchiveStoreTest`, `AppliedFilesTest`, `DbTest`, `RebuildServiceTest` (the modes of
  everything a history and a rebuild left), `CoreTest` (a loose home is closed at start; one that cannot be).
  Test support: `budget.core.Modes` (core), `TestHome.modes` (server).

- **2. An unexpected failure leaves a trace (R1, RB1, RT7).** `budget.core.model.Trace.of(throwable)` renders
  the class name and the stack frames of the throwable and of each cause (the frames a cause shares are counted,
  as Java does), and no message. `JsonRpcDispatcher` logs every failure it answers with "Internal error" at
  WARNING as `<method> failed: <trace>`; a refusal is not logged. `RebuildService` logs what stops a replay
  event or a step as `rebuild stopped at change <id> (<kind>): <trace>`, or the class name alone for a
  `DomainException` or `Unreplayable`. Every other place is listed under Decisions.
  Tests: `TraceTest`, `JsonRpcDispatcherTest`, `RebuildServiceTest`, `RpcServerTest`, `BackupSchedulerTest`.
  Test support: `budget.core.LogCapture` (the loggers of given classes), used by `BackupServiceTest` and
  `ConfigApplyServiceTest` in place of their own handlers, and by the new tests.

- **3. The total of a capped list (VW1).** `TransactionsScreen.build` sums the total rows over everything
  found and makes rows of the first `cap`; the notice and the status line are as they were. Test:
  `TxnScreensTest.theTotalsOfACappedListAreOverEverythingFoundAndTheRowsAreTheOnesShown`, with a cap of 3 on the
  shared samples fixture, against sums by category kind made in the test from `BrowseService`'s list; it first
  checks that each of the four kinds has amounts beyond the rows shown. The capped half of
  `ScreensTest.theTotalIsTheSumOfTheRowsShown` asserted the defect and is gone (the test is now
  `theTotalIsTheSumOfTheRows`).

- **4. A nightly snapshot only when something changed (AP6).** `BackupService.nightly()` returns a sealed
  `Nightly`: `Taken(snapshot)` or `Unchanged(newest)`. When the newest snapshot of any reason has the tally of
  the live database the run writes nothing, deletes nothing and logs one INFO line (`nothing has changed since
  snapshot <name>: none taken`); otherwise it is as before (snapshot, export beside it, retention).
  `BackupService.unsavedSince()` replaces `overdue()` and `STALE`: the time of the oldest change that the
  newest snapshot does not hold, or empty. `BackupScheduler` runs a minute after start only when that time is
  before the last time the local clock read the hour; when every unsaved change was made since, they wait.
  `ChangeLog.firstAfter` and `Snapshots.tallyOf` are new. No schema change.
  Tests: `BackupServiceTest` (two runs and nothing between; an import, a decision and a rule between; a
  snapshot of each reason after the last change; a migration between; a rebuild between; `unsavedSince`),
  `BackupSchedulerTest` (each case of the start rule on the driven clock), `SnapshotsTest`.

## Next
- Nothing.

## Decisions
- **Tightening only takes away.** A permission the rule does not allow is removed; none is ever added, the
  owner's included (a folder made read-only stays so, as `BackupService` had it).
- **The sweep at start** tightens the home, then `archive/`, `backups/` and `applied/` with every folder
  (0700) and every regular file under them at any depth (`archive/` and `applied/` 0400, `backups/` 0600: a file
  the user put in `backups/` is tightened too, never deleted), `logs/` itself and not the files in it (06 §5
  gives log files no mode; WP-22 makes them), and the database with `-wal` and `-shm`. `core.yaml`, `inbox/` and
  anything else at the top of the home are left.
- **Symbolic links.** The sweep works on the folder the home's path leads to (a home that is itself a link is
  the user's choice of place). Inside it no link is followed or changed: a link in `archive/`, or `backups/`
  being a link to another disk, is skipped. `BackupService` still tightens a linked `backups/` folder when it
  writes a snapshot there, as before.
- **A home that cannot be tightened**: the only way the core's own files resist is a folder it cannot look
  into, or a file of another account's. The message is `the home folder <home> cannot be closed to other
  accounts (<exception class>): every file and folder in it must belong to the account the core runs as`.
- **Temporary files** are all `.part-<random>` now (they were `.tmp-*.part`, `.applied-*.part`,
  `.snapshot-*.part`). `BackupService` and `AppliedFiles` clear the ones a kill left before they write, as
  before; `ArchiveStore` does not, because two uploads can write to one month's folder at once.
- **The export beside a nightly snapshot** is moved into place with an atomic move like every other file (it
  was `REPLACE_EXISTING`); a folder in its way still fails the export and not the run.
- `OwnerOnly` also names the folders (`ARCHIVE`, `BACKUPS`, `APPLIED`, `LOGS`); `BackupService.FOLDER` and
  `AppliedFiles.FOLDER` are those.

- **Every throwable or exception message that reaches a log line in `core` and `server`:**
  - `JsonRpcDispatcher.handle`, unexpected `RuntimeException`: logged nothing; now `Trace`. The method name is
    logged only if it is registered (or `system.hello`), else `?`, so no client text reaches the line.
  - `RebuildService`, both catches: logged the simple class name; now `Trace` unless it is a refusal.
  - `RpcServer.serve`, `IOException | RuntimeException`: logged `rpc failed: <simple class>`; now
    `rpc method=<name> failed: <trace>`.
  - `BackupScheduler`, both catches: passed the throwable to the logger (message and all); now `Trace`.
  - `BackupService.nightly`, the export's `RuntimeException`: logged its message, which could quote a rule or
    a note; now `Trace`. Its `IOException` stays in words (below).
  - `Main`, an unexpected failure at start: printed `e.toString()` to standard error, which is the service's
    log; now `Trace`. A `StartupException`'s message is still printed as it is: those are our own sentences,
    values of `core.yaml`, and the JDK's reasons for a certificate or a port.
  - **Stay as they are:** `BackupService.why` for an `IOException` (the file system's reason, or the class and
    a message that is a path under `backups/`) and for a `StoreException` (our own sentences with counts, or
    SQLite's message, which names tables and columns and never a bound value); it is also what the status
    shows. `ConfigApplyService.keep` (an `IOException`'s class and message: a path under `applied/` or our own
    fixed sentence). `ReparseService.bytes` (the simple class name of an `IOException`). `Core.closeToOthers`
    (the simple class name in the `StartupException`).
  - No other `LOG.log` call in `core` or `server` takes a throwable, and no other `getMessage()` reaches a log
    line: the rest go to the user as a refusal or a form error.
- `Trace` is in `budget.core.model` because it is pure and every package and the server may import that one.
- Suppressed exceptions are not rendered, only the chain of causes.

- **What is compared (item 4).** `Snapshots.Tally` gained a fourth number, the id of the newest `change_log`
  row. The brief names the three the tally had (schema version, rows of `change_log`, rows of `txn`); 04 §4
  names the newest id. Neither alone is enough: a migration need not add a row (hence the schema version), and
  a second rebuild in a row leaves as many rows as it found (it makes everything again but the first one's
  marker and adds its own), while its newest id is one larger. So all four are compared, and
  `BackupServiceTest.aRebuildBetweenTwoRunsGivesASnapshotThoughItLeavesAsManyRows` pins the corner. The copy
  check (`Around`) holds the newest id to the same bounds as the counts.
- **How the newest snapshot's tally is known.** It is read from the snapshot file each time it is asked for:
  the file is opened read-only (`Db.readOnly`, as the check opens it) and asked the same four numbers, without
  `PRAGMA integrity_check`. The file passed that check before it got its name, and the four numbers cost two
  counts and a look at the end of an index, so nothing is stored beside the file or in the database, and a snapshot that was copied in
  by hand is read like any other. A newest snapshot or a database that cannot be read counts as a change: the
  run then takes a snapshot, which reports what is wrong in the usual way.
- **The newest snapshot is the newest by name** (minute, then sequence), as `status()` has it. A snapshot
  taken before an apply, a reparse or a rebuild holds the database before that change, so the next nightly run
  does take one; one taken after the last change (a manual one, or the one before a migration that then added
  no row and changed no version) makes the run unchanged.
- **The start rule (corrected in the lead's second pass: the oldest unsaved change, not the newest).**
  `unsavedSince()` is the time of the first `change_log` row whose id is larger than the newest id in the
  newest snapshot; the first row of the log when there is no snapshot or the newest cannot be read. It is
  empty when the log has no row beyond the snapshot's, and when there is neither a snapshot nor a transaction
  (the brief's "still not due"). The scheduler compares it with the last time the local clock read
  `backup.hour`, today's or yesterday's, so a night that was missed is made up even if something has changed
  since that hour. Once a database without transactions has a snapshot, a later change of any kind counts.
  `unsavedSince()` does not ask whether the tallies are equal: "no row beyond" says it, and the two are
  different rules. A migration that adds no row leaves nothing unsaved, and the nightly run still takes a
  snapshot because the schema version differs (`BackupServiceTest.aMigrationBetweenTwoRunsGivesASnapshot`).
- `LogCapture.warnings()` and `lines()` share one private method.
- **Retention** runs only after a nightly snapshot that was taken and whose export was written, as before.
- **The status on the screens (item 4, fourth point).** No screen, RPC method, golden or TUI view shows the
  backup status today: `BackupService.status()` is called only by tests, and `overdue()` was called only by the
  scheduler. So there was no wording and no condition to fix and no golden changed. `BackupStatus` now says in
  its documentation that the age of the newest snapshot is not a reason to warn and that `unsavedSince()` is;
  nothing was added to the protocol.

## Open questions
- **A backups line on a screen.** The brief expects one ("the accounts or home screen line") and no package
  has built it. When it is built, its warning should be `unsavedSince()` older than the
  last nightly hour, or `lastFailure`, never the snapshot's age. Which screen, and whether the scheduler's
  "last hour" moves into core for it, is the lead's to decide.
- **04 §4 says "its newest `change_log` id is larger than that snapshot's"** and nothing of the schema
  version or the counts. What is built is stricter (any of the four differing is a change). The sentence could
  say so; not edited here.
- **Numbers in log lines.** `System.Logger` formats a `long` or `int` parameter with the locale's grouping, so
  `change {0}` reads `change 1,234` from the thousandth change on, in every line that passes a number as it is
  (`RebuildService`, `LedgerService`, `IngestService`, `DecisionService`, `ConfigApplyService`,
  `ReparseService`, `Categorizer`, `CategoryService`, `ArchiveStore.scan`). It is also a dependence on locale.
  Not in this brief; a clean-up package could pass them as text, as `BackupService` does.

## Test time
Before (on `main`, `scripts/check` 2026-12-08): core 30.5 s, server 6.3 s. Slowest classes: core
`RebuildServiceTest` 5.2 s, `SamplesPipelineTest` 3.0 s, `TxnScreensTest` 3.0 s, `ReparseServiceTest` 2.4 s,
`CategoryScreensTest` 2.1 s, `RuleScreensTest` 2.0 s, `SamplesConfigTest` 1.8 s, `ProtocolGoldenTest` 1.5 s;
server `BackupSchedulerTest` 3.8 s, `CoreTest` 1.1 s, `CoreBackupTest` 0.7 s, `RpcServerTest` 0.5 s.

After (module runs, same machine): slowest classes: core `RebuildServiceTest` 5.1 s, `SamplesPipelineTest`
2.9 s, `TxnScreensTest` 2.9 s, `ReparseServiceTest` 2.4 s, `RuleScreensTest` 2.1 s, `CategoryScreensTest`
2.0 s; server `CoreTest` 1.2 s, `CoreBackupTest` 0.7 s, `BackupSchedulerTest` 0.7 s (was 3.8 s: the November
half of `theHourIsTheLocalClocksAcrossAChangeOfOffset` starts on 5 November, two days before the change),
`RpcServerTest` 0.5 s. Core has 1512 tests, server 106.

## Acceptance
Run on the code of the second pass before its commit, and again after it.
1. `scripts/check`: exit 0; pki 50, core 1512, server 106, tools 174, tui 205 tests, ok.
2. `scripts/dev/update-golden`: "golden files unchanged". `scripts/dev/update-snapshots`: "snapshots unchanged".
3. `scripts/e2e`: exit 0, 9 steps ok.
4. `git status --short` is empty; `~/Budget` does not exist, and nothing under `~/budget-data` or
   `~/budget-secrets` is newer than the start of the runs (file names and contents were not read).
