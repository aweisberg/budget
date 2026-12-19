# WP-21C: Reparse and rebuild

Branch: `wp/21c-reparse-rebuild`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`. Every test uses a temporary home outside the repo.

## Goal

Two different operations, both on demand only and both behind a confirmation (decided by the user, 2026-12-07):
- **Reparse**: a parser fix reaches old data by re-reading the archived files and appending whatever differs to the existing history.
- **Rebuild**: a new, empty database is filled by doing again everything that was ever done, one event at a time, in its original order and at its original time.

## Read

- `docs/design/02-ingest-ledger.md` §2, §4.1, §8 (the specification, including the two rebuild properties)
- `docs/design/04-storage.md` §3 (`change_log` kinds and details, the log tables), §4
- `docs/design/03-domain.md` §2 (the notes on the seed and the excluded top-up: a rebuild replays logged category inserts and must run neither first)
- `docs/plan/handoff/WP-08.md`, `WP-17.md`, `WP-17A.md`, `WP-18B.md`, `WP-19.md`, `WP-21A.md`, `WP-21B.md`
- `core/src/main/java/budget/core/app/` (every service that writes), `core/src/main/java/budget/core/store/ChangeLog.java`, `ChangeKind.java`, `server/src/main/java/budget/server/Core.java`

## State of the repo

Every write goes through a service and is logged in `change_log` with a kind and a JSON detail. Snapshots exist (`BackupService`; a snapshot is taken before `db.write` begins, never inside it; add `REPARSE` and `REBUILD` to `SnapshotReason`; retention never deletes them). An applied authored file is one `apply` row whose detail names the kept file (`applied/<sha256>.yaml`) followed by its parts, each with `"parent"` in its detail: read "What a rebuild needs to replay an `apply` row" in `docs/plan/handoff/WP-21B.md`; the parts are made again by replaying the apply and are not replayed one by one. Categories are never deleted. Each stored parse records the parser version it was made with. `import.reparse` and `import.rebuild` are named in 05 §9 and not implemented.

## Deliver

### 1. `ReparseService`

As 02 §8.1, step for step: snapshot (reason `reparse`); one `change_log` row of kind `reparse`; for every file not withdrawn, in `received_at` order, re-read the archived bytes, verify the sha256 (a mismatch stops the reparse with nothing written and names the file by its id), detect and parse with the current parser, compare with the stored parse; only a file whose records, checks or status differ gets a new parse beside the old one and a new state row; then recompute every account's ledger, append the differences as versions, recompute all classification; report transactions before and after, keys that disappeared, and decisions whose key no longer exists (orphans, kept). All in one database transaction. A reparse that changes nothing writes only its `change_log` row.

`preview()`: the same comparison with nothing written: how many files and transactions would change, and which registered formats are newer than the version some file was parsed with.

### 2. `RebuildService`

As 02 §8.2:
1. Snapshot (reason `rebuild`).
2. Create a new database file beside the old one and migrate it. No seed, no excluded top-up, no account sync beyond what the replay itself does.
3. Read the old database's `change_log` in `id` order and replay each event **through the same service method that handled it the first time**, with the clock set to the event's original time: `import` (the archived bytes, original name and channel through the whole pipeline, duplicates and failures included), `assign`, `withdraw`, `decision`, `category`, `rule`, `budget`, `account`, `apply`; `reparse` and earlier `rebuild` rows are skipped.
4. Write a final `change_log` row of kind `rebuild` naming the snapshot.
5. Compare and report as for reparse, then swap the new file in (atomic rename; the old file is already in `backups/`). The services of the running core must end up on the new database: say how (reopen `Db` behind the services, or require a restart, whichever is clean; if a restart, the core exits with a clear message and the run scripts and tests cope).

Whether each event's detail holds enough to replay it is the first thing to establish: go through every `ChangeKind` and every place that appends one, and list in the handoff note what each row holds and how it is replayed. Where a detail is not enough to redo the edit exactly (for example a rule move logged as before and after), add what is missing to the detail going forward and replay old rows by the best exact means available; where an old row cannot be replayed exactly, stop that part and report which kind and why. Do not guess. Ids matter: the faithful property below requires that replayed rows get the ids they had.

The two properties are tests:
- **Faithful**: with unchanged parsers, the rebuilt log tables equal the old ones row for row (ids, times, details), apart from skipped `reparse` and `rebuild` events and the final marker.
- **Same ledger**: after a rebuild, `txn_current` (and `txn_class`) equals what a reparse of the old database gives.

A rebuild that fails at any event leaves the old database in place, untouched, and removes the partial new file; the report names the event's id and kind.

### 3. Protocol and screens

- `import.reparse`: without `values` a confirmation form showing the preview (files and transactions that would change; "nothing would change" when so); with them, runs and answers the imports screen with the report as a message or a small report screen.
- `import.rebuild`: likewise, with a confirmation that says what a rebuild is and that the current database is kept as a snapshot.
- The imports screen says when a registered format is newer than the version some file was parsed with, and offers the reparse preview. Both actions are on the imports screen with destructive styling for rebuild.
- Golden files and client snapshots for the confirmations, the reports and the notice.

## Tests

- Reparse: nothing changed (only the marker row); a parser stand-in with a higher version that reads one record differently (test-only format registered in the test) changes exactly that file's parse and the affected transactions, appends versions, keeps the old parse and every old version, and leaves a decision on a vanished key as an orphan in the report; a sha256 mismatch writes nothing; withdrawn files are skipped; the preview equals what the run then does and writes nothing.
- Rebuild: the two properties on a history that holds, in order, imports of the committed samples (including a duplicate, an unrecognised file, a needs-account file then its assignment, and a withdrawal then a restore), seeded categories, added and edited categories, rules added, edited, moved, toggled and deleted, budgets set and ended, decisions of every kind including a multi-field one, an applied authored file, and an earlier reparse. Then the same history rebuilt twice gives equal databases.
- Rebuild failure: an archived file made unreadable in the test stops the rebuild, the old database is untouched and no partial file remains.
- The clock: every replayed row carries its original time; nothing reads the wall clock.
- After a rebuild the running services answer from the new database (or the restart path is exercised).
- Logs carry ids and counts only; the architecture test; `scripts/e2e` (add a reparse step if it is cheap).

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards, and nothing was written under `~/Budget`.

## Out of scope

A rebuild from the bare archive after the database is lost (02 §8.2 last paragraph): say what it would take on top of this package. The inbox. Scheduling either operation.

## Notes

- This package touches the log's contents. Adding a field to a `change_log` detail going forward is allowed; changing the schema, the meaning of an existing detail field or a transaction key is not: stop that part and report.
- There are no size targets: aim for clean design and implementation.
