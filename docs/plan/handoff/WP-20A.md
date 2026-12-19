# WP-20A handoff

Branch `wp/20a-annual`, from `main` at 79e616a.

## Done
- **The period through the main code** (first commit). The monthly screens are as they were but for the new
  `y` action: the 34 goldens that changed differ from `main`'s by that action alone (checked by taking it out
  of both and comparing), and their snapshots by the footer line.
  - `Period` (`budget.core.budget`): a calendar month or a calendar year, as a unit and its first month.
    `months()`, `plus`, `upTo(count)`, `holding(unit, month)`, `switched(newest)`.
  - `MonthlyTotals.over(category, range)` and `moneyInOver(range)`: the sum of a category's months.
    `BudgetReports.spending` takes the periods and sums each period's months from the one monthly query.
  - `SpendingReport` has `columns` (a period and the months of it the data covers), `monthsCovered()` and
    `perMonth(line)`; `Line.byMonth` is `byPeriod`.
  - `BudgetService.spending(List<Period>)` in place of `spending(MonthRange)`.
  - `BrowseService.TxnQuery` holds a `Period` in place of a month; its filter is the period's dates.
  - `Labels.moves` and `Labels.by` are the `[`, `]` and `y` actions of every screen of a period;
    `Labels.put` writes a period into params and refs (`month` or `year`); `Formatters.period`,
    `periodShort`, `monthSpan`.
  - `SpendingScreen` and `TransactionsScreen` build from a period. By year the report has `Per month` and
    a heading that names the months of a year covered in part.
  - `UiMethods.period(month, year)` reads a period from params and refs; `TxnsParams`, `TxnsMore`, `ListRef`
    and `SpendingParams` take `year` (`SpendingParams` also `by` and `years`).

- **Golden cases and pure tests** (second commit). `screen.spending.by-year.{compact,regular,wide}` and
  `.by-year.one` (2022 alone, covered in part); `screen.transactions.year.{compact,regular,wide}` (a card's
  2024, five rows a page) and `screen.transactions.year.more`; their snapshots. `PeriodTest` (pure): a
  period's months and moves, `MonthRange.overlap`, a report by year against the same report by month, what
  each year covers, `Per month` and its rounding. `FormattersTest`: the period's words.

- **The tests through the screens** (third commit). `ByYearScreensTest` (new, `rpc`, over a copy of the
  samples home, which it does not change):
  - every row of every year of the report (2022 to 2025) is the sum of its twelve months' cells on the
    monthly report, rows that are in no month of a year included;
  - the headings of the years covered in part, and `Total` and `Per month` of every row for four sets of
    columns: 36, 7, 17 and no months covered, the divisions done by the test;
  - the columns by size, the walk with `[` back to 2022, `y` both ways on both screens, the chart;
  - every row opens the list of its category in the newest year, whose one total is the row's amount;
  - the totals and the count of a year's list are the sums of its twelve months' lists, for every year and
    for all accounts and each account alone (one row a page, since totals are over the whole list);
  - a year's list keeps its filters, sort and merchant column, and its empty texts; what is refused.
  `PagingTest`: a year read 50 rows at a time is the year read in one, and its rows are its months' rows.

- **The client and the end-to-end test** (fourth commit). The client needed no change: the three keys are
  actions the core sends. `PeriodKeysTest` (`tui/tests/test_app.py`) presses `[`, `]` and `y` in the app's
  loop on five golden screens (the report by year twice, the report by month, a year's list, a month's
  list): each key sends the call the core wrote for it, the screen that answers takes the place of the one
  before, and between them every key is pressed on each of the four kinds of screen. The golden year list is
  now all accounts in 2023, so it has a year before and after. `scripts/e2e` has an eleventh step: the
  installed client against the real core goes to the report, `y`, `[`, Enter on a row, `y`.

- **Second pass, after the lead's review** (sixth commit). No behaviour change: no golden file, snapshot or
  test changed.
  - `SpendingReport` carries the `span` it was built with (null when nothing is imported).
    `SpendingScreen.build(report, asked)` takes it from there and has no `reach` parameter.
  - `SpendingReport.byYear()` is the one place that asks whether the columns are years; `build` and `cells`
    use it. `SpendingScreen.params` still looks at the unit of the period it is given: for the `y` action
    that period is of the other unit than the report, so the report's answer would be the wrong one there.
  - **Left as it was: `BudgetMethods.spending` reads `budgets.span()` itself** to choose the periods (the
    newest when none is named, and the first year that is a column). The periods must be known before the
    report is asked for, so one read would mean either `BudgetService.spending` taking a function from the
    span to the periods, or the choice moving into the service with the unit, the named period, the count
    and the clock's month as arguments. Both bend the service for the sake of a read, so neither is done.
    The screen uses the report's span only; the method's own read chooses periods and nothing else.

## Next
Nothing: every acceptance command passes (below). The lead's merge, and 05 §9's method table, which the
lead writes.

## Acceptance, after the last commit
- `scripts/check`: exit 0; pki 50, core 1680, server 107, tools 174, tui 232.
- `scripts/dev/update-golden`, `scripts/dev/update-snapshots`: unchanged.
- The golden files of `main`: of 560, 526 are byte-identical and 34 changed, all `screen.spending.*` or
  `screen.transactions.*` responses; each of those is `main`'s once its one action with key `y` is taken
  out. Sixteen new files (eight cases).
- `scripts/e2e`: exit 0, 11 steps.
- `git status --short`: empty.

## Slowest test classes touched
Of the core, in seconds, on the last full run: `ProtocolGoldenTest` 1.9 (eight more cases), `TxnScreensTest`
1.6, `PagingTest` 1.6 (the year a page at a time is 0.04 of it), `BudgetScreensTest` 0.9,
`ByYearScreensTest` 0.5 (new; its slowest test, 0.4, asks for 312 lists of one row), `BudgetServiceTest`
0.3, `BrowseClassifiedTest` 0.3, `SamplesBudgetTest` 0.07, `FormattersTest` 0.01, `PeriodTest` 0.001 (new,
pure). The slowest of the module are untouched: `RebuildServiceTest` 6.3, `SamplesPipelineTest` 2.8,
`ReparseServiceTest` 2.5. The client's suite is 232 tests in about 31 seconds, as before; `scripts/e2e`
gained about a second.

## Decisions
- **A year is the sum of its months by construction**: the report by year reads the same monthly query
  (`Allocations.monthly`) over the months its years hold and sums each category's months
  (`MonthlyTotals.over`). There is no query by year. The year's list is the month's list with other dates.
- **`y` from a year** goes to the year's last month, or to the last month with a transaction when the year
  holds it (`Period.switched`), on both screens.
- **A year before the first with a transaction is no column** of the by-year report, so a wide client with
  four years of data is not sent four empty years. The monthly report still shows months before the first.
- **`years` is 1 to 20** (`SpendingScreen.MOST_YEARS`), as `months` is 1 to 36.
- **`by`** is `"year"` or absent. `months` and `month` with `by: "year"`, and `years` or `year` without it,
  are refused as invalid params; so are `month` and `year` together on `screen.transactions`.
- **`y` on the transactions list comes after `Filter` and `Patterns`**, so an 80-column footer is as it was.
- **`Per month`** is the total divided by the months covered, to the nearest cent, half away from zero.
  The months covered are those of the columns from the first month with a transaction to the last
  (`SpendingReport.Column.covered`), whichever account they are on.
- **One signature, no monthly overloads.** `BudgetService.spending` and `TxnQuery` take periods only; the
  callers that mean months say `Period.of(month)`. `BudgetService.cell` and `month` stay monthly: budgets
  are monthly (03 §4.1).
- **The report with nothing imported** is as by month: the text, and by year the clock's year and the three
  before it in the subtitle.
- **New test class** `ByYearScreensTest` rather than more in `BudgetScreensTest` and `TxnScreensTest`: the
  properties are about both screens over the same years. It uses the shared samples home.

## Open questions
- `y` now has two meanings (03 §4.1 gives it to the year; the preview and the changes of a file use it for
  "yes"). No screen has both. `Labels`' key table says so.
- A year's list shows dates as a month's does, without the year (`Dec 31`). Right inside one year; said
  here in case a list ever spans more.
- A number with a fraction for `year` or `years` (`2024.5`) is read as the whole number before it, as it
  already is for `months` and `after`: the JSON mapping does that for every whole-number param. Not changed.
