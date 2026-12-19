# WP-20A: Spending and transactions by year

Branch: `wp/20a-annual`.

## Goal

The user, 2026-12-08: "the monthly spending aggregation is great, keep it up, but I will also want an annual version." The monthly screens stay as they are. This package adds the same two things over a calendar year: the spending report with a column per year, and the transactions list of a year.

## Read

- `CLAUDE.md`
- `docs/design/03-domain.md` §4 (budget maths; "By year" is new and is the specification), §5.2 (the view rule)
- `docs/design/05-protocol.md` §8, §9, "Decided during the build (WP-20)"
- `docs/design/07-tui.md` (keys, the month navigation)
- Code: `budget.core.budget.MonthlyTotals` and what reads it, `SpendingScreen`, `TransactionsScreen`, `BrowseService`, `Txns`, the client's key handling for `[`, `]`
- `docs/design/03-domain.md` §5.5 (what counts and the kinds: the report has one total, spending, and lists transfers, excluded and money in apart; a list's total rows are by kind)
- `docs/plan/handoff/WP-20.md`, `WP-24.md`, `WP-18D.md`, `WP-21E.md`, `WP-24C.md`

## Deliver

- **Spending by year**: `screen.spending {by: "year", years, year}` as 03 §4 says: the rows of the monthly report, a column per calendar year, `Total` and `Per month`; a year the data covers in part says which months in its heading; 2, 4 or 8 years by client size; `[` and `]` move a year; `y` switches between month and year keeping the newest period.
- **Transactions of a year**: `screen.transactions {year}` in place of `month`, with the same filters (`uncategorized`, `payments`, `money_in` among them), sort, paging, kinds and totals, by the view rule; `[` and `]` move a year; `y` switches between a month and its year. A row of the by-year report opens the transactions of its category in the newest year shown.
- One period type (a month or a year) through the service and the screens, not a second copy of each query and screen: the monthly code takes a period.

## Tests

- For every sample year and every row of the report: the year's figure equals the sum of its twelve months' figures from the monthly report (a property over the samples, both read through the screens).
- For every sample year, every account view (all, each account): the year list's totals equal the sums of its months' list totals.
- `Per month` over a year covered in part divides by the months covered.
- Golden cases and snapshots at the three sizes for the by-year report and a year's transactions; the monthly goldens unchanged.
- Keys in the client: `y`, `[`, `]` on both screens.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit; the golden files of the monthly screens are byte-identical to `main`'s except for the new `y` action.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.

## Out of scope

Budgets by year. A cursor over cells.

## Notes

- No size targets. No new dependencies. Report the slowest test classes you touched.
