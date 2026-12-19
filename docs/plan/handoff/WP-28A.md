# WP-28A handoff: looking ahead

Branch `wp/28a-looking-ahead`, from `main` at f0ad42a. All amounts here are invented.

## Before anything changed

- `scripts/check` on `main`: pki 50, core 1710, server 107, tools 174, tui 232; `scripts/e2e` 12 steps.
- Slowest classes of `core` (WP-28, three runs): `SamplesPipelineTest` 2.9 s, `ReparseServiceTest` 2.2 s,
  `ProtocolGoldenTest` 1.8 s, `SamplesPatternsTest` 1.7 s, `TxnScreensTest` 1.6 s.

## Done

### 1. The figures

- `BudgetCalculator.ahead(plan, rows, spent, spending, current, months)` returns `Ahead`: the current month,
  the month the plan begins in, the figures of discretionary in the current month, `Usual` (cents and the
  months it is the mean of) and a `Line` per month ahead (`total`, `budgeted`, `adds`, `ahead`, `likely`).
  It is made of what `months` already works out, over the six months before the current one to the last
  month ahead: `adds` is discretionary's target there, and nothing is computed a second way.
- Tests in `BudgetCalculatorTest`: the worked example from February, twelve months, figure for figure; that
  `ahead` is what `months` itself says discretionary has left when the months come with the budgets spent
  exactly and nothing else (from a month whose `month` budget was spent exactly); a later total and a later
  budget; `usual` over six months, two, one and none; December; no total in the current month.

### 2. The screen

- `BudgetService.ahead(current, months)`; `BudgetReports.ahead` shares with `months` how the categories,
  rows and totals become what the calculation takes (`Counted`).
- `screen.ahead` (no params), `AheadScreen`: title "Looking ahead", subtitle "from <the current month>".
  Stats `Discretionary left` (note "in <month>") and `Usually spent` (note "a month, the mean of Jan 2025
  to Apr 2025"). One line says what the columns are. The list has `Month`, `Total`, `Budgeted`, `Adds`,
  `At most` (the design's `ahead`) and `Likely`; fields `month`, `total`, `budgeted`, `adds`, `ahead`,
  `likely`. The rows open nothing. When narrow, `Budgeted` goes first, then `Total`.
- Opened by `a`, "Look ahead", from the budget screen and the dashboard; `b` on it opens the budget.
- A plan that began in the current month: no `Likely` column and no `Usually spent`, and a line: "The plan
  began in January 2025. Once a whole month of it is behind, a column says what is likely to be left at
  the rate discretionary is spent."
- No total in the current month: one line. Without a plan, "No month has a total yet. Open Budget and
  choose Set total ..."; with a plan that begins later, "The plan begins in January 2025. Until then there
  is nothing to look ahead from."
- Tests: `BudgetScreensTest` works each row out again from the month views and compares; the same data a
  month earlier gives another first row; the young plan; before the plan; no plan. Golden: `screen.ahead`
  in three sizes (May 2025, four whole months behind), `.young-plan` (January 2025), `.no-plan` (the empty
  fixture). Every `ui.home` and `screen.budget` golden file gained the action.

### 3. The dashboard

- Under its totals, in a month of the plan, one line from the same calculation three months on from the
  dashboard's month (`HomeScreen.AHEAD`): "Discretionary by the end of August 2025: at most $1,636,922.09,
  likely $1,432,082.96." Without a usual it ends after "at most". No line when the month has no total.
- Tests in `BudgetScreensTest`: the line is the third row of `screen.ahead`; a young plan; before the plan.
  Golden: `ui.home.newest-month` has the line.
- `scripts/e2e`, the plan step: opens `screen.ahead` by the budget screen's action and checks twelve rows,
  each with total 6,000.00, budgeted 100.00, adds 5,900.00, and `At most` rising by 5,900.00.

### 4. Second pass, 1: one current month

- `screen.ahead` and the dashboard's line look ahead from `BudgetMethods.current()` (05 §9: the clock's
  month, or the newest month with a transaction when that is earlier), the month the dashboard and a
  `screen.budget` without a month are of. `Discretionary left` is then the same figure on all three, and
  `usual` never counts a month whose export has not arrived.
- Test: the fixture's clock (months past the newest transaction) gives the same `screen.ahead`, node for
  node, as a clock in May 2025; a clock in April 2025 gives another first row.
- Golden: `screen.ahead` is now asked with the fixture's clock and did not change; `ui.home.newest-month`
  says "by the end of August 2025: at most $1,636,922.09, likely $1,432,082.96"; `ui.home.plan` became the
  same screen as `ui.home.newest-month` and is removed.

### 5. Second pass, 2: an overspent budget that gives back

- `ahead(F) = d_remaining(C) + Σ min(0, remaining(c, C)) over the budgets whose row in force in C keeps
  month + Σ adds + the January term`. A surplus of such a budget is not counted. `always` budgets are
  untouched. A `year` budget is only in the January term, with its sign, in December too, so it is not
  counted twice.
- Tests in `BudgetCalculatorTest`: from February with Groceries spent exactly, a surplus gives the same
  lines, 50 overspent lowers `ahead` and `likely` of every line by 50, Home Care (`always`) overspent
  changes nothing, Health (`year`) overspent changes nothing before January and January by what it has
  overspent in place of what it had left. `whatIsAheadIsWhatTheMonthsHaveLeft…` runs with Groceries spent
  exactly and overspent by 100 in the current month and equals the real calculation in both. The worked
  example from February has Groceries 50 overspent, so each of its lines is 50 lower than in the first pass.
- The screen's sentence: "Adds is the month's total less its budgets. At most is what discretionary would
  have left by the end of the month if nothing more were spent from it and each budget were spent in full;
  a budget already overspent in May 2025 counts against it. Likely is what would be left if discretionary
  is spent as it usually is." It names the current month, which need not be this month.
- `planned(...)` builds `Spent` once.
- Golden: the four `screen.ahead` cases changed in that sentence only; no figure moved, since nothing is
  overspent in the fixture's May 2025.

## Slowest test classes (mean of three runs of `scripts/check core`; one of `server`)

- core, 1724 tests, 26.6 s in all: `SamplesPipelineTest` 2.9 s, `ReparseServiceTest` 2.3 s,
  `ProtocolGoldenTest` 1.9 s, `SamplesPatternsTest` 1.7 s, `TxnScreensTest` 1.6 s, `PagingTest` 1.5 s.
  None moved by more than 0.1 s. The new tests use the shared samples fixture and build nothing.
- server: `CoreTest` 1.2 s, `CoreBackupTest` 0.9 s, `BackupSchedulerTest` 0.7 s.

## Next

- Nothing. For the lead: `screen.ahead` and the dashboard's line are not in 05 §9 yet, and the formula of
  `ahead` in 03 §4.2 has not the overspent term.

## Decisions

1. `usual` is rounded to the nearest cent (half up) and `likely(F)` is `ahead(F)` less that rounded figure
   times the months, so that what the screen shows adds up.
2. "The budgets whose keeps is year" are those whose row in force in the current month keeps for the year.
3. With no total in the current month (no plan, or a plan that begins later) there are no lines: there is no
   `d_remaining(C)` to start from.
4. The current month is the dashboard's (second pass; it was the clock's in the first).
5. Words: `Adds` is a new word for a figure the budget screen shows as the `Budget` of the `Discretionary`
   row; `ahead` is `At most` on screen, as the design calls it "the most there can be". Both are one
   string each in `AheadScreen` if other words are wanted.

## Open questions (03 §4.2, Looking ahead)

1. **What a `month` budget has left in the current month is in no figure.** The calculation gives it to
   discretionary when the month ends; `ahead` is `d_remaining(C)` and what the later months add, as the
   formula says, so it is neither there nor in a later month. That is right while the month is under way
   (the budget will be spent) and understates or overstates once it is over: `ahead` then differs from
   what the next month's budget screen will say by what the `month` budgets had left or overspent.
   **Answered in the second pass: what is overspent counts against `ahead`, a surplus does not.**
3. **Months without their export yet.** With the clock in December and nothing imported after October,
   `d_remaining(C)` has not November's spending in it and `usual` counts November as a month in which
   nothing was spent, so `likely` is too high; the dashboard is then of October and its `Discretionary
   left` is another figure than this screen's (which is why the screen's says "in December 2026"). Looking
   ahead from the dashboard's month would avoid both, and question 1 would then be about a month that is
   over. **Answered in the second pass: the current month is the dashboard's.**
2. **Budgets that give back at another time.** A budget that ends in a month ahead, or whose `keeps`
   changes there, gives back to discretionary in that month in the real calculation; the formula knows only
   `year` budgets in the next January. Built as the formula says. **Accepted as built.**
