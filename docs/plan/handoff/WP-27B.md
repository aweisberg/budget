# WP-27B handoff: rebuild goes

Branch `wp/27b-rebuild-goes`, from `main` at 6f5d9f6.

## Before anything changed

- `scripts/check core` on `main`, three runs: 1696 tests; the sum of the classes' surefire times is 32.5 s,
  32.4 s and 32.5 s.
- Slowest classes, mean of the three: `RebuildServiceTest` 6.3 s, `SamplesPipelineTest` 2.8 s,
  `ReparseServiceTest` 2.2 s, `ProtocolGoldenTest` 1.9 s, `SamplesPatternsTest` 1.7 s.

## Done

### Items 1 to 3: the rebuild goes, with what only its replay used; old rows and files stay readable

Item 1, gone: `RebuildService`, `Replay`, `Replayer`, `ReplayEvent`, `RebuildFailed`, `Unreplayable`; the
method `import.rebuild`, its form and what it says when done (`ImportForms.rebuild`, `.rebuilt`); the action
`Rebuild` and its key `B` on the imports screen, and the screen's `Last rebuild` lines; the wiring in `Core`
and `UiMethods`; the rebuild half of the e2e step, now `files_are_reparsed`.

Item 2, each thing the brief names:

- `ChangeLog.Script`, `ChangeLog.replaying`, the script branch of `append`: gone. A log has a clock and, for
  parts, a parent.
- `DecisionService.replaying` and its flag, `Services.replaying`: gone. `decidable` gives the transaction
  again, not an `Optional`, and a hidden count is always checked against the copies. `Services.over` is the
  one way to wire the services; the record stays, since `Core` and the tests wire through it.
- `ConfigApplyService.applyKept` and `decidedThen`: gone, through `ConfigPlanner.Current` (its
  `takesDecision` is the condition it was: the transaction is there and posted).
- `ChangeEntry.saysOnlyItsDetail`: gone.
- The readers `CategoryEdit.Row.category()`, `RuleEdit.Row.rule()`, `BudgetEdit.Row.budget()`,
  `AccountEdit.Row.account()`, `Import.offeredBy()`, `Decision.set()`: gone. Nothing but the replay and one
  test of the readers themselves called them.
- `Db.replaceWith`: gone, and with it `Db.exclusively`, `Db.file()`, and the reopening: the connection is
  opened once in the constructor and the fields are final again.
- `LedgerComparison`: `counts()` is gone; reparse uses the rest.
- `Stores.snapshots`: kept, unchanged. `BackupService` reads through it.

Left without a user by the above, and gone too: `Overrides.byChange`, `AppliedFiles.intact`,
`AccountService.all`, the word for a `rebuild` row in `Labels.change` (no file state or transaction version
was ever written under such a row, so no screen showed it).

Kept though no main code calls them, because tests of something kept read through them:
`ChangeEntry.parent()` (how `ChangeDetailTest` and the moved test below say that a part names its parent),
`ChangeLog.all` (how the tests of every service read what it logged), `ChangeLog.parts` (the tests of apply;
it had no main caller before this package either).

Item 3, kept with one line each that nothing writes it any more: `ChangeKind.REBUILD` and its record
`ChangeDetail.Rebuild`, `SnapshotReason.REBUILD`. `ChangeDetailTest` still reads a `rebuild` row of each form.

Tests that went, being of what went:

- `RebuildServiceTest`, all 12: `everythingTheHistoryAndTheRebuildLeftInTheHomeIsItsOwnersAlone`,
  `aRebuildIsFaithfulAndGivesTheSameLedger`, `everyRowOfTheHistoryIsWhatItsKindHoldsWrittenAgain` (moved, see
  below), `everyReplayedRowCarriesItsOriginalTimeAndNothingReadsTheTimeOfDay`,
  `theServicesGoOnFromTheNewDatabaseAndASecondRebuildGivesTheSameDatabase`,
  `aRebuildThatCannotReadAnArchivedFileLeavesTheDatabaseAsItWas`,
  `aDecisionOnATransactionTheParsersNoLongerGiveIsMadeAgainAndKeptAsAnOrphan`,
  `aDecisionAnAppliedFileMadeOnSuchATransactionIsMadeAgainWithTheFile`,
  `anUnexpectedFailureInAReplayIsLoggedWholeUnderItsChange`,
  `aWithdrawalOfAFileThatIsNoLongerAcceptedStopsTheRebuildAtThatChange`,
  `syncsOfTheAccountsRightAfterOneAnotherAreMadeAgainAsTheyWere`,
  `aRowThatNoServiceWritesStopsTheRebuildAndNothingIsGuessed`. The modes of what a history leaves in the home
  are still checked where each kind of file is written: `ArchiveStoreTest`, `AppliedFilesTest`,
  `ConfigApplyServiceTest`, `BackupServiceTest`, `OwnerOnlyTest`, `DbTest`, and the server's `CoreTest`.
- `ReplayEventTest`, all 3.
- `ChangeLogTest.aLogMadeAgainGivesEachRowTheIdAndTheTimeItHad`.
- `DbTest.aReplacementTakesTheFilesPlaceUnderTheSameObject`,
  `aReplacementThatIsMissingOrStillOpenLeavesTheDatabaseAsItWas`,
  `exclusiveUseKeepsOtherThreadsOutUntilItEnds`; and the last paragraph of
  `theDatabaseAndWhatSqliteKeepsBesideIt...`, which replaced the file.
- `ChangeDetailTest.whatARowHoldsOfATableOrAChoiceIsGivenBackAsItWasWritten` (the readers), and the three
  assertions of `saysOnlyItsDetail` in its other tests.
- `BackupServiceTest.aRebuildBetweenTwoRunsGivesASnapshotThoughItLeavesAsManyRows`.
- Five golden cases: `import.rebuild` at three sizes, `import.rebuild.done`, `screen.imports.rebuilt`; and the
  client's `import.rebuild.rebuilt`.

Tests that are half of a rebuild and keep their other half, under a name that no longer says rebuild:

- `CardPaymentClassTest.aRebuildAndAReparseFindThePaymentsAgain` is `aReparseFindsThePaymentsAgain`; its
  reparse assertions are as they were.
- The server's `CoreTest.aReparseAndARebuildRunInTheCoreWhichGoesOnFromTheNewDatabase` is
  `aReparseRunsInTheCore`: the reparse, the upload after it, the one snapshot, the restart and the log lines
  are as they were.
- `ChangeDetailTest.aRowThatSaysLessOrMoreThanItsKindHoldsIsReadForWhatItSaysAndKnownForIt` lost
  `AndKnownForIt`, which was `saysOnlyItsDetail`.

The moved assertion. `everyRowOfTheHistoryIsWhatItsKindHoldsWrittenAgain` is in `ConfigApplyServiceTest`. No
fixture that is already built holds every kind of row (the widest, the samples of the screens, has no
assignment, reparse or applied file). The ledger of that class and one applied file hold seven kinds and
the rows that are parts; the test adds an account, an assignment, a withdrawal and a reparse to its copy, a
few milliseconds, and asserts as before that every kind but `rebuild` is there and that each row is its
detail written again, without its parent. The class runs in 1.1 s.

Test support that only those tests used, gone: `Pipeline.rebuild` and `Pipeline.onCopyOf`,
`SetClock.ticking`, `FixedCiti.failing(String)`, `ScreensFixture.rebuild` and `.rebuilt`, the two rebuild
fixtures of `ScreenCases.Upkeep`. `FixedCiti.registry(UnaryOperator)` and `BuiltHome.copy` are private again.

Golden files: 10 deleted (the five cases) and 91 changed. Of the 91, five are the imports screen losing the
action (`screen.imports` at three sizes, `.newer-parser`, `.reparsed`); the other 86 are the request and
the response of the 43 cases numbered after the removed ones, where only the JSON-RPC `id` is three or five
lower. Snapshots: 5 deleted, 6 changed (the imports screen's key line; `import.reparse.reparsed`).

Tests: core 1696 -> 1671.

### Item 4: the chart goes

Gone from the core: `view/Chart.java`; its case in `Block` and `Block.optionalType`; `Screen.forClient`,
`UiResult.forClient` and the dispatcher's call of it, which only swapped a chart for its fallback;
`ClientContext.blocks`, which nothing else read; on `SpendingScreen` the chart and its fallback, the list of
each period's total between the report and the lines that are not counted. The report's `Total` row holds
the same numbers.

The terminal client was left as it was in this step; second pass B below takes optional blocks out of it.

Tests that went, being of the chart: `ViewRulesTest.chartFallbackIsBaseline` and
`forClientSwapsUnlistedOptionalBlocksForTheirFallback`,
`BudgetScreensTest.theChartHoldsTheNumbersOfItsFallbackAndOnlyAClientThatAsksIsSentIt`; six golden cases,
`demo.screen` and `screen.spending` at three sizes for a client that asks for the chart.

Tests that keep their names and lost what they said of the chart or its fallback:

- `ViewRulesTest.cellAndActionShapes`: that a client without `blocks` has none.
- `ProtocolJsonTest.everyRecordRoundTrips`: the chart in the screen, and the chart read back as a `Block`;
  a list is read back as a `Block` in its place. `unknownFieldsIgnoredUnknownBlocksRefused` reads the same
  JSON, where `blocks` is now one more unknown name.
- `ByYearScreensTest.aYearCoveredInPartSaysItsMonthsAndPerMonthDividesByTheMonthsCovered`: the headings of
  the years in the fallback's first column (the report's own headings are still asserted);
  `theReportByYearHasTheYearsItsSizeAsksOfThoseThereAreWalksThemAndSwitchesWithTheMonths`: the chart's
  title and labels by year.
- The lines that are not counted are the second list of the report, not the third, in `BudgetScreensTest`
  and `ByYearScreensTest`.

Test support: `Rpc.as(size, blocks...)` and `Rpc.client(size, blocks...)` take a size only;
`ViewRulesTest.TABLE` is gone. The demo screen of the golden test keeps its list of months as a list, so
`demo.screen` at each size is byte for byte what it was.

Golden files: 12 deleted (the six cases) and 145 changed. Ten are the responses of `screen.spending`
(three sizes, `.default`, `.months`, `.replace`, and by year at three sizes and `.one`) losing the list; 71
cases after a removed one have a JSON-RPC `id` that is three or six lower, in the request and the response
(seven of the ten among them). Snapshots: 6 deleted, 10 changed, each a spending report without the list.

Tests: core 1671 -> 1662.

### Item 5: `BudgetService.cell` goes

Gone: `BudgetService.cell`, its record `Allocated`, `Allocations.inMonth`, and the `BrowseService` that
`BudgetService` was given only for it.

`BudgetMethods.uncategorized` counts the transactions with an amount in the list of the month's
uncategorised, the list its row opens. Not the list's own total: that counts a transaction of no amount,
which the count has left out until now, as `CardPaymentScreensTest.noPaymentAndNoMoneyInIsUncategorizedOnAnyScreen`
says and the samples have (it failed, 42 for 41, with the list's total). See decision 3 and question 3.

Tests:

- `BudgetServiceTest.theTransactionsBehindACellAreNewestFirstWithUncategorisedAsItsOwnLine` went: it was the
  test of `cell`.
- `BudgetServiceTest`, where `cell` said which transactions are in a category in a month
  (`pendingCountsACountContributesItsTotalAndHiddenCopiesDoNot`,
  `theLastDayOfAMonthAndTheFirstOfTheNextAreInDifferentMonths`): the same lines, read from the transactions
  list narrowed to the category.
- `BudgetServiceTest.aSplitMovesPartOfATransactionAndAnExcludedPartLeavesSpending`: the list cannot say
  which part of a split transaction is where, so the three assertions that named each transaction with its
  part say what `Allocations.monthly` holds in each category instead (the same sums), and that the
  transaction is listed with its whole total.
- `AllocationsTest`: the eight assertions on `inMonth` went, each beside one on `monthly` that gives the
  sums; `aSplitMovesPartOfATransactionAndTheCellListsEachTransactionWithItsPart` is
  `aSplitMovesPartOfATransaction`. Nothing reads one transaction's part of a category any more, so nothing
  says it.
- `BudgetScreensTest`: a row is compared with `Allocations.monthly`, and the count beside `Uncategorized`
  with the list.

Golden files and snapshots: none changed. Tests: core 1662 -> 1661.

### Second pass, A: `ArchiveStore.scan` goes

Gone: `ArchiveStore.scan`. The sidecars are written as before.

Not gone, and why: the reading of a sidecar (`parseSidecar`, `sidecars`, `find`). My first note was wrong
to count it with `scan`: two things an import does still read one. `ArchiveStore.store` finds a file that
is already archived by its sidecar and answers with what the sidecar says (name, time, channel, path), which
is what `IngestService.ingest` puts in `import_file` when a file was archived and the core stopped before
its row was written. `ArchiveStore.read`, which `IngestService` calls when an account is assigned, checks
the bytes against the sidecar's size and SHA-256. Taking either out would change what an import does, so
that part stopped here (question 4). `ArchivedFile` and all its fields have main users: `ImportFiles`,
`IngestService`, `Archived`.

Tests: `IngestServiceTest` counts the archive's files with `Pipeline.archived()`, over the existing
`Folders.files` (four places; the four methods no longer throw). In `ArchiveStoreTest` one helper,
`sidecar(path)`, reads a sidecar's JSON as a map of what it says: the first test compares the whole map
(so a name too many would fail now), `hostileNamesStayInTheMonthFolderAndAreKeptInTheSidecar` reads each
original name from it, and `scanListsSidecarsInReceiptOrder` is `eachSidecarHoldsWhatItsFileWasStoredWith`:
the same three files, each sidecar compared with what `store` answered. What went with `scan` is its
order and that an empty home gives none.

### Second pass, B: optional blocks go from the client

Gone from the client: `blocks` in the context it sends (`controller.client_context`,
`protocol.ClientContext`); the fallback case of `views.block_lines`; `fallback` in `protocol.OtherBlock`. A
block of a type the client does not know is still drawn as the notice that it cannot be shown.

Tests: `test_unknown_block_draws_its_fallback_or_a_notice` is `test_unknown_block_draws_a_notice` and keeps
the notice and the line about what is no block at all; `test_starts_at_home_with_the_client_context`
expects the context without `blocks`. In the core's tests `Rpc.client` sends no `blocks`, the server's
`TestPki.CLIENT` neither, and `ProtocolJsonTest.unknownFieldsIgnoredUnknownBlocksRefused` keeps `theme` as
its unknown name.

Golden files: 274 changed, every request that carries a `client` (the other three requests, `system.hello`
and the two malformed ones, carry none); no response changed. Nothing but the `blocks` field of the client
differs. Checked before committing, with each file at `HEAD` against the regenerated one: parsed as JSON,
with `params.client.blocks` (asserted to be `[]`) taken out of the old one, the two are equal in all 274.
As text, 204 are the old file with `, "blocks": []` deleted; the other 70 are that too, written on fewer
lines, because `params` now fits the line width. Snapshots: unchanged.

### Totals

Against `main` at 6f5d9f6:

- Main code (`core/src/main`, `server/src/main`, `tui/budget_tui`, `scripts`): 1,273 lines removed, 99
  added; 1,240 and 89 of them in the Java of the core and the server, 8 and 2 in the client.
- Test code (`core/src/test`, `server/src/test`, the client's test files): 1,144 lines removed, 160 added.
- Tests: core 1696 -> 1661 (35 fewer: 22 test methods, two of them renamed halves that stayed, and 11
  golden cases, plus the one moved); server 107, tools 174, tui 232, pki 50 as before.
- Golden files: 22 deleted and 351 changed. The 22 are the eleven cases of the rebuild and the chart. The
  351 are all 274 requests that carry a `client`, which lose its `blocks` (second pass B), and 77
  responses: five are the imports screen without the `Rebuild` action, ten the spending report without the
  list that stood in for the chart, and the other 62 hold nothing new, only a lower JSON-RPC `id`, being
  cases numbered after a removed one (as are 74 of the requests).
- Snapshots: 11 deleted, 16 changed: six are the imports screen and the reparse answer drawn over it
  without the `B` key, ten the spending report without the list.
- The core's surefire time, sum of the classes, three runs of `scripts/check core`: 32.5 s, 32.4 s, 32.5 s
  before; 25.6 s in each of three after the second pass (25.5 s, 25.7 s, 25.4 s after the first).
- Slowest classes after, mean of three: `SamplesPipelineTest` 2.8 s, `ReparseServiceTest` 2.2 s,
  `ProtocolGoldenTest` 1.8 s, `SamplesPatternsTest` 1.7 s, `TxnScreensTest` 1.6 s. No class is slower than
  it was; `ConfigApplyServiceTest`, which took the moved test, runs in 1.1 s.

## Next

Nothing. The acceptance commands were run after the last commit, with the one the second pass adds:
`grep -rn 'fallback\|scan()' core/src/main/java tui/budget_tui` shows nothing.

## For the lead: what the design still says that is no longer true

- `02-ingest-ledger.md`: the title of §8 and its first paragraph ("Two different operations", "Rebuild
  makes the database again from nothing"); all of §8.2; property 8 of §4.1 names rebuilds among what may
  come before. §1: "The archive folder alone is therefore enough to rebuild the database's file index":
  nothing lists the sidecars any more (second pass A); a sidecar is read for one file at a time, to know
  a file that is already archived and to check its bytes (question 4). The same bullet says the sidecar
  holds "later `account_id`": no code has ever written that.
- `03-domain.md` §1: "A rebuild must replay the logged category inserts and must not seed first."
- `04-storage.md`: §2 lists a rebuild among what a `change_log` row is of (old logs may hold one; nothing
  writes one); the as-built note of WP-21G, "A rebuild replays a row only if it says exactly what its
  record writes, so a name added to a kind later must be left out of the JSON when it has no value": the
  test that held this is now `ConfigApplyServiceTest.everyRowOfTheHistoryIsWhatItsKindHoldsWrittenAgain`,
  but nothing in main code depends on it any more; §backups: the reason `rebuild` and "before every ...
  rebuild"; "a rebuild can leave as many rows as it found but always a larger newest id" as the reason for
  comparing the newest id; the paragraph History ("A rebuild replays the old database's own `change_log`");
  the schema's comment on `import_file`, "Rebuildable from the sidecar files".
- `05-protocol.md`: `import.rebuild` in the table of methods (§9). §3: `"blocks": ["chart"]` in the
  `client` object and the line that explains `blocks`: the client sends no `blocks` and the core reads
  none. All of §5.3 (optional blocks, `chart`, the fallback, "a client that meets a type it does not know
  draws the fallback"): no block is optional, nothing carries a fallback, and the client draws a notice
  for a type it does not know. §5.2's heading "Baseline blocks" and §10 or the README where they speak of
  optional blocks follow from it.
- `06-security.md`: "a stopped import, reparse, rebuild, apply" in the rule on failures. (The other
  "rebuild" there is of the PKI.)
- `07-tui.md`: "`chart` is not requested, so the core sends its fallback."
- `08-testing.md`: the service row lists rebuild. `09-build-deploy.md` §2: `RebuildService` in the list of
  `app`. `README.md`: "A `rebuild` makes a new database by replaying every recorded event" and "richer
  blocks such as charts are optional and always come with a plain fallback"; the contents line of 02.
- For item 5 nothing in the design changes. 05 §11's known limit (a drill-down narrows by a transaction's
  own category, so a split part elsewhere is in the cell and not in the list) now holds for the count beside
  `Uncategorized` as well (question 3).

## Decisions

- The moved test extends an existing ledger by four cheap calls instead of asserting only on what is
  already there, so that it still covers every kind that is written, as it did.
- `Snapshots.Tally.newestChange` stays, with the comparison of the nightly run as it is. Its comment no
  longer gives a rebuild as the reason. Only a rebuild could keep the number of rows and change the newest
  id, but taking it out would change what the nightly run compares, which is out of scope.

- The count of a month's uncategorised stays what the screens showed: transactions with an amount. The
  brief asked for the list's own count; that would have changed an assertion of `CardPaymentScreensTest`
  and the count the samples show for one month. Taken from the list's rows it differs from before only
  where a transaction has splits (question 3).
- The client was not changed for item 4; the second pass did it (B).
- `Services` no longer hands `BudgetService` a `BrowseService`; `BudgetMethods` is given the one
  `UiMethods` has.

## Open questions

1. `ArchiveStore.scan` (with the reading of a sidecar, about 35 lines) has no caller in main code, on `main`
   as here: it was for a rebuild from the bare archive (02 §8.2, last paragraph), which was never built. Not
   removed: the brief does not name it, and the sidecars are still written. Should it go? (Answered: it
   goes. Done, second pass A.)
2. With the chart gone no block is optional, the core reads no `blocks`, and nothing sends a `fallback`.
   The client still sends `blocks: []` (it is in every golden request) and still draws a fallback
   (`views.block_lines`, `protocol.OtherBlock`, `test_unknown_block_draws_its_fallback_or_a_notice`). Both
   are 05 §3 and §5.3 as written, so they were left for the lead to decide with the protocol: take them out
   of the client and of 05, or keep optional blocks as a rule for later. (Answered: they go. Done, second
   pass B.)
3. The count beside `Uncategorized` was of transactions with an uncategorised amount in the view; it is
   now of transactions without a category that have an amount. They differ only where a file was applied
   with splits: a transaction without a category whose splits take its whole amount is now counted (it is
   in the list the row opens, at nothing uncategorised), and a transaction with a category and a split part
   without one is no longer counted (it never was in that list). The amounts are untouched: they come from
   the month view. If the count should follow the amounts in those cases, the list needs to know of split
   parts, which is new work. (Answered: stays as built.)
4. Should main code stop reading sidecars altogether? It would mean that `store` answers a file already
   archived from what it is given (or the ingest reads `import_file` only), and that the read at an
   assignment checks the bytes against `import_file` as `ArchiveStore.intact` does for reparse. Both change
   what an import does in a case the tests cover (`duplicateWritesNothing`, the resumed import of
   `IngestServiceTest`), so it was not done.
