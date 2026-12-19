# WP-21A handoff

Branch `wp/21a-snapshots`. Complete: every acceptance command passes.

## Done
- **Store.** `Snapshots.write(db, file)`: `VACUUM INTO` the file (absent or empty), then `check(file)` opens it
  read-only, runs `PRAGMA integrity_check` and tallies it (schema version, `change_log` rows, `txn` rows); the
  tally must match the live database's. `Db.readOnly(file)` opens a finished file with `mode=ro&immutable=1`.
  `Migrator.versionOf(db)`, `target()`, and `upTo(version)` (an older build's migrator, for upgrade tests).
  `SnapshotsTest`.

- **Names and retention (pure, `budget.core.app`).** `SnapshotName(minute, sequence, reason)` writes and reads
  the file name; `Retention(keepDaily, keepMonthly).expired(names)` says which to delete. `SnapshotNameTest`,
  `RetentionTest`.
- **`BackupService`** (`budget.core.app`): `snapshot(reason)` (temporary name, store's copy and check, fsync,
  rename, 0600 in a 0700 folder), `nightly()` (snapshot, then retention), `status()`, `overdue()`.
  `BackupServiceTest`.

- **Before a migration** (`Core.start`): a database at a schema version above 0 and below the build's is
  snapshotted (reason `migration`) before `Migrator.migrate`; a `BackupFailed` becomes a `StartupException`
  (exit 2) and the database is not touched. Version 0 (new) and the current version take none.
  `CoreBackupTest`.
- **Nightly** (`server`, `BackupScheduler`): thread `budget-backup`, started last in `Core.start`, stopped first
  in `Core.close`. `BackupSchedulerTest` drives it with `DrivenTime`, a clock that the thread's own waiting
  moves.

- Checked by hand with `scripts/dev/run-core --home <scratch folder>` (its `TMPDIR` set to a scratch folder
  too): import a sample, stop, start again; a minute later `backups/` (0700) holds one
  `budget-<minute>-nightly.sqlite3` (0600) and the log has its one line; SIGTERM stops it with status 0.

## Acceptance
- `scripts/check`: pki 50, core 1307, server 100, tools 174, tui 205, all ok (second pass).
- `scripts/dev/update-golden`: golden files unchanged. `scripts/dev/update-snapshots`: snapshots unchanged.
- `scripts/e2e`: 7 steps, ok.
- `git status --short` empty afterwards; `~/Budget` does not exist.

## Next
- Nothing.

## Decisions
- **What SQLite requires of `VACUUM INTO`** (tried with the driver in use): no transaction open on the
  connection ("cannot VACUUM from within a transaction") and no other statement in progress; the target absent
  or an empty file (an empty file keeps its mode, so the temporary file is 0600 from its first byte); it does
  not sync the file. The copy's journal mode is `delete`, not WAL, so opening it leaves no `-wal` or `-shm`
  beside it. A snapshot asked for inside `db.write` is refused with a message before anything is written:
  the caller takes it before the write begins (the migrator's and, later, reparse's and rebuild's order).
- **The tally check.** The `Db` lock is held from the count before the copy to the count after it, so in the
  core the two are equal and the copy must equal them. If another process wrote meanwhile they differ; both
  tables only grow, so the copy must then lie between them.
- The tally is counts only, and so are the messages of a failed check.
- **The reason is in the file name**, not a sidecar: `budget-<yyyymmdd-hhmm>-<reason>.sqlite3`, for example
  `budget-20261208-0300-nightly.sqlite3`. One file, written by one rename, readable in a folder listing, and
  the status can say the reason after a restart. Later snapshots of the same minute, whatever their reason, end
  `-<reason>-2.sqlite3`, `-3` and so on. 04 §4 writes the name without the reason: for the lead to update.
  Reasons now: `nightly`, `migration`, `manual` (`SnapshotReason`); `reparse` and `rebuild` are added by their
  packages.
- **A snapshot of this naming** is a regular file (not a folder or a link) whose name is exactly what
  `SnapshotName.fileName()` writes: a real date and minute, a known reason, no `-1` or leading zero in the
  sequence. Everything else in `backups/` is never listed, counted or deleted. So a file named for a reason
  this build does not know (one written by a later build) is left alone.
- **Time of a snapshot** is the minute in its name read in the clock's zone, for retention, for "more than 24
  hours old" and for the status. File times are not used, so restored or copied snapshots keep their place.
- **Temporary file**: `.snapshot-<random>.part` in `backups/`, created 0600 and empty, filled by `VACUUM INTO`,
  checked, fsynced, renamed (never over an existing file), folder fsynced (best effort). It is deleted in a
  `finally`. A kill in the middle leaves it; the next snapshot deletes every `.snapshot-*` file first.
- **Folder mode**: created 0700; one that exists has its group and other bits removed (owner bits are never
  added, so a folder made read-only stays so and the snapshot fails).
- **Retention runs only in `nightly()`**, after its snapshot succeeded. `snapshot(reason)` never deletes. A
  failure to delete is logged and does not fail the nightly run: the snapshot was taken.
- **Retention deletes only `nightly` snapshots** (lead's decision, second pass). `Retention.expired` drops every
  other reason before it applies the rule, so a migration or manual snapshot is never deleted by the core and
  does not stand for its day or month: the newest nightly of each of the last `keep_daily` days that have a
  nightly one, of each of the last `keep_monthly` months that have one, and the newest nightly of all are
  kept. `Retention.manages(name)` is the one place that says which reasons the rule decides about.
- **Failure**: `BackupFailed` (a `DomainException`, so a later "back up now" shows its message as is):
  `the snapshot in <folder> failed: <why>`. The service logs it once at WARNING and remembers it for the status.
- **Status**: `BackupStatus(newest, kept, nightly, lastFailure)`. `kept` counts every snapshot, `nightly` those
  that retention manages, so a screen can say "30 nightly, 2 others"; `newest` is the newest of any reason.
  `lastFailure` is the most recent attempt's failure since
  the core started (time, reason, message) and is cleared by the next success; it is not stored anywhere.
- **Overdue** ("has data"): the newest snapshot's minute is more than 24 hours before now, or there is none and
  `txn` has rows. A database with only the seeded categories and accounts is not worth a catch-up snapshot; it
  still gets the nightly one.
- **Scheduler.** The first run is the next time the local clock reads `backup.hour`, or one minute after start
  (`CATCH_UP_DELAY`) if `BackupService.overdue()` and that comes first. After each run, failed or not, the next
  is the next time the clock reads the hour. The thread waits at most a minute at a time and then reads the
  clock again, so a night the machine slept through is made up when it wakes, once. A catch-up snapshot is a
  `nightly` one: it also runs retention. A restart after the night's run does not repeat it (the newest
  snapshot is under 24 hours old and the hour has passed). On the day the clocks go forward an hour that does
  not exist runs at the next one that does; on the day they go back it runs once.
- **Waiting in tests.** `BackupScheduler.Pause` is `Thread::sleep` in production. `Core.start(home, pki, clock,
  pause)` is package-private for the wiring test.
- **Stop.** `BackupScheduler.stop()` asks and returns: it interrupts a wait, never a snapshot, so one in
  progress finishes (it is quick) and the thread ends after it. `Core.close` asks the scheduler first, stops the
  server, then waits for the thread for what is left of the one `GRACE` (measured on the injected clock), and
  closes the database; `Db.close` waits for the copy itself in any case. If the process is killed in the
  middle, what is left is the hidden `.snapshot-*.part`, which the next snapshot removes; no file of the
  snapshot naming is ever partial.
- **`backups/` is made by the first snapshot**, not at start: a home that has never had one (a new `run-core`
  home, for instance) has no folder until its first night or its first migration.
- `Migrator.upTo(version)` is public only so that tests outside `budget.core.store` can make a database of an
  older schema.

## For later packages
- **Integrity screen**: `BackupService.status()` gives `BackupStatus(newest, kept, nightly, lastFailure)`; `newest` is a
  `Snapshot(file, sizeBytes, takenAt, reason)`. **"Back up now"**: `BackupService.snapshot(SnapshotReason.MANUAL)`;
  it returns the `Snapshot` and throws `BackupFailed`, a `DomainException`, so the dispatcher answers with its
  message. `Core.start` builds the one `BackupService` before the dispatcher (the local `backups`): pass it to
  `UiMethods.registry` when a screen needs it. Do not build a second one: the service serialises snapshots.
- **Reparse, rebuild and apply**: add the reason to `SnapshotReason`, and call `snapshot(reason)` before
  `db.write` begins, never inside it (SQLite refuses; the service throws `IllegalStateException`). A snapshot
  of a new reason is never deleted by the core, like `migration` and `manual`: they accumulate until the user
  removes them by hand.
- **Authored export beside the nightly snapshot**: retention deletes only `.sqlite3` files of the snapshot
  naming. An export written beside a snapshot needs its own deletion when its snapshot expires.

## Open questions
- Answered in the second pass: the reason stays in the file name (the lead updates 04 §4), and retention
  deletes only nightly snapshots.
- **A catch-up shortly before the hour** is followed by the nightly run minutes later; retention then keeps
  the later of the two. Harmless, but it is two copies in a row.
- WP-13's question about `Core.GRACE` (30 s) against launchd's default `ExitTimeOut` (20 s) still stands.
  `Core.close` stays within the one grace with the backup thread included.

## A slip to know about
- Once, to compile, I ran `./mvnw -pl core,server -DskipTests install` instead of `test`: it replaced the
  `budget:core` and `budget:server` snapshot jars that were already in `~/.m2/repository/budget/` (from 7
  December) with this branch's. The scripts build with `-am` from the source tree and do not read those jars,
  so nothing running or scripted is affected; a plain `mvn -pl server` without `-am` in another checkout would
  pick them up until the next install.
