# WP-21D: Behaviour fixes from the full review

Branch: `wp/21d-review-fixes`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`. Every test uses a temporary home outside the repo.

## Goal

The lead read all of `main` on 2026-12-08 (`docs/plan/review-2026-12-08.md`). Four things came out of it that change what the core does. Fix them, each with its tests, each as its own commit. Nothing else in this package: the clean-ups have their own.

## Read

- `CLAUDE.md` (the test rule is new: DRY and fast)
- `docs/plan/review-2026-12-08.md`: findings ST1, ST3, R1, RB1, RT7, VW1, AP6
- `docs/design/06-security.md` §5 (the last point is new), `docs/design/04-storage.md` §1 and §4 ("Only when something changed" is new), `docs/design/05-protocol.md` (errors)
- `docs/plan/handoff/WP-21A.md` (snapshots and the nightly run), `WP-13.md` (what the server logs)
- `core/src/main/java/budget/core/store/ArchiveStore.java`, `AppliedFiles.java`, `Db.java`, `Snapshots.java`; `core/src/main/java/budget/core/app/BackupService.java`, `RebuildService.java`; `core/src/main/java/budget/core/rpc/JsonRpcDispatcher.java`; `core/src/main/java/budget/core/view/screens/TransactionsScreen.java`; `server/src/main/java/budget/server/Core.java`, `ConfigLoader.java`, `BackupScheduler.java`, `RpcServer.java`

## Deliver

### 1. The home is the owner's alone (ST1, ST3)

Today archived originals and their sidecars are written `r--r--r--`, the folders under `archive/` and the database take whatever the umask gives, while `backups/` and `applied/` are owner-only. On a Mac with a second account the bank exports and the database can be read by it.

The rule (06 §5): the home folder, `archive/` and every folder under it, `backups/`, `applied/` and `logs/` are 0700; archived originals and sidecars 0400; applied files 0400; the database with its `-wal` and `-shm`, snapshots and exports 0600. Nothing depends on the process umask.

- **One place makes owner-only things.** `BackupService` and `AppliedFiles` each declare the same owner-only folder and file attributes and the same "make the folder, or tighten the one that is there" code, and `ArchiveStore.writeReadOnly` and `AppliedFiles.keep` are the same "temporary file, write, force, set mode, move into place" sequence (`AppliedFiles` does not sync the directory afterwards; `ArchiveStore` does). Put this in one class in `budget.core.store` and use it from all three, so the modes above are stated once. Sync the directory after the move in every case.
- **The database file.** SQLite gives `-wal` and `-shm` the mode of the main file, so the main file must be 0600 before the first write: create it owner-only when `Db` opens a file that is not there, and tighten one that is. The rebuilt file of `RebuildService` and the file `replaceWith` puts in place end up 0600 too. Snapshot files are already 0600: keep that.
- **At start** the core tightens what it finds looser: the home, `archive/` and its folders and files, the database files, `backups/`, `applied/` and their files, `logs/` if it is there. It never loosens, never follows a symbolic link, and leaves `core.yaml`, `inbox/` and anything it does not own as they are (the home's 0700 covers them). A home it cannot tighten is a start failure with a one-line message that names the folder, not the files in it. Log one line with counts: how many folders and files were tightened; nothing when none were.
- The development run (`scripts/dev/run-core`) and every test home get the same treatment simply by using the same code.
- Tests: a home made with a permissive umask-like state (create the folders and files 0755/0644 by hand in a temporary folder, then start) ends with the modes above; a fresh import, apply, snapshot and rebuild each leave their files with the modes above (assert on the files themselves, the database's `-wal` included while it exists); a symbolic link inside `archive/` is not followed and not changed. Update the tests that assert `r--r--r--` today.

### 2. An unexpected failure leaves a trace (R1, RB1, RT7)

`JsonRpcDispatcher.handle` answers an unexpected `RuntimeException` from a method with "Internal error" and logs nothing; `RpcServer` logs only when the dispatcher itself throws, which it then never does. `RebuildService` logs only the class name of what stopped it. A bug therefore leaves nothing to debug from.

- **What may be logged.** Exception messages can carry cell text (`NumberFormatException: For input string: "12.50"`, `DateTimeParseException: Text '…'`), and log lines carry no descriptions and no amounts (06 §5). So an unexpected failure is logged as: where it happened (the RPC method name, or the change id and kind of a rebuild event), then for the throwable and each cause its class name and its stack frames, and **no message text**. One helper in core renders that; it is the only way a throwable reaches a log line in core and server.
- The dispatcher logs at WARNING every failure it answers with "Internal error". A `DomainException` and the other refusals that are answered with their own message are not failures and are not logged this way.
- `RebuildService`: a replay event or a step that fails with something other than a `DomainException` or `Unreplayable` is logged the same way, with the change id and kind.
- Go through every `LOG.log(..., throwable)` and every `e.getMessage()` that reaches a log line in `core` and `server` (`BackupScheduler` logs `"the nightly backup failed", e` today; `BackupService.why`, `ConfigApplyService.keep` log an `IOException`'s message, which holds a path). Paths under the home and our own fixed messages may stay; anything that can hold what a file or a row says goes through the helper. List in the handoff note each place and what you decided.
- Tests: a method that throws an `IllegalStateException` whose message holds a made-up amount is answered with "Internal error", and the captured log has the method name, the class name and a frame of the test's own method, and not the amount. The same for a rebuild that fails in a replay. `core` has no shared log capture yet: `BackupServiceTest` and `ConfigApplyServiceTest` each declare a `java.util.logging.Handler`; make one test-support capture and use it in those two and in the new tests (the server module has its own `LogCapture`; leave it).

### 3. The total of a capped list (VW1)

`TransactionsScreen.build` shows at most `CAP` (1000) rows. Over the cap its Total rows sum only the rows shown while the status line counts all that were found, so the total is silently short. The totals are over everything found; the rows are the ones shown; the status line keeps saying how many are shown of how many. Test it with a small cap passed in for the test (do not import a thousand rows), for each kind of total row the screen has (spending, income, transfers, excluded), against the same sums asked of `BudgetService` or computed from the list in the test.

### 4. A nightly snapshot only when something changed (AP6; user decision, 2026-12-08)

"Nightly only makes sense when something has actually changed … don't create a ton of identical snapshots."

- `BackupService.nightly()` takes a snapshot only if the database differs from the newest snapshot of **any** reason: compare what `Snapshots` already tallies (schema version, rows in `change_log`, rows in `txn`) of the live database with the same of the newest snapshot file. `change_log` is append-only and every write appends to it, and a migration changes the schema version, so equal tallies mean an unchanged database. Decide how the newest snapshot's tally is known without running the whole integrity check again each night, and say how in the handoff note.
- A run that finds nothing changed writes no export, deletes nothing, logs one INFO line that says so, and is not a failure. The return type says which it was (a snapshot or "unchanged"), not null.
- **At start** (`BackupScheduler`): a run is due a minute after start only when there are changes that no snapshot holds **and** the newest of them was made before the last nightly hour, so that hour passed without the core running or the run failed. A change made since the last hour waits for the next one. A database with no transactions and no snapshot is still not due.
- The backups status the screens show (`BackupService.status`, the accounts or home screen line) must not read as a warning when the newest snapshot is old only because nothing has changed since. Look at how it is worded today and fix the wording and the condition; update the goldens.
- Retention is unchanged: it still looks only at nightly snapshots, and runs after a nightly snapshot that was taken.
- Tests: two nightly runs with nothing between give one snapshot and one export; a change of any kind between them (an import, a decision, a rule edit) gives two; a manual, apply, reparse or rebuild snapshot taken after the last change makes the next nightly run unchanged; a migration between runs gives a snapshot; the start rule for each of its cases, with a driven clock and no real waiting. `BackupSchedulerTest` is 4.1 s of the server's 6.4 s because one test steps a minute at a time from March to November: while you are in it, start that test's second half a few days before the November change (finding V2) and report the class's time before and after.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards, and nothing was written under `~/Budget`, `~/budget-data` or `~/budget-secrets`.

## Out of scope

Everything else in the review file. `logs/` is created by the service install (WP-22), which will make it 0700; here only tighten it if it exists. The inbox.

## Notes

- This package touches security. If the design is silent or wrong on something that affects who can read a file, the schema or the protocol, write the question in the handoff note and stop that part.
- No schema change is expected. If the snapshot comparison seems to need one, stop that part and report.
- No size targets: aim for clean design and implementation. Report the slowest test classes of `core` and `server` in the handoff note, before and after.
