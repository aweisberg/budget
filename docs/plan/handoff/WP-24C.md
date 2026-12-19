# WP-24C handoff

Branch `wp/24c-spending-kinds`, from `main` at 44e20bf.

## Done
- **Main code of the core** (first commit).
  - `Classification.Source.MONEY_IN`; `Classifier` takes the account's type and gives it to a credit that
    nothing gives a category on an account that is no credit card. `Categorizer` passes the type.
  - `Kind` (`budget.core.classify`): the one place that says what a transaction is, from the source, the kind
    of the category and the sign. `CategoryKind.INCOME` no longer counts.
  - `V004__money_in.sql`: the check, the rows marked, and `allocation` without money in.
  - `Txns.SHOWN`: `uncategorized` is `source = 'none'`. `Txns.sums` groups by what decides the kind;
    `BrowseService.TxnTotals` is `counted` and the rest by `Kind`.
  - `MonthlyTotals` carries the money in without a category by month (its own query in `Allocations`);
    `MonthView` and `SpendingReport` have `moneyIn` and no income or net.
  - Screens: the `Kind` column and item, the four styles, `Money in (not counted)`, the budget and spending
    screens without income and net, the exclude form's line.
  - `StructuralCategory`: only the tax payment and the transfer are left.
- **The core's tests, green (1656), and the goldens** (second and third commit).
  - `SpendingRuleTest` (new, `rpc`): the rule from first principles. Over the samples home without rules,
    for all 36 months, over all accounts and for each of the four alone, the test's own sum of the current
    transactions is the list's `Total`; over all accounts it is the budget screen's spending and the report's
    column. The sum reads `txn_current`, `account.type` and `txn_class.paid_account` and nothing else. Checked
    by hand that it fails when `Kind.MONEY_IN` or `Kind.REFUND` is made to count the other way.
  - `KindTest` (new, pure): the design's table row by row, then every case the classifier can give.
  - `ClassifierTest`: money in on every account type, and what comes before it.
  - `MoneyInTest` (new, `app`): a schema-3 database opens as a recompute leaves it, with every transaction
    of its kind; on the samples a checking credit is money in, a refund that reduces its category under an
    expense category, money in again under an income category and once the decision is cleared, and a refund
    under a rule.
  - `SchemaThree` (new test support) and `V004MigrationTest`; `V003MigrationTest` stops at version 3.
  - `KindScreensTest` (new) over `ScreensFixture.kinds`, an invented month with every kind on checking and
    on a card: the words, the styles, and which total each row is in.
  - `ScreensFixture.unruled` opens a copy of `SamplesHome`'s imported home, so the samples without rules
    are built once for `app` and `rpc`.
  - `Shown.Screen.totals()` and `spending()` replace the copies of that helper in two test classes.
  - Golden cases appended: `screen.transactions.kinds.{compact,regular,wide}` (checking), `.kinds.card`,
    `.kinds.all`, `screen.budget.kinds`, `screen.transaction.money-in`, `txn.categorize.form.money-in`.
    77 existing goldens changed: the `Kind` column, the styles, no income or net, the `Money in` section,
    the exclude form's line, the patterns without money in.

- **The client and the snapshots** (fourth commit). `protocol.Style` has the four kinds; `term.STYLES` gives
  each its colour and nothing without colours; `Look.beside` is what is drawn with the colour (bold, for
  `money_in`), and `Look.drawn(colours)` is the one place that chooses. `LooksTest`: every style has a look,
  the four kinds with and without colours, the others unchanged, and a style the client does not know is
  normal, in `style_of` and in a drawn list. Eight new snapshots, 72 changed.

- **`check-real` item `8 kinds`** (fifth commit): on the home with no rule, for each account how many current
  transactions are of each kind (`RealHome.kinds`, from `txn_class` through `Kind.of`). It fails if a credit
  on an account that is no card counts as spending, or a card credit that the core calls no payment does
  not. `counts` is now the ninth test.

- **Second pass: the `No category` money-in row opens what it totals** (sixth commit).
  - `screen.transactions` takes `money_in: true`, the third of the family with `uncategorized` and
    `payments`: the transactions whose `txn_class.source` is `money_in`. It excludes the other two and
    `category`, has the one `Total`, the subtitle ` · Money in`, the empty text `Nothing in <month> is money
    in.`, and is carried by the sort, month, search and `more` calls. `ListRef` takes `money_in` beside
    `uncategorized`.
  - The filter form's category choice offers `Money in` after `Uncategorized` and `Card payments`.
  - The `No category` row of the budget screen and of the spending report has the ref `{money_in, month}`.
  - `NoCategory` (`budget.core.classify`): see the decision below.
  - Tests: `KindScreensTest` (the list on checking and over all accounts, its total, the card's empty text,
    the form's value, the sort, a page at a time, and the two rows that open it); `BudgetScreensTest` checks
    the money-in row like every other (`narrowing` is gone; `behind` reads the tables for it through
    `ScreensFixture.moneyIn`); `TxnScreensTest` (the total and the empty text on the golden fixture, the walk
    through checking's twelve months, the form's option and submit, four refused calls); `AllocationsTest`
    (the store's filter for each of the three). Golden case `screen.transactions.kinds.money-in`; the four
    budget and spending goldens with the row gained its ref, the three filter-form goldens the option.

## Next
Nothing: every acceptance command passes (below). The lead's review and merge. The lead records `money_in`
in 05 and 03 after the merge.

## Acceptance, after the last commit
- `scripts/check`: exit 0; pki 50, core 1658, server 107, tools 174, tui 231.
- `scripts/dev/update-golden`, `scripts/dev/update-snapshots`: unchanged.
- `scripts/e2e`: exit 0, 10 steps.
- `scripts/check-real`: exit 0, nine items ok. Item 8 found no credit on an account that is no card that
  counts as spending, and no card credit that is no payment and does not count; its four lines are counts by
  kind for each account (in the final report, not here).
- `scripts/propose-real`: exit 0; it prints counts only (in the final report, not here).
- `git status --short`: empty.

## Slowest test classes touched
Of the core, in seconds, on the last full run: `ProtocolGoldenTest` 1.8 (one more fixture, nine more
cases), `SamplesPatternsTest` 1.7, `TxnScreensTest` 1.6, `PagingTest` 1.5, `CategoryScreensTest` 1.2,
`SpendingRuleTest` 1.1 (new: 180 lists, 36 budget screens and a report over a copy of the shared samples
home), `CardPaymentScreensTest` 1.1, `BudgetScreensTest` 0.8, `BrowseClassifiedTest` 0.3, `MoneyInTest` 0.2,
`KindScreensTest` 0.06, `AllocationsTest` 0.04, `V004MigrationTest` 0.02. The second pass moved none of them.
The slowest of the module are untouched: `RebuildServiceTest` 6.3, `SamplesPipelineTest` 2.8,
`ReparseServiceTest` 2.5. The client's suite is 231 tests in about 30 seconds, as before.

## Decisions
- **`allocation` leaves money in out**, as it leaves payments out, so every report that reads it is right by
  construction. The money in that has no category is read by its own query (`Allocations.monthly`) and
  carried in `MonthlyTotals`.
- **`V004` marks the rows by the classifier's rule in SQL**, so a migrated database is right before any
  recompute; `MoneyInTest` shows a recompute then changes nothing.
- **The category cell of the transactions list is plain for every row**, not only for `Uncategorized`: colour
  in that list means kind. A payment that does not count used to be muted there; now its kind and amount are
  in the `payment` style whether it counts in the view or not, and the total rows say what was counted.
- **The `Kind` column** is after `Amount`, role `meta`, priority 5, after the date's 4; a total row's label
  and amount are in its kind's style. With priority 3 the client showed `Kind` at 80 columns only beside
  short merchant names and then without the date, and beside long names dropped it (its rule drops a `meta`
  field for a cut title, 07 §3) and showed neither. With 5 an 80-column list is as it was, with the amount
  in its kind's colour, and `Kind` joins from about 90 to 120 columns. See the open question.
- **The client's test of a wide list** is at 160 columns, not 140: with a seventh column the description is
  dropped at 140 beside a long merchant name, as the fitting rule says.
- **A money-in row's category** says `Money in`; on the other screens (`Labels.category`) it is muted like
  `Card payment`.
- **The budget screen and the report** list money in under the heading `Money in`: the income categories,
  then `No category` (row id `money_in`). That row opens the list narrowed to `money_in` for its month, so
  every row of both screens opens a list whose total is its amount.
- **One value for "no category, and why"** (item 4 of the second pass). `TxnQuery` and `Txns.Filter` hold
  one `NoCategory` (`UNCATEGORIZED`, `PAYMENTS`, `MONEY_IN`; null when not narrowing) in place of the
  booleans. Each names the `txn_class.source` it means, so the store's `WHERE` is one `source = ?`, the
  three cannot be set together, and the subtitle, the empty text, the params and the form's values are each
  one `switch` that the compiler keeps complete. The wire is unchanged: three flags, written and read through
  `TransactionsScreen.param`, and `UiMethods.TxnsParams` refuses more than one. `Txns.SHOWN` lost its
  `payment` column, which only the old filter read.
- **Rule previews and file plans** show `Money in → Groceries` where a rule or a decision gives money in a
  category, so their effects carry whether a transaction is money in before and after.
- **The dashboard** only loses `Income` and `Net`.
- **Patterns fixture**: `ScreensFixture.PATTERNED`'s tax refund became a tax payment, so the fixture still
  has a row for each suggestion that is left.

## Where "everything else follows from §1" did not
- `BudgetReports` had to learn the third list (money in) because income categories used to be summed into
  `income`; that sum and `net` are gone from `MonthView.Summary` and `SpendingReport`.
- The category form's words about income, the exclude and include-again forms, and the "what counts" message
  after a kind change had their own wording about income.

## Deleted
- `MonthView.Summary.income` and `net()`, `SpendingReport.income`, `incomeTotal` and `net`, and the `Income`
  and `Net` stats and rows of the budget screen, the report and the dashboard.
- `StructuralCategory.SALARY`, `INTEREST`, `PAYROLL_TYPES`, `INTEREST_WORDS`, `RECURRING_MONTHS`, the tax
  refund type and the use of a pattern's direction.
- `BrowseService.TxnTotals.payments` (the payments are one of the kinds), `Labels.PAYMENTS_NOT_COUNTED`.

## Open questions
None. The lead answered the two of the first pass:
- **`Kind` at 80 columns**: it stays a `meta` field at priority 5; the amount's colour carries the kind at
  every width. The client's wide-list test at 160 columns is accepted.
- **A payment that comes back to checking** follows 03 §5.2, as built: in checking's own view such a credit
  reduces spending. The lead adds the words to 03. The samples hold none (`SpendingRuleTest` asserts so).
