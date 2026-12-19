# WP-21A: Snapshots and the nightly backup

Branch: `wp/21a-snapshots`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`. Every test uses a temporary home outside the repo.

## Goal

The database holds the only copy of the history (the log), so it is backed up: a snapshot every night, and before every migration, kept by a retention rule. Reparse, rebuild and the authored export come in the next two packages and build on this one.

## Read

- `docs/design/04-storage.md` §2 (migrations) and §4 (snapshots, retention, history)
- `docs/design/09-build-deploy.md` §2 (package rule), §4 (`core.yaml`: `backup: {hour, keep_daily, keep_monthly}`), §6 (the scheduler)
- `docs/plan/handoff/WP-06.md`, `WP-13.md`, `WP-17A.md` (its open question: `V002` runs without a snapshot)
- `core/src/main/java/budget/core/store/` (`Db`, `Migrator`), `server/src/main/java/budget/server/` (`Core`, `CoreConfig`, `Main`)

## State of the repo

`core.yaml`'s `backup` section is read and validated and nothing acts on it. `Core.start` opens the database and migrates it with no snapshot. `$BUDGET_HOME` holds `budget.sqlite3`, `archive/` and `core.yaml`; there is no `backups/` folder yet.

## Deliver

Only `budget.core.store` imports `java.sql`. `Clock` injected wherever time is read; file names use the clock's zone.

1. **Snapshot.** `BackupService.snapshot(reason)` (name of 09 §2) writes `backups/budget-<yyyymmdd-hhmm>.sqlite3` with `VACUUM INTO`, to a temporary name in the same folder first and renamed into place once it is verified: it opens read-only, passes `PRAGMA integrity_check`, and holds the same schema version and the same row counts in `change_log` and `txn` as the live database had. Mode 0600, folder 0700. Two snapshots in the same minute get distinct names without overwriting. A failed snapshot leaves no partial file and reports why. It returns what it wrote (path, size, time, reason). The reason (`nightly`, `migration`, `manual`, and later `reparse`, `rebuild`) is in the log line and, if it fits cleanly, in a small sidecar or the file name; choose and say.
2. **Retention.** After a successful nightly snapshot: keep the newest snapshot of each of the `keep_daily` most recent days that have one and the newest of each of the `keep_monthly` most recent months that have one; delete the others. Never delete the newest snapshot, never touch a file in `backups/` that is not a snapshot of this naming, and never delete anything when the snapshot just taken failed. `keep_daily: 0` and `keep_monthly: 0` together keep only the newest. Pure rule (given names and times, which to delete) with its own tests, apart from the code that deletes.
3. **Before a migration.** When the core starts on an existing database whose schema version is older than the build's, it takes a snapshot (reason `migration`) before migrating, and refuses to migrate if the snapshot fails. A new, empty database is migrated without one.
4. **Nightly.** A small scheduler in `server` runs the snapshot at `backup.hour` local time every day, on its own thread, stopped cleanly by `Core.close()` within the shutdown grace. If the core starts and the newest snapshot is more than 24 hours old (or there is none and the database has data), it takes one soon after start, so a Mac that was off at the hour still gets its backup. The scheduler takes a `Clock` and a way to wait that tests can drive without sleeping. A snapshot running at shutdown finishes or is cleanly abandoned (no partial file).
5. **Status for later screens.** A read-only view of the backups: newest snapshot (time, size, reason), how many are kept, and the last failure if any. No screen in this package; say where the integrity screen and a "back up now" action should take it from.
6. `scripts/dev/run-core` keeps working (its temporary home gets a `backups/` folder like any other).

## Tests

- Snapshot: of a database with data, opened and compared (row counts of every table equal); taken while another connection is writing (it is consistent: counts are those of one moment); same-minute names; a read-only or missing folder fails cleanly with no partial file; modes.
- Retention rule: the default 14 daily and 24 monthly over two years of nightly names plus extra same-day ones; boundaries of months and years; zero and zero; foreign files untouched; the newest always kept.
- Migration: a `V001` database with data starts under the current build: a snapshot of the old version exists, holds schema version 1 and the old rows, and the live database is migrated; a snapshot failure (unwritable `backups/`) stops the start with a clear message and leaves the database at the old version; a fresh home takes none.
- Scheduler, with a driven clock: fires at the hour; once a day; the catch-up at start; not twice for the same night after a restart; stops within the grace; a failure is logged and the next night still runs.
- Logs carry file names of snapshots, sizes and counts only.
- The architecture test still passes; `scripts/e2e` still passes.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards, and nothing was written under `~/Budget`.

## Out of scope

The authored YAML export and apply, reparse, rebuild, any screen or protocol method, the inbox folder, launchd.

## Notes

- If `VACUUM INTO` cannot run where asked (for example inside a transaction), say what SQLite requires and take the closest safe behaviour.
- There are no size targets: aim for clean design and implementation.
