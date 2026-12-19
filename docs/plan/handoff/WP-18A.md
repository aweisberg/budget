# WP-18A handoff

Branch `wp/18a-transaction-decisions`. Complete.

## Done
- **Read side.** `Txns.shown` (one query over `txn_current`, `txn_total`, the current override and `txn_class`)
  applies month, account, category, uncategorised and hidden in SQL; `Txns.summary` counts only transactions
  with a copy showing and how many of them have no category. `BrowseService.Txn` carries `copies` (of
  `txn_total`) and the note; `TxnQuery` carries the new filters and the statement text switch; search also
  matches category name and note; `TxnHistory` carries what the rules alone say (`ByRules`) and the manual
  edits (`Decided`); `categoryChoices` orders the category form.
- **Screens.** `TransactionsScreen` (category column, totals, statement text switch, filters, row actions),
  `TransactionScreen` (category and merchant with where they came from, note, hidden copies, Decisions list,
  actions), `HomeScreen` (Uncategorized stat and action), `TxnFilterForm` (category, show hidden).
- **Forms and changes.** `view.forms.TxnForms` and `rpc.TxnMethods`: `txn.categorize`, `txn.exclude`,
  `txn.merchant`, `txn.note`, `txn.hide`, each with its `.form` twin. `RpcMethod.of` replaces the private
  helper in `UiMethods`. `Core` builds the `CategoryService` and the `DecisionService`.
- **Fixture and golden files.** `ScreensFixture` seeds the categories, installs `SampleRules` and one more rule
  (redeemed points are Refunded), and makes nine decisions on the Citi card in August 2024, which is now the
  month of the main transactions cases. `ScreensFixture.small` (an invented Robinhood file with a pending row,
  the excluded categories archived) serves the pending and no-reason cases. No golden case changes anything:
  a change made by one case would show in every case after it, so the changes are tested in `TxnScreensTest`.
- **Tests.** `TxnScreensTest` drives every decision through the dispatcher on its own fixture (the statement
  text switch, the totals, exclude and include again, each form then its change, the option order, the three
  filters with month, sort and search, the refusals). `BrowseClassifiedTest`, `TxnClassesTest`,
  `DecisionServiceTest` and `FormattersTest` cover the read side under them.

## Acceptance
- `scripts/check`: five lines, all ok.
- `scripts/dev/update-golden`: "golden files unchanged"; `scripts/dev/update-snapshots`: "snapshots unchanged".
- `scripts/e2e`: ok.
- `git status --short` empty after the last commit.

## Next
- Nothing in this package. WP-18B (rules and categories screens) can link "Rule N" on the transaction screen to
  the rule, and the exclude form's "add one on the categories screen" to that screen.

## Action keys
| Key | Meaning | Screens |
| --- | --- | --- |
| `enter` | open the row (account's transactions, transaction, import report) | home, transactions, transaction, imports |
| `u` | import a file (`import.form`) | home, imports |
| `t` | all transactions | home |
| `i` | imports | home |
| `z` | uncategorized transactions of the newest month | home |
| `[` / `]` | previous / next month | transactions |
| `f` | filter (`txn.filter.form`) | transactions |
| `d` / `a` / `m` | sort by date / amount / merchant | transactions |
| `v` | merchant names or statement text | transactions |
| `c` | categorize (`txn.categorize.form`) | transactions (row), transaction |
| `x` | exclude (`txn.exclude.form`), or include again when excluded | transactions (row), transaction |
| `n` | note (`txn.note.form`) | transactions (row), transaction |
| `e` | rename the merchant (`txn.merchant.form`) | transaction |
| `h` | hide copies (`txn.hide.form`) | transaction |
| `s` | assign an account | import report (`needs_account`) |
| `w` | withdraw | import report (`accepted`) |

The table is also the class comment of `view.screens.Labels`.

## Decisions
Protocol (for 05 "Decided during the build"; none changes the envelope or a merge):
- `screen.transactions` params are now `month, account, category, uncategorized, hidden, q, sort,
  statement_text`. `category` is a category id (number); `category` with `uncategorized` is `-32602`; an unknown
  category is `-32000`. The filter form's `values` are `{account, category, q, hidden}`, where `category` is
  `""` (Any), `"uncategorized"` or an id as a string, and `hidden` is the toggle's boolean.
- `hidden: true` shows the transactions hidden whole as well as the others (it is not "only hidden"). Such a row
  is muted, reads `×0 of 1` and `$0.00`, and adds nothing to a total. Month navigation and the default month
  then also reach months that hold only hidden transactions.
- Home counts, the per-account counts and dates, and the Uncategorized stat leave out transactions hidden whole.
- `txn.exclude {ref, include: true}` is "Include again": without `values` it answers a confirmation with no
  fields, whose submit (empty `values`) clears the manual category. For a transaction that is not excluded it
  is refused (`-32000`). When a rule excludes the transaction, both `txn.exclude.form` and the include call
  answer the categorise form with two lines saying which rule excludes it; its submit is `txn.categorize`.
- Every `txn.*` method refuses a transaction that is unknown, removed or pending before showing a form
  (`DecisionService.requireDecidable`, the same check every edit makes).
- `txn.categorize` values `{category}`: an id as a string, or `""` for "No decision"; absent is the field error
  "Choose a category." A value that is not a number is `-32602`; `txn.hide` likewise.
- Every change answers `reload` with an info line ("Categorized as Groceries.", "Excluded: Reimbursed.",
  "Left to the rules: Card Payments.", "Renamed to …", "Note saved.", "1 of 2 copies hidden."); a rename, note
  or hide that changes nothing answers `reload` with "Nothing changed." and writes nothing.

Screens and forms:
- Totals: `Total` (strong), then `Transfers (not counted)` and `Excluded (not counted)` (muted) only when the
  list holds such rows. A list narrowed to one category has the one `Total`, whatever the category's kind; a
  list narrowed to uncategorised too.
- The note mark is `✎` (`TransactionsScreen.NOTE_MARK`), after the count mark: `Gagehimeleru Market ×1 of 2 ✎`.
- Statement text: the column title becomes "Statement text", the subtitle ends " · statement text", the status
  says "by statement text" under a merchant sort, and the action reads "Show statement text" or "Show merchant
  names". Count and note marks stay beside the text.
- Transaction screen: the first group holds merchant, amount, date, status, count, hidden (only when any),
  account, note; "Category" holds the category, "Excluded" (only for an excluded category: "Yes: left out of
  spending, income and budgets. Reason: X"), "Decided by" (Your decision / Rule N / Nothing: no rule gives it a
  category) and, under a manual decision, "The rules say"; "Merchant" holds "Name from" (Your name for it /
  Rule N / The statement text, cleaned up), "Statement text" and "Description". A rule reads `Rule 3`, or
  `Rule 3 “its note”` when it has a note (rules have no name; the position is what the rules screen will show).
- The Decisions list is left out when no decision was ever made. Each row says what that edit changed against
  the one before ("Category: Groceries", "Category left to the rules", "Note cleared", "Hidden: 1 copy").
- Pending and removed transactions offer only "Open import" and a line saying why.
- Categorise form: the options are the current category, then the categories most used for the other current
  transactions with the same merchant hint (the same description where the source gives no hint), then the rest
  in category order, then "No decision (leave it to the rules)" last, whose hint says what the rules give. The
  field starts on the current category; else on the first suggestion from history; else on "No decision".
- Exclude form: the note field starts empty and a blank note leaves an existing note alone. An exclusion with a
  note is two edits of `DecisionService` (category, then note), so two entries in the decision log.
- With no active excluded category the exclude form shows a warning line and an empty required choice; a
  submit comes back as the field error "Choose a reason."
- Rename: typing the name already shown, when there is no manual name, is "Nothing changed." rather than a
  manual name that pins the rule's or the cleaned-up name.
- Hide form: `Hide none` / `Hide 1 of 3` / `Hide all 3`; for a single copy `Show` / `Hide`. The screen action
  reads "Hide copies", "Hide" or "Show again".
- The filter form offers the active categories, and the one the list is narrowed to even when archived.
- Home's "Uncategorized" action opens `screen.transactions {uncategorized: true}`: the newest month of all
  accounts, as "All transactions" does.

Code:
- `BrowseService.range` and `Txns.summary` take whether hidden ones count.
- The include-again call is built in one place (`TransactionScreen.includeAgain`) with its params in a fixed
  order; `Map.of` with two entries made the golden files differ from run to run.

## Snapshots at 50, 80 and 140 columns
- **80 and 140**: the category column reads well beside the amount; `Uncategorized` is the widest value and
  sets the width. The three totals sit in the amount column directly under the rows, one line each. At 80 the
  description column is dropped and the account stays; at 140 all six fields show.
- **50**: each row takes two lines (merchant and amount, category and date), which reads well. Each pinned total
  also takes two lines, the second one blank, so three totals take five lines of the 22 and eight transactions
  stay visible. Readable, but a total could take one line in that layout (client change, not made).
- **50, subtitle**: the title line is cut at the width, so with an account filter " · statement text" and
  " · with hidden" fall off the end ("August 2024 · Citi Card · statement…"). There is no column header in the
  two-line layout either, so at 50 columns only the text itself says which is shown. A client change (wrap or
  shorten the title line) would fix it; not made.
- Forms: the categorise choice shows five options around the pick, so the suggestion and the first few are
  visible and the rest need typing or scrolling; the hint (group) follows the label. An empty choice reads
  "No option matches." under the warning line, which is acceptable.
- Footer: at 50 columns only the first actions fit (`enter`, `c`, `x`); the rest are in help.

## Open questions
- 05 §"Methods" lists `screen.transactions {month, account, category, uncategorized, q, sort}`: it should gain
  `hidden` and `statement_text`, and `txn.exclude`'s `include`. Not edited (design is the lead's).
- Should an exclusion with a note be one decision version? It needs a combined edit in `DecisionService`; left
  as two versions rather than widen the service.
- `ProtocolJson` says "no coercion of scalars", but Jackson still reads a JSON number into a `String` field
  (`"note": 7` is the note "7", `"category": 4` is category 4). Existing behaviour, harmless here; noted in
  case the design wants it refused.
- The filter cannot ask for "only hidden". Wanted?
