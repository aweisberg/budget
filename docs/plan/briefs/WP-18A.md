# WP-18A: Categories on the transaction screens

Branch: `wp/18a-transaction-decisions`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`. The committed files under `samples/` are scrubbed and may be read freely.

## Goal

The user can see and decide what each transaction is: the transactions list shows categories and separates transfers from spending, and a transaction can be categorised, renamed, annotated and hidden from the terminal. Rules and the category list get their own screens in the next package (WP-18B).

## Read

- `docs/design/05-protocol.md`, all of it, including "Decided during the build"
- `docs/design/03-domain.md` §1, §2, §3, §6
- `docs/plan/handoff/WP-11.md` (screens, action keys, the golden fixture) and `WP-17.md` (services, readings, the sample rules fixture)
- `core/src/main/java/budget/core/{view,rpc,app,classify}/`, `core/src/test/java/budget/core/rpc/`

## State of the repo

WP-17 and WP-17A are merged: categories (seeded) of four kinds, `expense`, `income`, `transfer` and `excluded` (03 §1: an excluded category such as `Reimbursed` or `Refunded` takes its amounts out of spending like a transfer, and is the reason for the exclusion), rules, the categoriser and `txn_class`, `DecisionService` (category, merchant, note, hidden count), and `BrowseService` records carrying the category and the classified merchant. No screen shows a category yet, nothing calls `DecisionService`, and lists still count hidden copies. The terminal client pins a list's `total` rows at the bottom of the screen (WP-16A), however many there are.

## Deliver

### 1. Read side

- Hidden copies: a transaction's shown count and total are those of `txn_total` (count minus hidden copies). A transaction with every copy hidden is left out of lists and totals unless the filter asks for hidden ones.
- `screen.transactions` gains the filters `category` (a category id), `uncategorized` and `hidden`, applied in SQL where they can be. Search also matches the category name and the note.

### 2. Transactions list (`screen.transactions`)

- Fields as 05 §7: merchant (`title`, 1), amount (`value`, 2), category (`subtitle`, 3), date (`status`, 4), account (`meta`, 5), description (`meta`, 6). An uncategorised row shows `Uncategorized` styled `warn`; a transfer or excluded category is styled `muted`; a note shows as a mark beside the merchant; hidden copies show as `×2 of 3`.
- **Totals** (user requirements: budgeting must not count money that is only moved around, nor expenses that were reimbursed or refunded). The list ends with `total` rows: `Total` (every row shown whose category counts: expense, income and uncategorised), and, only when the list holds any, `Transfers (not counted)` and `Excluded (not counted)`. When the list is filtered to one category there is one total. Use the kind's counting helper from WP-17A.
- **Statement text toggle** (user requirement from gate G2: "a flag to display the non-normalized merchant field (toggle) so I can always check"). A screen action on the transactions list switches the Merchant column between the name as shown (manual, rule or normalised) and the source's own merchant text exactly as the file gave it (`merchantHint`, or the description for a source that gives none). It is a param of `screen.transactions` carried in `source`, so it survives reload, month navigation, sort and filter; the column label and the subtitle say which is shown; sorting by merchant sorts by what is shown. The action's label names what pressing it will show.
- **Search** matches the merchant both ways whichever is shown: the name as shown and the source's merchant text, as well as the description (WP-17 already does this in `BrowseService`; keep it, and test it through the screen in both toggle states).
- Subtitle and `source` carry the new filters; month, sort and filter survive each other as before.
- Actions: categorise (row), exclude (row), note (row), filter gains category, uncategorised and hidden. Keep one key per meaning across screens and list the table in the handoff note.

### 3. Transaction screen (`screen.transaction`)

The detail gains category (with where it came from: your decision, the rule's name or position, or none), the note, hidden copies, and the merchant with where it came from (your name, a rule, or cleaned up from the statement text) beside the raw statement text. A "Decisions" list shows the history of manual decisions, oldest first. Actions: categorise, exclude or include again, rename merchant, note, hide copies. An excluded transaction says so in the detail, with the reason (its category) and, under a manual decision, what the rules would otherwise have said. A pending or removed transaction offers none of them and says why.

### 4. Forms and changes

- `txn.categorize.form` / `txn.categorize`: a `choice` of active categories grouped by `grp` (group name as the option hint), with the likeliest first: the current category, then the categories most used for transactions with the same merchant hint, then the rest in category order; plus "No decision (leave it to the rules)". Submitting answers `reload` with a message naming the category.
- `txn.exclude.form` / `txn.exclude` (user requirement: "When an expense is excluded the category of exclusion should be specified"): a required `choice` of the active categories of kind `excluded` (the reason) and an optional note. Submitting sets the manual category to that reason (and the note when given) and answers `reload` with a message such as "Excluded: Reimbursed". For a transaction that a manual decision already excludes, the action reads "Include again" and clears the manual category, handing it back to the rules; when a rule excludes it, the form says which rule and offers the ordinary categorise form instead. With no active excluded category the form says to add one on the categories screen.
- `txn.merchant.form` / `txn.merchant`: a text field pre-filled with the current name; blank clears the manual name.
- `txn.note.form` / `txn.note`: text; blank clears.
- `txn.hide.form` / `txn.hide`: how many copies to hide (a `choice` from 0 to the count; for a single copy, hide or show), with a line saying hidden copies leave every list and total.
- `txn.filter.form` gains category (with "Any" and "Uncategorized") and a "Show hidden" toggle.
- Every refusal of `DecisionService` reaches the user as a `-32000` message or a field error, never `-32603`.
- All of them follow the form-then-change rule of 05: the method answers with its form when the call has no `values`.

### 5. Home

The home stats gain "Uncategorized" (a count, styled `warn` when above zero) and a screen action that opens the uncategorised transactions of the newest month.

## Tests

- Golden files for every screen and form above at the three sizes where layout content could differ, built on the WP-17 sample rules fixture so categories, a transfer category, an excluded transaction, a note, a hidden copy and a manual decision all appear; plus each refusal.
- Statement text toggle: the column shows the source text when on and the shown name when off; it survives month navigation, sort, filter and reload; a search for the shown name and a search for the source text each find the row in both states; golden files for both states.
- Totals: `Total` plus `Transfers` plus `Excluded` equals the sum of the rows shown; a list with neither transfers nor excluded rows has one total; hidden copies are left out; a category filter gives one total.
- Exclude: with a reason; without one (refused as a field error); include again; a rule-excluded transaction; no excluded category available.
- Each decision through the dispatcher changes the next screen and appends to the log; clearing hands the transaction back to the rules; a pending transaction refuses.
- The categorise form's option order for a transaction whose merchant has history.
- Filters: category, uncategorised, hidden, each combined with month navigation, sort and search; every `Screen.source` regenerates its screen; every action and submit `Call` binds.
- The terminal client's snapshots are regenerated (`scripts/dev/update-snapshots`); look at the transactions snapshots at 50, 80 and 140 columns and say in the handoff note whether the category column and the pinned totals read well.
- The architecture test still passes.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.

## Out of scope

Rules and categories screens and forms (WP-18B), budgets, splits, bulk categorise, any change to the client's code (if a screen cannot be drawn well, note it for the lead).

## Notes

- Where 05 or 03 does not say what a screen holds, the lists above decide; where neither does, choose, note it in the handoff, and let a golden file show it.
- Log lines carry ids and counts only.
- There are no size targets: aim for clean design and implementation.
