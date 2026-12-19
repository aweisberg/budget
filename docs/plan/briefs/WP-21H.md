# WP-21H: RPC and view clean-up

Branch: `wp/21h-rpc-view-cleanup`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`.

## Goal

The method groups and the screens are correct and say a handful of things several times, and a few places compare words where the store already has a type. Say each thing once and use the types. **No behaviour changes**: golden files and snapshots stay byte for byte as they are, except for the three new golden cases of item 8.

## Read

- `CLAUDE.md`
- `docs/plan/review-2026-12-08.md`: findings R2, R3, R4, VW2, VW3, VW4, VW5, VW6, RT6 (and "After the review": the one relation left)
- `docs/design/05-protocol.md` §5 (results, nav), §9 (the method table); `docs/design/09-build-deploy.md` §2 (package rule)
- `core/src/main/java/budget/core/rpc/` and `core/src/main/java/budget/core/view/` (all of both)
- `core/src/test/java/budget/core/rpc/` test support: `Rpc`, `Shown`, `Params`, `ScreenCases`, `ProtocolGoldenTest`
- `docs/plan/handoff/WP-21E.md`, `WP-21G.md`

The findings are of 2026-12-08 and the code has moved since (paging, kinds, periods). Where a finding no longer holds, say so in the handoff note and skip it; where the same thing has appeared again in newer code, it is in scope.

## Deliver

1. **`nav` is read once (R2, VW4).** `nav != null && !nav.equals("replace")` is checked in the params records of `BudgetMethods`, `RuleMethods` and `UiMethods`, `"replace".equals(nav)` is asked where each result is built, and the screens and forms put `"nav": "replace"` into params by hand in five places. One type for what a call may say about nav, bound from JSON and refused when it is anything else, one way to answer a screen by it, and one way for a screen to write a call that replaces.
2. **A category that is not there (R2).** "There is no category N." is spelled in `CategoryMethods`, `UiMethods`, `BudgetMethods`, `DecisionService`, `RuleService`, `Budgets` and `Categories`. Once, where the package rule lets all of them reach it; `RuleService` throws its own exception type and keeps it.
3. **The file status is its type (R3, VW5).** `ImportScreen` and `UiMethods` compare `status().equals("needs_account")` and `"accepted"`, and `Labels.fileStatus(String)`, `change(String)` and `op(String)` switch on text with a default that shows the database's word. Carry the enums the store already checks through the browse records to the screens; the switches are over the enums and have no default.
4. **A refusal names its field (R4).** `BudgetMethods.set` guesses the form field of a `DomainException` (`cents < 0 || fixed != null ? AMOUNT : CATEGORY`). What `BudgetService` refuses says which input it is about, in a way the method reads rather than guesses. Keep it small: if the clean form needs more than `BudgetService` and `BudgetMethods`, describe it in the handoff note and leave the guess.
5. **One and many (VW2).** Singular and plural are spelled by hand in some forty places with two `transactions(n)` helpers (`BudgetScreen`, `RuleWords`) and many inline. One helper in `Formatters`; every text stays what it is.
6. **The rows of an effect (VW3).** `ConfigPlanScreen.row/change/count` and `RulePreviewScreen.row/change/changes` are the same code over an effect. Once.
7. **`Nothing changed.` (VW4)** is declared in five forms classes. Once.
8. **Every method has a golden case, and every key one meaning (RT6, VW6).**
   - `MethodRegistry.names()`, and in `ProtocolGoldenTest` the relation "every registered method has a golden case". Add a case for each method that has none (`config.export`, `rule.toggle`, `txn.merchant` at the review; whatever the relation finds now): the export, and for the others a call that is refused or leaves things as they are.
   - One test over every golden screen: a key that is on more than one screen has one action id, with the exceptions written in the test as data (`y` is `by_year`/`by_month` and also the yes of the two preview screens; `+` if it still means two things). The table in `Labels`' javadoc then agrees with the test or goes.

Each numbered item is its own commit.

### Left by WP-21G

Three small things its agent saw outside its items; each its own commit, none changes what a user sees:
- `csv.CsvWriter` has a byte order mark typed inside a string. Name it as an escape, as `ConfigYaml` now names its invisible characters.
- `ingest.Excerpt` pads its line numbers with `"%Nd".formatted(n)`, which takes the default locale's digits. Write the number with `Integer.toString` and pad it, and say so in a test that sets a locale with its own digits and puts the default back.
- `ConfigPlanner` imports `ConfigDocument.RuleEntry` and does not use it. Look for other unused imports in the files you touch.

## Tests

- Existing tests keep their assertions. New tests only for item 8, and for item 3 one that fails when a status or a change kind has no label.
- Report the core's test time before and after, and its slowest classes.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` reports no change after your last commit, and against `main` only new files were added under `protocol/golden` (item 8). `scripts/dev/update-snapshots` likewise.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.

## Out of scope

The store and the services beyond what items 2 to 4 need. The client. Any change to what a screen shows or a method answers.

## Notes

No size targets. No new dependencies. If an item cannot be done without changing a golden file, stop that item and say why.
