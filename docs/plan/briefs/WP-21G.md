# WP-21G: Store and app clean-up (main code)

Branch: `wp/21g-store-app-cleanup`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`.

## Goal

The store and the services are correct and repeat themselves in a handful of ways the full review listed. Say each thing once. **No behaviour changes**: no schema change, no change to what any `change_log` detail holds (the JSON a writer produces stays byte for byte what it is), no protocol change; golden files and snapshots stay as they are.

## Read

- `CLAUDE.md`
- `docs/plan/review-2026-12-08.md`: findings ST2, ST4, AP1, AP2, AP4, RB2, RB3, RB4, CP1, IN2, LG1
- `docs/design/04-storage.md` §2, §3 (the `change_log` kinds and details); `docs/design/09-build-deploy.md` §2 (package rule)
- `core/src/main/java/budget/core/store/` and `core/src/main/java/budget/core/app/` (all of both)
- `docs/plan/handoff/WP-21C.md` (the table of what each `change_log` row holds and how it is replayed), `WP-21D.md`, `WP-21K.md` (failures are logged in full: item 9 changes how numbers are written in log lines, not what a failure says)

## Deliver

1. **One way to log an edit (ST2).** `Accounts`, `Categories`, `Rules` and `Budgets` each carry their own `log(before, after)`, `row(...)` and `JsonMapper`. One method on `ChangeLog` appends an edit from its before and after; the four use it.
2. **Stores are built once and passed in (ST4, AP4).** About ten services each `new` their own stateless store helpers (`new Categories(changes)`, `new Txns()`, `new ChangeLog(clock)` …), and `Budgets` builds a `Categories` for itself. Build them once where `Services` is wired and inject them (a small record of the stores is fine). No static state. `ConfigApplier` builds its stores over a child change log (the parts of one apply): that must stay possible and read plainly. The stores added since the review (`Allocations`, the card-payment and pattern readers) are in scope like the rest.
3. **One JSON helper (AP2, RB4).** A dozen private `JsonMapper` instances, and the transaction attributes parsed with a private mapper and `TypeReference` in both `BrowseService` and `Categorizer`: one shared, immutable mapper for the store and app, and one place that reads a transaction's attributes. `word(...)` lower-casing of an enum's name is declared in `BrowseService`, `ConfigYaml`, `Replay`, `CategoryForms`, `Labels` and wherever else you find it: once, where the package rule lets all of them reach it (it must not depend on the locale).
4. **The detail of a change is defined once (RB3).** Writers put keys into maps (`IngestService`, `DecisionService`, `Categories`, `Rules`, `Budgets`, `Accounts`, `ConfigApplyService`, `ReparseService`, `RebuildService`) and `Replayer`, `Replay`, `ReplayEvent` and `LedgerComparison` read them back by path, so the format of each kind exists twice as strings. Give each change kind one typed definition of its detail that is both written and read. The JSON written must be byte for byte what is written today (field names, order, absent against null): prove it with a test that compares, for a history holding every kind (the one `RebuildServiceTest` builds), every `detail_json` before and after your change; the faithful-rebuild test must pass unchanged. Old rows in existing databases must still be read. If a kind cannot be given a typed detail without changing its JSON, leave that kind and say why.
5. **`Db.unsynced` goes (RB2).** It measured no gain (1.44 s against 1.42 s). Remove it and the `synchronous` parameter with it; the rebuilt database is written like any other. `DbTest` loses the two assertions that were about it and nothing else.
6. **The refusal for copies (CP1)** "This transaction has N copies…" is spelled in `DecisionService` and `ConfigPlanner`: once.
7. **`ConfigYaml.quoted` (AP1)** compares against invisible characters typed literally in the source. Write them as escapes, each with a word saying what it is.
8. **An import loads its account's files once (IN2).** `IngestService.parseAndAccept` loads every accepted file of the account three times (cross-check, preview, reconcile). Load once and pass it down, if that comes out clean; if it tangles the code, leave it and say so.
9. **Numbers in log lines (LG1).** `System.Logger` formats a `long` or `int` parameter with the locale's grouping, so `change {0}` reads `change 1,234` from the thousandth change on. Every log line in `core` and `server` that passes a number passes it so that it is written plainly whatever the locale is (one helper, or text parameters as `BackupService` does). One test proves a number above 999 is logged without grouping under a locale that groups.

Each numbered item is its own commit.

## Tests

- Existing tests keep their assertions; the count of tests does not go down except for the two `Db.unsynced` assertions' test if it holds nothing else.
- New tests only for items 4 and 9, as described.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.

## Out of scope

Test duplication in the store and app tests (WP-21J). The RPC and view layers (WP-21H). Any schema, protocol or key change: stop that part and report.

## Notes

- Only `budget.core.store` imports `java.sql`. The package rule test must pass unchanged.
- No size targets. No new dependencies.
