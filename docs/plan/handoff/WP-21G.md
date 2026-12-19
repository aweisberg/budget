# WP-21G handoff

Branch `wp/21g-store-app-cleanup`, from `main` at e358ee9.

## Done
- **The recording before** (for item 4; nothing in the repo). On `main`'s code, every `change_log` row of the
  large history of `RebuildServiceTest`, before its rebuild and after it: id, time, kind, file and
  `detail_json` as stored. 224 rows (the 112 of the history and the 112 of the rebuilt log), holding every
  kind: 14 `account`, 29 `category`, 14 `import` (plain, with an account, `duplicate`, `restored`), 1 `assign`,
  1 `withdraw`, 28 `rule`, 10 `budget`, 13 `decision` (`field` and `fields`), 1 `apply` with its 15 parts
  (`parent`), 1 `reparse`, 1 `rebuild`. Written by a test method added to `RebuildServiceTest` for the run
  and taken out again; the recording and the script that adds the method are in the session's scratch
  folder and are not committed.

- **How each item is checked**: the `core` tests, and the recording taken again and compared byte for byte
  with the one before (a second run on `main` gave the same 224 rows, so it is repeatable).
- **Item 1 (ST2)**: `ChangeLog.appendEdit(sql, kind, before, after)` writes the `before`/`after` detail of a
  row edited in place. `Accounts`, `Categories`, `Rules` and `Budgets` call it and have no `JsonMapper`; each
  keeps `row(...)`, which is its table's columns. Recording equal.
- **Item 2 (ST4, AP4)**: `budget.core.store.Stores`, a record of the table readers and writers over one
  change log (`Stores.over(changes)`): the log, `Accounts`, `Categories`, `Rules`, `Budgets`, `ImportFiles`,
  `RawRecords`, `Txns`, `TxnSources`, `Overrides`, `TxnClasses`, `Allocations`, `Snapshots`. `Core` builds one
  and every service takes it where it took the `ChangeLog` (or nothing) and built its own; no service, and
  nothing else in main code, says `new` of a store class. `Budgets` is given its `Categories`.
  - A rebuild makes a second set over the log it replays (`Stores.over(ChangeLog.replaying(...))`), and reads
    the old database with the first.
  - `ConfigApplier` is given `stores.under(changeId)`: the same stores, logging each row as a part of the
    apply. It is one line in `ConfigApplyService.write`.
  - `LedgerComparison`'s static readers take the stores as an argument (`keys(stores, sql)`).
  - Not in it: `ArchiveStore` and `AppliedFiles`. They are folders under the home, not tables, and take the
    home (and the archive a clock); they are built where they were.
  - Tests: `Pipeline` and `ScreensFixture` build one `Stores` as `Core` does; `BackupServiceTest` and
    `BackupSchedulerTest` got one helper each for the backup service they build several times. The real-data
    support in `tools` (`RealHome`) is wired the same way; it compiles, and `scripts/check-real` is the lead's.
  Recording equal; `core` and `server` tests pass.
- **Item 3 (AP2, RB4)**:
  - `budget.core.store.Json`: the one mapper of the store and the app, private to the class, behind
    `write`, `bytes`, `read`, `tree` and `texts`. The fourteen private `JsonMapper`s of `store` and `app` are
    gone (the three `TypeReference`s with them). Not touched: `classify.ConditionsJson` (a pure package cannot
    import `store`), the protocol's mapper in `view` and the server's.
  - `TxnVersion.attrs()` is the one place that reads a transaction's attributes; `LedgerService`,
    `Categorizer` and `BrowseService` call it.
  - `budget.core.model.Words.word(constant)`: an enum's name in lower case under `Locale.ROOT`. It replaces
    the private `word` of `BrowseService`, `ConfigYaml`, `Replay`, `CategoryForms`, `Labels` and `Condition`
    (`tag`), and the spelled-out `name().toLowerCase(Locale.ROOT)` in `IngestService`, `SnapshotReason`,
    `store.Text`, `Check`, `Reconciler`, `TransactionsScreen` and the server's `ConfigLoader`. `UiResult` and
    `ListBlock` lower-cased with the default locale in the messages of two programming errors; they use it
    too. `model` is the one package all of them may import.
  - `Reconciler` is among them: the word in a transaction key is the status's name in lower case under
    `Locale.ROOT` before and after, so no key changes; `scripts/check-real` will say so.
  Recording equal; `core` and `server` tests pass.
- **Item 4 (RB3)**: `budget.core.store.ChangeDetail`, a sealed interface with one record for each kind of
  row; `ChangeKind` names the record its rows hold. A record is the JSON: its components in order, snake
  case, a null written as null unless the component is marked as left out (the three outcomes of an import,
  `field` and `fields` of a decision).
  - Written: `ChangeLog.append(sql, detail)` and `append(sql, fileId, detail)`; the kind follows from the
    detail. Every writer in main code uses them: `IngestService`, `DecisionService`, the four table stores,
    `ConfigApplyService`, `ReparseService`, `RebuildService`. `appendEdit` of item 1 is gone again: the four
    stores call `append(sql, XEdit.of(before, after))`, and the row of each table is defined in its record.
  - Read: `ChangeEntry.detail()`, and `parent()` for the part of a larger change. `Replayer` switches over
    the sealed type; `Replay`, `ReplayEvent`, `LedgerComparison`, `RebuildService.last` and
    `ReparseService.done/newer` read records. No name of the format is spelled outside `ChangeDetail` and
    `ChangeEntry` (`parent`).
  - Every kind is typed; none had to be left.
  - The raw `append(sql, kind, fileId, json)` stays public: the typed ones write through it, a replay's
    `Script` is asked in that form, and the tests of nine classes write rows with it that no service writes.
  - Proof: the recording of the large history (224 rows, every kind, before and after its rebuild) is byte
    for byte the one taken on `main`. Committed: `ChangeDetailTest` pins the JSON of every kind and form,
    written and read back, alone and as a part, and reads rows of earlier builds (an `apply` without `file`,
    a `reparse` and a `rebuild` without counts); `RebuildServiceTest` has one new test that every row of its
    history, read and written again, is the stored text. The faithful-rebuild test is unchanged.
- **Item 5 (RB2)**: `Db.unsynced` and the `synchronous` parameter are gone; `Db` is as it was before them
  (one list of three pragmas) and a rebuild fills `new Db(fresh)`. `DbTest` lost the two assertions that came
  with `unsynced` (the new file's `synchronous = 0`, and that it is 2 again once in place) and its test fills
  the replacement with `new Db(fresh)`; the test count is unchanged.
- **Item 6 (CP1)**: the refusal is `DecisionService.Setting.HiddenCount.refusal(copies)`; `DecisionService`
  and `ConfigPlanner` call it.
- **Item 7 (AP1)**: the four characters `ConfigYaml.quoted` compares against are constants written as
  escapes: `LINE_SEPARATOR`, `PARAGRAPH_SEPARATOR`, `BYTE_ORDER_MARK`, `FIRST_NONCHARACTER`. No other
  invisible character is typed in the main code of `store` and `app`. One is in `csv.CsvWriter` (a byte
  order mark inside a string, line 77), which is outside this package and left as it is.
- **Item 8 (IN2): left as it is**, by the brief's own condition. The three loads in
  `IngestService.parseAndAccept` are not the same thing three times:
  - The third is inside `LedgerService.reconcile`, after the file's `accepted` state is written, and reads
    what the database now says is accepted. That it is read again is what gives the check after it
    ("the ledger of … changed differently from its preview") something to check: handed the list the preview
    was made from, a reconcile can only agree with it. `reconcile` would also need a second form that trusts
    a list from its caller, beside the one `withdraw` and a reparse call, and the test that makes a
    reconcile fail overrides the form that reads.
  - The first two (the cross-check, then the preview with this file added) could share one load. It takes a
    second `LedgerService.preview` that is given the loaded files, with the present one kept for
    `NothingIsLostTest` alone, and in `parseAndAccept` a list that stands empty when the parser's own checks
    have already failed, since nothing is loaded then. Three loads would become two and the method longer
    and harder to follow, so I did not.
- **Item 9 (LG1)**: `budget.core.model.LogParams.plain(params...)` gives the parameters of a log line as
  text, and every log line of `core` and `server` that has parameters passes them through it: 28 lines, of
  which 11 passed a bare number (`change {0}`, `file {0}`, the counts of a reconcile, a recompute, a reparse
  and a rebuild, `scanned {0} archived files`, `default categories added`). The `Integer.toString`,
  `Long.toString` and `String.valueOf` that some lines had are gone, and the server's `rpc cn=… status=…`
  line, which was a `String.format` under `Locale.ROOT`, is written the same way; its text is the same.
  - The rule is "parameters always through `plain`", also where they are all text today, so that a number
    added to a line later is not forgotten.
  - Lines that log a failure with its throwable have no parameters: their message is put together with `+`,
    which writes a number plainly. They are as they were, in full.
  - Test: `IngestServiceTest.aNumberInALogLineIsWrittenWithoutGroupingWhereTheLocaleGroups` imports an
    invented file of 1200 rows with the default locale set to one that groups (and put back), and reads the
    routine lines of `IngestService`, `LedgerService` and `Categorizer`: `1200 records`, `1200 add`,
    `classified 1200 transactions`. With `plain` made to do nothing it fails on `1,200`.

## Next
Nothing: all nine items are done or, for item 8, left with the reason. `scripts/check-real` is the lead's.

## Tests
- `core` had 1687 tests and has 1693: four in `ChangeDetailTest` and one in `RebuildServiceTest` (item 4), one
  in `IngestServiceTest` (item 9). No test was removed and no assertion changed but the two of item 5. The
  other modules are as they were: pki 50, server 107, tools 174, tui 232.
- Slowest classes of `core` in a full run: `RebuildServiceTest` 6.3 s, `SamplesPipelineTest` 2.8 s,
  `ReparseServiceTest` 2.4 s, `ProtocolGoldenTest` 1.9 s, `SamplesPatternsTest` 1.7 s. Of `server`: `CoreTest`
  1.1 s, `CoreBackupTest` 0.7 s, `BackupSchedulerTest` 0.7 s.
- `RebuildServiceTest` run alone, twice each: 7.8 and 7.9 s before items 4 and 5, 7.9 and 8.0 s after. The
  typed details and the synced rebuild cost nothing that shows; the new tests take 0.1 s between them.

## Decisions
- **Item 4, what a replay accepts.** `Replay` compared the old and the new row as JSON trees without the
  parsers' outcomes. It now compares the records, and also requires that the old row says only what its kind
  holds (`ChangeEntry.saysOnlyItsDetail`: read and written again it is the same tree) and has the same
  parent. That keeps the refusal of a row with a name no service writes, or without one it writes, with the
  same message. For rows no build has written, three things differ, all still a stopped rebuild:
  - a value of the wrong JSON type (text where a row is expected) fails in Jackson when read, so it is
    logged as an unexpected failure with its trace and not refused in words;
  - a decision row naming a field that does not exist fails the same way (`splits` alone is still refused
    in words);
  - an `account` row without `after` is a `NullPointerException` when the events are grouped.
- **Item 4, text as stored.** The records hold enums, months and flags as the tables do (`"expense"`,
  `"2026-03"`, 0 or 1) and convert in one place each (`Row.category()`, `rule()`, `budget()`, `account()`,
  `Import.offeredBy()`, `Decision.set()`), because the shared mapper writes an enum by its name in capitals
  wherever else one is written (`report_json`) and must stay plain.

## Open questions
None about the schema, the protocol or a key. Three things seen on the way and left alone, being outside the
nine items:
- `csv.CsvWriter` line 77 has a byte order mark typed inside a string, the same thing item 7 fixed in
  `ConfigYaml`.
- `ingest.Excerpt` numbers the lines of an excerpt with `"%Nd".formatted(n)`, which uses the default locale:
  it does not group, but under a locale with its own digits (`ar-SA-u-nu-arab`) the numbers come out in
  those digits, in the failure log and on the file screen. `Integer.toString` padded by hand would not.
- `ConfigPlanner` imports `ConfigDocument.RuleEntry` and does not use it (it did on `main`).
