# WP-21J: Store and app test support

Branch: `wp/21j-store-app-tests`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`.

## Goal

The store and app tests are correct and repeat their scaffolding. Say each fixture and helper once. **No assertion is lost or weakened and no main code changes**, but for the one exception in item 3.

## Read

- `CLAUDE.md` (the test rule: DRY and fast)
- `docs/plan/review-2026-12-08.md`: findings ST6, ST7, AT4, AT5, AT6, AT7, AT9, IT1
- `docs/plan/handoff/WP-21E.md` (the shared samples homes and helpers: use them, do not add a second way), `WP-21G.md` (what moved in the main code)
- `core/src/test/java/budget/core/store/` and `core/src/test/java/budget/core/app/` (all of both), `core/src/test/java/budget/core/LogCapture.java`, `Modes.java`

## Deliver

1. **The store under test opens and closes once (ST6).** `@TempDir dir; Store s; @BeforeEach open; @AfterEach close` is in nine store test classes; `write(fn)` in three; `count`/`rows(query)` in four; `names(folder)`/`files()` in three; `LogIsAppendOnlyTest.contents` repeats `Store.contents`; `refusal()` is in `BudgetsTest` and `classify.ConditionTest`. `Store` gains the helpers, and a JUnit extension or a base class opens and closes it.
2. **The ledger of 02 §9 (AT4, IT1).** `BrowseClassifiedTest`, `DecisionServiceTest`, `RuleServiceTest` and `CategorizerTest` open with the same `@BeforeEach` (pipeline, the Citi account, the default categories, category ids, upload `IngestServiceTest.A`); `ReparseServiceTest.A` and `RebuildServiceTest.small` spell that ledger again; `IngestServiceTest` begins fourteen tests with the same two lines. One factory on `Pipeline` gives that ledger with its keys and category ids; `IngestServiceTest` gets the `@BeforeEach` the others have.
3. **`TxnQuery` without positional nulls (AT5).** Nine tests in `BrowseClassifiedTest`, `MoneyInTest` and `TxnScreensTest` call the eight-argument constructor with positional booleans and nulls. `TxnQuery.of(period)` has withers for the period, the sort and the merchant column only. The one exception to "no main code changes": add the withers the tests need (the account at least) to `TxnQuery`, if the main code can use them too where it copies a query; otherwise one helper in the test support. Then no test spells the constructor.
4. **One way to say "nothing was written" (AT6).** `RuleServiceTest.rowCounts` over a hand-kept `TABLES` list, `BackupServiceTest.rowCounts(db)` over `sqlite_schema`, and `Pipeline.everyRow()`. Keep `everyRow` (and a form of it for a second `Db`); the hand-kept list goes.
5. **Small things (AT7, AT9, ST7).** `PeriodTest.category` and `ConfigPlannerTest.category` build the same invented category: once, in the test support. `names()`/`snapshots()` declared in both `BackupServiceTest` and `ConfigApplyServiceTest`; `assertTrue(!x)` for `assertFalse`; `assertEquals(null, x)` for `assertNull`; the stray key `"t" + "a".repeat(24)` spelled out in four classes; the number of default categories (23 since WP-24D) as a literal in ten assertions of `ConfigApplyServiceTest` and others: take it from `DefaultCategories`; `p.rules.delete(1)` by literal id; `ReparseServiceTest.states` lower-cases without a `Locale`; the migration tests (`MigratorTest`, `V002MigrationTest`, `V004MigrationTest`, `SchemaThree`) assert literal version numbers where the migrator's own target says it; a version that a test is about (`Migrator.upTo(2)`) stays a literal.

Each numbered item is its own commit.

## Tests

Every existing test method keeps its name and its assertions. The number of tests the core reports must not go down.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `git diff main --stat -- '*/src/main'` shows `BrowseService.java` at most (item 3).
4. `git status --short` is empty afterwards.
5. In the handoff note: the core's surefire time and its ten slowest classes, before and after.

## Out of scope

The RPC tests (done in WP-21E). The parser tests (WP-21F). Any change to what a test asserts.

## Notes

No size targets. No new dependencies.
