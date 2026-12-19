# WP-28A: Looking ahead

Branch: `wp/28a-looking-ahead`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`, and do not run `scripts/check-real`, `scripts/propose-real` or `scripts/scrub-samples`.

## Goal

User, 2026-12-09: "I need to be able to project what I am likely to be able to spend at times in the future. So for example if I want to buy a computer or plan a vacation I need to know that I have saved up enough discretionary (or reduced future discretionary) spending by enough to account for it."

WP-28 gave discretionary for each month up to now. This package carries it forward twelve months. The design is the "Looking ahead" part of `docs/design/03-domain.md` §4.2; build that and nothing beside it.

## Read

- `CLAUDE.md`
- `docs/design/03-domain.md` §4.2; `05-protocol.md` (`screen.budget`, `ui.home`)
- `docs/plan/handoff/WP-28.md`
- The plan calculation and `BudgetService` as WP-28 left them; `view/screens/BudgetScreen`, `HomeScreen`

## Deliver

1. **The figures.** The pure calculation of WP-28 gains `adds`, `ahead` and `likely` for the months after the current one, and `usual`. The current month comes from the injected clock. No new stored thing.
2. **The screen.** `screen.ahead`: one row per month for the next twelve, with the month's total, what is budgeted, `adds`, `ahead` and `likely`; above them, what is left of discretionary now and the usual rate with the months it is the mean of. Opened from the budget screen and the dashboard by one key. Without a plan it says in one line how to set a total. Without a whole month of plan there is no `likely` column and one line says why.
3. **The dashboard** shows, under what is left of discretionary, `ahead` and `likely` for the month three months on, as one line.

4. **Words.** The screen uses the words of the budget screen as WP-28 left it: `Budget`, `Rolled over`, `Left`, `Discretionary left`. No new word for a figure that already has one.

## Tests

- The formulas, figure for figure, on the worked example of §4.2 carried forward with invented spending.
- A total entered for a later month changes `adds` from that month on and nothing before it; so does a budget entered for a later month.
- `usual` over six months, over fewer, and absent.
- The current month is the clock's: the same data on another date gives another first row.
- Golden cases and snapshots: the screen with a plan, with a young plan, without one.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.
5. In the handoff note: the slowest test classes, and anything of §4.2 that was unclear or wrong.

## Out of scope

Planned purchases, what-if amounts, anything stored. Spending over a date range (WP-29). Do not edit `docs/design/`.

## Notes

All amounts in tests, docs and the handoff note are invented. No new dependencies.
