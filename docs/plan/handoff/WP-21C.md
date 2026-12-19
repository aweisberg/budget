# WP-21C handoff

Branch `wp/21c-reparse-rebuild`. Done, second pass included (see "Second pass"): every acceptance command passes.

## What every `change_log` row holds and how a rebuild replays it

Established by reading every place that appends (`IngestService`, `DecisionService`, `ConfigApplyService`, and
the store classes `Categories`, `Rules`, `Budgets`, `Accounts`) and the history of each (`git log -p`): no
detail has changed shape since it was first written, except that a decision that sets several fields names
`fields` where one names `field` (WP-18B).

Ids: every table's id is `INTEGER PRIMARY KEY` without `AUTOINCREMENT`, so a row gets the largest id plus one.
Log tables and `category` never lose a row and `rule` loses rows only by a logged delete, so the same events in
the same order give the same ids in every table. `change_log` itself is different: skipping `reparse` and
`rebuild` rows leaves gaps, so the replay gives each row the id (and the time) of the row it makes again.

| Kind | Written by | Row holds | Replayed as | Exact? |
| --- | --- | --- | --- | --- |
| `import` | `IngestService.ingest`, one row per attempt | `file_id`; `offered_name`, `channel`, `account_id` (as given, or null); `duplicate`, `resumed` or `restored` when so | `ingest(archived bytes of file_id, offered_name, channel, account_id)`. The bytes are those of the old `import_file` row's `archive_path`, checked against its sha256. The archive already holds the file, so `ArchiveStore.store` answers the sidecar's facts and `import_file` comes out as it was, `received_at` included | Yes. The three flags are outcomes: with changed parsers they may differ (a file that failed half way then and settles now turns the later `resumed` into `duplicate`) |
| `assign` | `IngestService.assign` | `file_id`; `account_id` | `assign(file_id, account_id)` | Yes |
| `withdraw` | `IngestService.withdraw` | `file_id`; `{}` | `withdraw(file_id)` | Yes |
| `decision` | `DecisionService.set` (every screen edit is one call of it) | `txn_key`, and `field` or `fields` in the order given, of `category`, `merchant`, `note`, `hidden_count`. The values are in the `txn_override` row whose `change_id` is this row | `set(txn_key, settings)`, one setting per named field with the value the old `txn_override` version holds | Yes. The replay's service (`DecisionService.replaying`) takes the decision whether or not the transaction is in the ledger, so one on a transaction the parsers of today no longer give is written again as an orphan; its hidden count is then written as logged. A row that names `splits` and is not a part of an apply has no service method (split forms are WP-25): the rebuild stops there |
| `category` | `CategoryService.add`, `update`, `setArchived`; `seedDefaults` (startup: the seed and the excluded top-up) | `before` (null for a new one) and `after`: `id`, `name`, `grp`, `kind`, `archived`, `sort_order` | `before` null: `add(spec of after)`. Only `archived` differs: `setArchived(id, after.archived)`. Otherwise `update(id, spec of after)` | Yes. A seeded category is logged exactly as an added one and is replayed by `add` (03 §2: replay the logged inserts, seed nothing). The only difference is that `add` recomputes the classification cache, which is not logged. A row in which both the spec and `archived` differ is written by nothing: the rebuild stops there |
| `rule` | `RuleService.add`, `update`, `move`, `setEnabled`, `delete` | `before` and `after` of the one rule: `id`, `position`, `enabled`, `conditions_json`, `category_id`, `merchant_name`, `note`, `created_at` | `before` null: `add(spec of after)`. `after` null: `delete(id)`. Else exactly one of spec, `position`, `enabled` differs: `update(id, spec)`, `move(id, after.position)`, `setEnabled(id, after.enabled)` | Yes. A move's arguments are the rule and its new position, both in `after`; the shift of the others follows from the state the replay has reached. `created_at` was read from the clock a moment before the row's own `at`, so the replay clock answers the logged `created_at` while a rule insert is the next row |
| `budget` | `BudgetService.setBudget`, `endBudget` | `before` and `after`: `category_id`, `start_month`, `amount_cents`, `rollover` | `after.amount_cents` null: `endBudget(category, month)`. Else `setBudget(category, month, amount, rollover)` | Yes. `after` null (a row removed) is written only as a part of an apply |
| `account` | `Accounts.sync` at startup (`Core`), one row per account row that changes | `before` (null for a new one) and `after`: `id`, `name`, `type`, `format_id`, `active`, `sort_order` | A run of `account` rows that one sync can have written (configured accounts in rising `sort_order`, then deactivations) is one event: `sync(configured)`, where the configured list is the active accounts, in `sort_order`, of the table with the run's `after` rows applied | Yes, checked: the rows the replayed sync writes must equal the old ones. `core.yaml` as it was is not kept, but a sync's result is the list |
| `apply` | `ConfigApplyService.apply`: one row, then a row per part with `"parent"` in its detail | `sha256`, `file` (`applied/<sha256>.yaml`), counts per section, `skipped`, `transactions_changed` | The bytes of `file`, checked against `sha256`, planned against the state the replay has reached and applied in one transaction (the part of `apply` after the snapshot and the keeping of the file). The parts are made again by it and are not replayed one by one. The file decides again exactly the transactions its logged `decision` parts name, in the ledger or not (`ConfigPlanner.Current.decidedThen`), so `skipped` and the parts come out as they were | Yes. The month a left-out budget ends from is the month of the row's `at` in the clock's zone, which the replay clock gives |
| `reparse`, `rebuild` | this package | see Decisions | skipped | |

A replayed row must be the row it makes again: same kind, same `file_id`, same detail. The exceptions are
outcomes that follow from the parsers: the three flags of an `import` row and `transactions_changed` of an
`apply` row. Anything else that differs, a service that refuses, or an event that writes fewer or more rows
than it did, stops the rebuild and names the event: nothing is guessed.

## Done
- This table.
- Store groundwork: `ChangeLog.replaying(clock, script)` (each row takes the id and time its `Script` names;
  `under` keeps the script), `ChangeLog.ofKind`, `Db.exclusively` and `Db.replaceWith` (close, rename over,
  reopen: the object the services hold stays), `Overrides.byChange`, `SnapshotReason.REPARSE` and `REBUILD`.
  Tests in `ChangeLogTest` and `DbTest`.

- `ReparseService` (`preview`, `reparse`, `newer`) with `ReparseServiceTest`; `LedgerComparison` (the report
  both operations share); `LedgerService.previewOf` (a reconcile asked about parses that are not stored);
  `ImportFiles.lastSettledBy` and `acceptedBefore`; `ArchiveStore.intact`. The test stand-in for a parser fix
  is `FixedCiti` (Citi one version on, reading one description as another).

- `RebuildService` (`preview`, `rebuild`) with `RebuildServiceTest`: `Replay` (the script of the new log and
  the clock of the new services), `ReplayEvent` (the rows one call wrote), `Replayer` (one event, through
  the service method that handled it), `Unreplayable`, `RebuildFailed`, `Services.over` (the services over
  one database, wired in one place), `AccountService.sync`, `ConfigApplyService.applyKept` (apply from after
  its snapshot), `AppliedFiles.intact`. Both properties pass on a history of 113 rows over the samples.

- Both rows keep their report in numbers (`"ledger": {before, after, disappeared, orphans}`), and
  `ReparseService.last()` and `RebuildService.last()` read the newest row back, for the imports screen.

- `Core` is wired through `Services.over` and builds a `ReparseService` and a `RebuildService`;
  `UiMethods` takes `Services`. `import.reparse` and `import.rebuild` (`ConfirmParams`: a form without
  `values`, the run with them, answering `reload` and a message), `ImportForms.reparse/rebuild/reparsed/
  rebuilt`, and on `ImportsScreen` the notice, the last report, `R` Reparse and `B` Rebuild (destructive).
  Golden cases over `ScreenCases.Upkeep` (five small fixtures), client snapshots including the screen under
  each done message, and `CoreTest.aReparseAndARebuildRunInTheCoreWhichGoesOnFromTheNewDatabase` (the
  core's own history: its synced accounts and seeded categories; it also checks the log lines).

- `scripts/e2e` has a step that reparses and then rebuilds the database of the running core (its accounts
  from `core.yaml`, the seed, eight imports, an applied file) and checks the screen, the snapshots and
  that the files are listed as before.

## Next
Nothing. Not done, by the brief: a rebuild from the bare archive (below), the inbox, scheduling.

## Decisions
- **Reparse reads a file as the pipeline would now, keeping two things from when it was settled.** Its
  account stays while that account reads the format the file is found to be; a `needs_account` file of the
  same format keeps waiting (assigning is the user's); otherwise the account is resolved as for a new import.
  Its cross-file checks run against the files that were accepted in its account when the pipeline last
  settled it (`import` or `assign` state), each as it reads now; one withdrawn since stands with its stored
  parse. Without this a file restored or assigned after later files, read again in `received_at` order, could
  give other check results with unchanged parsers, and "a reparse that changes nothing writes only its row"
  would not hold. Tested over all twelve samples with a late assignment and a restore.
- **"Differs"** is: the records, the checks, the status, the account or the format. The parser version alone
  is not: a file that reads the same under a newer parser gets nothing. So that such a file stops counting as
  behind, the `reparse` row holds the parser version of every registered format, and a file was "last read
  with" its state's version or that of a later reparse, whichever is higher (`ReparseService.newer`).
- **The `reparse` row**: `{snapshot, formats: {id: version}, files, files_changed, versions: {add, change,
  remove}, ledger: {before, after, disappeared, orphans}}`. The counts are known before the row is appended, because the plan is made first and the run is
  checked against it (as an import is against its preview).
- **A state row written by a reparse** has a full report (format, account, dates, rows, checks) and no
  `ledger` section: that section says what one import did, and what a reparse did is in its own report.
- **Orphans in the report** are the decisions on keys that this operation made disappear (in the ledger
  before, not after), not every decision whose transaction is gone: one left by an earlier withdrawal is not
  reported again by each reparse.
- **How a rebuild runs.** Snapshot first (outside any lock, as `BackupService` requires); then the live
  `Db` is held exclusively until the end; the snapshot must hold the same schema version and row counts as
  the live database, else the rebuild stops before it starts ("try again"); the replay reads the snapshot,
  opened read-only; the new file is `budget.sqlite3.rebuild` beside the old one (a stale one is removed
  first); each event runs through `Services.over(new database, ...)` with a log made by
  `ChangeLog.replaying` and the clock of `Replay`; the marker is written; the new file is closed and
  `Db.replaceWith` renames it over the old one and reopens the connection.
- **The running services end up on the new database by `Db.replaceWith`**, not by a restart: every service
  holds the `Db` object and nothing else of the database, so replacing the file under it is enough. No
  service keeps state derived from the database.
- **The clock of a replay** is the time of the row the event writes next (after its last row, that row's
  time), except that while the next row is a rule insert it is the rule's logged `created_at`: a rule is
  dated a moment before its row is appended. Read outside an event it throws, so nothing in a replay can
  read the time of day unnoticed. Its zone is the zone of the core's clock now; a log written under another
  zone would only matter for an applied file within hours of a month's end, and then the parts differ and
  the rebuild stops.
- **The `rebuild` row**: `{snapshot, events, skipped, ledger: {before, after, disappeared, orphans}}`, its id one more than the old log's last id (so no id
  ever means two things across a snapshot and its rebuild), its time the core's clock.
- **What may differ in a replayed row** is in `Replay`: the `duplicate`, `resumed` and `restored` flags of an
  `import` and `transactions_changed` of an `apply`. Everything else must be equal or the rebuild stops.
- **An import that failed half way** (its row and no state, not a duplicate) may fail half way again; if it
  settled then and throws now, the rebuild stops.
- **A rebuild stops rather than drop or bend an event**, with one exception the lead decided (second
  pass): a decision is made again whether or not its transaction is in the ledger, and is an orphan when it
  is not. With changed parsers the rebuild still stops at a withdrawal or an assignment of a file that is
  no longer in the state for it, and at a hidden count larger than the copies a transaction that is still
  there now has. The message names the change and its kind and says why (`RebuildFailed`).
- **What the screens show.** Running either answers `reload` with a message short enough for a status
  line; the whole report (files, versions, transactions before and after, how many left the ledger, how many
  decisions are kept without their transaction) is a text block on the imports screen, read from the newest
  `reparse` or `rebuild` row, so it is still there after the message is gone and after a restart. For that
  the rows hold the comparison in numbers. A reparse knows them before it appends its row (the plan gives
  the keys that leave) and checks afterwards that the ledger compares as planned. Which transactions left
  is not listed: their keys are in the `Report` the services return, and a removed transaction's screen
  exists, so a list is a screen away for a later package.
- **A sync writes no account twice**, so a run of `account` rows is split where an account comes again
  (found by the screens fixture, which syncs twice in a row: an account added and then left out).
- A reparse always takes its snapshot and writes its row, also when the preview says nothing would change
  (02 §8.1 steps 1 and 2).

## Open questions
- **How long a rebuild may take.** The database is held for the whole rebuild, so every other request
  waits. The terminal client gives a call 30 seconds (`rpc.py`); a rebuild that takes longer still finishes
  in the core, the client says there was no answer, and the imports screen shows "Last rebuild" on the next
  refresh. Not syncing the new file did not shorten it (see "Second pass"): the time is the services' own
  work. If real histories come near 30 seconds, the client could wait longer for this one call.
- **The zone of a replay** is the zone of the core's clock at the rebuild, not the zone each row was written
  in, which the log does not hold. It matters only for an applied file that left a budget out within hours
  of a month's end; the part then differs and the rebuild stops there rather than write another month.
- **Rows no service writes.** A `decision` row that names `splits` outside an applied file, a `category`
  row that changes the spec and `archived` at once, a `budget` row with `after` null outside an applied
  file, and an applied file whose parts do not come out as they were (one applied by a build that planned
  differently) all stop the rebuild at that change. None is written by any committed build's services.
- **Keys.** `R` Reparse and `B` Rebuild on the imports screen: capitals, as Accounts, Export and Apply are
  on the home screen. `r` is the client's refresh, so `R` only ever opens the preview.

## Second pass (lead review)

1. **Decisions on transactions the parsers no longer give are replayed** (lead decision). The rebuild's
   services come from `Services.replaying`, which differs from `Services.over` in one object:
   `DecisionService.replaying`, whose one check of "is in the ledger" passes for a transaction that is not
   there (a pending one is still refused, a hidden count is checked only against a transaction that is
   there). `set` and `replace` are the same code for both; the screens' service refuses as before. For an
   applied file, `ConfigApplyService.applyKept` hands the planner the keys the logged `decision` parts of
   that apply name; in a replay those, and only those, take the file's decision. Tested for a screen
   decision (with a hidden count) and for one an applied file made: twins of one history, one reparsed and
   one rebuilt with the fixed parser, end with the same ledger, the same classification and the same one
   orphan; the rebuilt one has every `txn_override` row and `decision` row as it was, and its `rebuild` row
   counts the orphan. The large history's applied file now also lists a decision on a key that is nowhere,
   so the faithful property covers a passed-over decision. A withdrawal of a file that now fails stops the
   rebuild (tested).
2. **Empty parses.** No schema change. An accepted file that had records and reads as none makes `preview`
   and `reparse` refuse with a `DomainException` naming the file ("... a reparse cannot store an empty
   parse yet. Nothing was reparsed."). A file that is not accepted and gives no records keeps its stored
   parse and does not count as differing in its records, so it gets one new state when its status or
   checks change and nothing on later reparses. Both tested with stand-ins (`FixedCiti.emptying`,
   `FixedCiti.failing`). What stays open is the schema question itself: a parse has no id of its own, so
   "this file now has no records" cannot be stored.
3. **Speed.** The new database is opened with `Db.unsynced` (`PRAGMA synchronous = OFF`); `replaceWith`
   syncs the whole file before the rename, as before. The 113-row history rebuilds in 1.44 s before and
   1.42 s after, measured three times each on this machine: syncing was not where the time went. Of the
   rebuild, 0.03 s is the snapshot and 0.01 s the swap; the replay spends about 0.69 s in the `rule` events
   (each recomputes every classification, as it did the first time), 0.47 s in imports, and under 0.1 s in
   each other kind. Making it faster means doing less than the services did the first time (for example
   one recompute at the end), which would no longer be "the same service method": the lead's call.
   `ReparseService.newer` reads each `reparse` row's detail once.
4. **Tests.**
   - One parser-fix stand-in: `FixedCiti.registry(reads, as)` in test support, used by `ReparseServiceTest`,
     `RebuildServiceTest` and `ScreensFixture.FIXED`; `FixedCiti.emptying` and `failing` for item 2.
   - `Pipeline` is wired by `Services.over`. The one test that needs another ledger service
     (`IngestServiceTest.aFailingReconcile...`) asks for `p.ingest(ledger)`.
   - `RebuildServiceTest` builds its large history once for the class and rebuilds a copy of it once; the
     faithful and the clock tests only read what that gave. The tests that write work on their own copy
     (`Pipeline.onCopyOf`): one of the rebuilt home (a second rebuild, then the services), one of the
     history (the unreadable file, now the first file, so it stops early).
   - **Sample imports.** No helper in test support imports the samples. `SamplesClassifyTest`,
     `SamplesConfigTest` and `SamplesBudgetTest` each have the same loop over the first two cuts of the
     four formats; `ReparseServiceTest.theSamplesReadAgainWithTheSameParsersChangeNothing` has its own
     over all twelve files, into two accounts with one left waiting. Not refactored here, as told.
   - Surefire time before and after this pass: `RebuildServiceTest` 9.72 s, now 5.33 s (two more tests);
     `ReparseServiceTest` 2.38 s, now 2.41 s (two more tests; 1.6 s of it is the one test over all twelve
     samples, which is their import); `ProtocolGoldenTest` 1.43 s, now 1.44 s (not touched).

## What a rebuild from the bare archive would take (out of scope)

After the database is lost there is no log, so there is nothing to replay; what is left is the archive (each
file with its sidecar: sha256, size, offered name, channel, `received_at`) and, if one was exported, an
authored file. On top of this package it needs:
- `core.yaml` for the accounts: one `AccountService.sync`, as at any start.
- Each sidecar, in `received_at` order (`ArchiveStore.scan`), through `IngestService.ingest` with the clock
  at its `received_at`: the same call the replay of an `import` row makes. The account a file was given by
  hand is not in the sidecar, so a file of a format that two accounts read comes out `needs_account` and
  must be assigned again; adding `account_id` to the sidecar going forward would close that.
- The newest authored export through `ConfigApplyService.apply`, which brings back categories, rules,
  budgets and decisions as they stood, not their history. Without an export, the seed and nothing more.
- Lost for good: withdrawals (every archived file comes back accepted), the order and times of edits, and
  the log before the loss. 04 §4 says so: the snapshots are what preserve the history.
