# WP-21J handoff

Branch `wp/21j-store-app-tests`, from `main` at 09c8d05.

## Test time before (main at 09c8d05)

Measured as in WP-21E: `scripts/check core` three times; for each run the sum of surefire's `Time elapsed`
over the core's test classes, and per class the mean of the three runs.

- Runs: 35.4 s, 34.8 s, 34.9 s. 1693 tests, 100 classes.
- Ten slowest classes (mean of three):

| Class | Seconds | Tests |
| --- | --- | --- |
| `app.RebuildServiceTest` | 6.41 | 12 |
| `app.SamplesPipelineTest` | 2.80 | 8 |
| `app.ReparseServiceTest` | 2.50 | 11 |
| `rpc.ProtocolGoldenTest` | 1.94 | 294 |
| `app.SamplesPatternsTest` | 1.67 | 4 |
| `rpc.TxnScreensTest` | 1.65 | 23 |
| `rpc.PagingTest` | 1.57 | 10 |
| `rpc.RuleScreensTest` | 1.28 | 11 |
| `app.BackupServiceTest` | 1.23 | 24 |
| `rpc.CategoryScreensTest` | 1.17 | 5 |

## Test time after

Measured the same way, on the code of the last commit.

- Runs: 32.6 s, 32.4 s, 32.6 s. 1693 tests, 100 classes.
- Ten slowest classes (mean of three):

| Class | Seconds | Tests |
| --- | --- | --- |
| `app.RebuildServiceTest` | 6.27 | 12 |
| `app.SamplesPipelineTest` | 2.77 | 8 |
| `app.ReparseServiceTest` | 2.16 | 11 |
| `rpc.ProtocolGoldenTest` | 1.87 | 294 |
| `app.SamplesPatternsTest` | 1.66 | 4 |
| `rpc.TxnScreensTest` | 1.62 | 23 |
| `rpc.PagingTest` | 1.56 | 10 |
| `rpc.RuleScreensTest` | 1.27 | 11 |
| `rpc.CardPaymentScreensTest` | 1.17 | 7 |
| `rpc.CategoryScreensTest` | 1.16 | 5 |

- The classes that start from a home built once now, before and after (mean of three full runs):
  `app.BackupServiceTest` 1.23 to 0.80 (it left the ten slowest), `app.ConfigApplyServiceTest` 0.79 to 0.41,
  `app.CategorizerTest` 0.44 to 0.17, `app.BrowseClassifiedTest` 0.33 to 0.15, `app.DecisionServiceTest` 0.27
  to 0.11, `app.RuleServiceTest` 0.24 to 0.09, `app.BudgetServiceTest` 0.31 to 0.24, `app.AllocationViewTest`
  0.10 to 0.04, `app.ReparseServiceTest` 2.50 to 2.16. Together 6.2 s to 4.2 s.
- The store test classes take 0.01 to 0.3 s each; nothing was shared there.
- The three slowest are as WP-21E left them: a rebuild history and two rebuilds of it, the pipeline over every
  sample, a reparse of every sample. The rest of the ten are RPC classes, out of scope here.

## Checks at the end
- Every test's class and name before and after: the same 1693.
- Lines with an assertion in the core's tests: 3785 before, 3782 after. The five fewer are the `assertThrows`
  that `Refusals` now holds (`ConditionTest.refusal`, `BudgetsTest.refusal`, and three in `CategoriesTest` and
  `RulesTest` that stood on a line of their own); the two more are in `Refusals`. No other file's count changed.

## Done
- The measurement before, the list of every test's class and name (1693) and the number of assertions per
  file, kept outside the repo to compare with at the end.

- **Item 1 (ST6): the store under test opens and closes once.**
  - `store.WithStore` is the base class: `@TempDir dir`, `Store s`, opened before each test and closed after.
    `AccountsTest`, `AllocationsTest`, `BudgetsTest`, `CategoriesTest`, `ChangeLogTest`, `OverrideLogTest`,
    `RawLogTest`, `RulesTest`, `SnapshotsTest`, `TxnLogTest` and `TxnClassesTest` (which opened a store in a
    `try` in each test) extend it. What a class adds to the empty store is its own `@BeforeEach`, named after
    what it adds. `LogIsAppendOnlyTest` keeps its one store for the class.
  - `Store` holds `Stores.over(changes)`; its fields are that record's stores, `snapshots` among them
    (`SnapshotsTest` built its own). It gains `read(fn)` and `write(fn)` (every `s.db.read`/`s.db.write` of the
    store tests is `s.read`/`s.write` now, so there is one way; the private `write(fn)` of three classes is
    gone), `rows(query)` and `rows(db, query)`, `count(db, query)`, and `contents(table)`.
  - `LogIsAppendOnlyTest.contents` is gone: the test compares `s.contents(table)`, the table's rows as a sorted
    list where it was one text in row order. `AccountsTest` and `RawLogTest` read the log with `s.log()`.
  - `budget.core.Folders` (`names(folder)`, `files(top)`) replaces `ArchiveStoreTest.files`,
    `AppliedFilesTest.names` and `SnapshotsTest.names`; item 5 uses it for the app tests.
  - `budget.core.Refusals`: `refusal(action)` asserts a `DomainException` and gives its message;
    `invalidRule(action)` asserts an `InvalidRule`. `BudgetsTest.refusal` and `ConditionTest.refusal` are gone
    (the latter asserted `InvalidRule`, not `DomainException`, which is why there are two names and not one);
    `ConditionsJsonTest` and `RuleEngineTest` used `ConditionTest`'s. `CategoriesTest` and `RulesTest` spelled
    `assertThrows(DomainException.class, ...).getMessage()` seven times and use `refusal` now.
  - No test builds a store by hand (review of WP-21G): `ChangeLogTest` takes the parts' stores from
    `s.stores.under(parent)` as the services do, `V002MigrationTest` and the server's `CoreTest` from
    `Stores.over(...)`, the app tests from `p.stores` (`Pipeline.classes`, and `new Overrides()`,
    `new RawRecords()`, `new Snapshots()` in six classes). Left: `new Snapshots()` once in the server's
    `BackupSchedulerTest`, which holds no `Stores` (its `backupsAt(clock)` makes one per clock).

- **Item 2 (AT4, IT1): the ledger of 02 §9.**
  - `Pipeline` holds it: `CITI`, the files `A` and `B` with `A_AT` and `B_AT` (they were `IngestServiceTest`'s;
    test support no longer reads a test class), `withCiti(home)` (a new pipeline with the one Citi card),
    `startWithA()` (the card, the default categories, `A` uploaded) and `afterA(to)`, which answers the record
    `AfterA`: the pipeline, the keys of the three transactions and the ids of Groceries, Dining Out and
    Shopping.
  - **Built once.** `afterA` copies a home that `startWithA` made once in the test run (`BuiltHome`, as the
    samples homes of WP-21E) and sets the clock to where the upload left it. `BrowseClassifiedTest`,
    `DecisionServiceTest`, `RuleServiceTest`, `CategorizerTest` and `AllocationViewTest` take it in their
    `@BeforeEach`, where each built it per test. No test opens the built home, so none sees another's
    writes.
  - `ReparseServiceTest.A` is gone (the same bytes; its home is under "Homes built once per class"), and
    `RebuildServiceTest.small` calls `startWithA()` after
    it has set its ticking clock, so its history is what it was.
  - `IngestServiceTest` has `@BeforeEach open` (`Pipeline.withCiti(home)`) and `@AfterEach close`; the `try`
    and the account line are gone from its tests, and `state`, `stored` and `assertRefusedWritingNothing` read
    the field. `MessageFormat` is imported in order. The locale test keeps its `try`/`finally`: the locale is
    set before the upload, which is what logs the three lines it reads, and restored in the `finally`.
  - The private `CITI = "citi"` of ten classes is `Pipeline.CITI`; `BudgetServiceTest`,
    `ConfigApplyServiceTest`, `BackupServiceTest` and `NothingIsLostTest` open with `withCiti`.

- **Item 3 (AT5): `TxnQuery` without positional nulls.** Test support `budget.core.app.Narrowed`:
  `Narrowed.in(MARCH).account("citi").noCategory(UNCATEGORIZED).q("book").query()`, with `account`, `category`,
  `noCategory`, `withHidden` and `q`; the sort is the record's own `withSort`. The nine calls in
  `BrowseClassifiedTest`, `MoneyInTest` and `TxnScreensTest` use it, and no test spells the constructor. The
  test that a category and a reason to have none exclude each other still gets its refusal from the record's
  constructor, through `category(dining).noCategory(...)`. No main code changed (see Decisions).

- **Item 4 (AT6): one way to say "nothing was written".** `Pipeline.everyRow()` stays and has a static form,
  `Pipeline.everyRow(db)`, for a second database. `RuleServiceTest.rowCounts` and its `TABLES` are gone: its
  two tests compare every row of every table where they compared the counts of twelve. `BackupServiceTest
  .rowCounts(db)` is gone: the snapshot test compares every row of the copy with every row of the live
  database, and its sanity check reads the same map (two `txn` rows, some `raw_record`). `IngestServiceTest
  .assertRefusedWritingNothing` had a third hand-kept list of six tables and compares every row now.

- **Item 5 (AT7, AT9, ST7): small things.**
  - `classify.InventedCategory.of(id, name, kind)` is the invented category of `PeriodTest` and
    `ConfigPlannerTest`. `PeriodTest`'s two are named Food and Moved where they were named after their kinds;
    nothing in it reads the names.
  - `Pipeline.backups()` is the names in the backups folder (none when there is no folder yet).
    `BackupServiceTest.names` and `ConfigApplyServiceTest.snapshots` are gone; `BackupServiceTest.snapshots`
    and `.exports` are that list by extension. `ReparseServiceTest` finds its snapshot through it and
    `RebuildServiceTest` lists the home with `Folders.names`. Six test methods of the two classes no longer
    declare `IOException`.
  - `assertFalse` for `assertTrue(!x)` (`CategorizerTest` twice, `SamplesPipelineTest`, `V002MigrationTest`),
    `assertNotEquals(pending, key)` for `assertTrue(!key.equals(pending))`, `assertNull` for
    `assertEquals(null, x)` (`ReparseServiceTest`, `DecisionServiceTest`, `RuleEngineTest`).
  - `Pipeline.NO_SUCH_KEY` is the stray key of `RuleServiceTest`, `CategorizerTest` and `DecisionServiceTest`
    (three classes had it, not four).
  - `ConfigApplyServiceTest.DEFAULTS = DefaultCategories.list().size()` in its ten assertions. No other app or
    store test had the number; the server's `CoreTest` took it from `DefaultCategories` already.
  - `CategorizerTest` deletes the rule by the id its `add` answered, not `1`.
  - `ReparseServiceTest.states` lower-cases with `Locale.ROOT`.
  - Migration tests: `V004MigrationTest` said `new Migrator()` five times and asserted `4`; it says
    `Migrator.upTo(4)` now, as `V003MigrationTest` says `upTo(3)`, so it stays a test of version 4 when a fifth
    file ships. `V002MigrationTest` built its version-1 migrator from `FILES.get(0)` and says `Migrator.upTo(1)`.
    `MigratorTest` reads `shipped` wherever it means the newest version already; its remaining literals are
    the version it is about (`upTo(1)`). `SchemaThree` asserts no version.

- **Homes built once per class (speed).** `Pipeline.Built(name, fill)` is a home that a new pipeline fills
  once in a test run; `copyTo(folder)` answers a pipeline over a copy, with its clock where the filling left
  it. It is `BuiltHome` plus the clock, so no test opens the built home and none sees another's writes.
  - `Pipeline.afterA` is one (item 2).
  - `ConfigApplyServiceTest.LEDGER` (the card, the defaults, the invented file, three rules, three budgets,
    one decision), 20 tests.
  - `BackupServiceTest.IMPORTED` (the card and one file), 24 tests.
  - `BudgetServiceTest.RULED` (the card, the defaults, six rules), 13 tests.
  - `ReparseServiceTest.A_AND_C` (`startWithA`, then C), 11 tests; the file ids come from `p.file(bytes)`.
  - The times are under "Test time after".
  - Each `@BeforeEach` still reads the keys and category ids it names, from its copy.
  - Left as they are: `RebuildServiceTest.small`, whose twins are made independently and compared row for
    row before anything is tested (a copy would make that comparison say nothing); `IngestServiceTest`
    (one account, one write); `CardPaymentClassTest` and `MoneyInTest` (their tests start from different
    homes); the classes that take a samples home already.

## Next
Nothing. The acceptance commands of the brief were run after the last commit:
- `scripts/check`: exit 0; pki 50, core 1693, server 107, tools 174, tui 232.
- `scripts/dev/update-golden` and `scripts/dev/update-snapshots`: no change.
- `git diff main --stat -- '*/src/main'`: empty (no main code changed).
- `git status --short`: empty.

## Decisions
- **A base class, not an extension, opens the store.** It needs no parameter resolver and the tests keep
  reading `s`. JUnit runs the base's `@BeforeEach` before the subclass's.

- **Two tests of `IngestServiceTest` replace the account list.** `twoAccountsOnOneFormat...` (c1, c2, rh) and
  `aRobinhoodExportShiftedThreeHoursFails` (rh) configure other accounts than the one of the `@BeforeEach`.
  They still call `p.accounts(...)` with their list, which now makes the Citi card a removed account: one
  more row in `change_log` and an inactive account that an import does not consider. Their assertions are
  unchanged and none reads an absolute change id. The alternative was to keep the two opening lines in
  fourteen tests.
- **`RuleServiceTest` adds its Apple card after the upload of A**, where it was configured before it, so that
  it can start from the shared home. Its tests read the card only by its id and import into it later.

- **Item 3 is a test helper, not withers.** The brief allows withers on `TxnQuery` only if the main code can
  use them where it copies a query. It copies one in three places (`TransactionsScreen` for another period,
  sort or merchant column; `TxnFilterForm` to clear the narrowing) and the three withers it has cover them;
  nothing in the main code copies a query with another account, category or search text. So they would have
  been main code for tests only.

## Seen and left
- `rpc.RuleScreensTest` has the same hand-kept `TABLES` list and `rowCounts(fixture)` that `RuleServiceTest`
  had. The RPC tests are out of scope here. `ScreensFixture.db` is at hand, so it is a matter of making
  `everyRow(db)` reachable from that package.
- `store.Store.contents(db)` is close to `everyRow(db)`: it includes the views and sorts each table's rows,
  which the migration tests rely on (a view has no row order), where `everyRow` keeps row order, which the
  reparse and rebuild tests rely on. Two things, left as two.

- Outside the store and app tests, not touched: `assertTrue(!x)` in `FormatDetectionTest`,
  `FormatSupportTest`, `ProtocolGoldenTest` and the tools' `IdentityRunTest`; `assertEquals(null, x)` in
  `CheckTest` and `BofaCheckingCsvTest`; `view.ViewRulesTest` lower-cases twice without a `Locale`.

## Open questions
- `UiMethods.listing` builds its query with the same eight values in a row. If withers for the account, the
  category, the reason, the hidden ones and the text were wanted there, `Narrowed` would become those withers
  and go; that file is outside what this package may change.
