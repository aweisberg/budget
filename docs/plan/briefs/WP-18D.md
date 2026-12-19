# WP-18D: Paging: no list is cut short

Branch: `wp/18d-paging`.

## Goal

The user, 2026-12-08: "There should be no limits on any results it should just page through and do additional RPC calls to fetch more." Today the transactions list stops at 1,000 rows, a rule's transactions at a cap, and a rule preview shows the newest 20 matches. After this package every list is complete: the core answers a page and the call for the next, and the client fetches as the user scrolls.

## Read

- `CLAUDE.md`
- `docs/design/05-protocol.md` §4, §5.2 (the `more` call: the specification of this package), §8, §11
- `docs/design/07-tui.md` (scrolling, pinned header and totals, reload)
- Code: `TransactionsScreen`, `RuleScreen`, the rule preview screen, `BrowseService`, `Txns` (how a list is read and sorted), `budget.core.view` (`ListBlock`, `UiResult`, `ProtocolJson`), `MethodRegistry`; client: `budget_tui/views.py`, `app.py`, `controller.py`, the text mode in `cli.py`
- `docs/plan/handoff/WP-16A.md` (pinned rows and scrolling), `WP-21E.md` (test support)

## Deliver

### 1. Core
- `List.more` and the `rows` answer as 05 §5.2 says; one page size in one place; `screen.transactions.more`, `screen.rule.more`, `rule.preview.more`.
- A page is read from the database as a page (the query is bounded), in a total order: the list's sort, then a tie-break that makes it total. Totals and the status count come from their own aggregate query over everything found, not from loaded rows.
- The caps and their "Showing the first…" texts are gone. The rule preview lists every match.
- `more` params are the core's own: a client that changes them gets an invalid-params error, not a wrong page.

### 2. Client
- Fetches the next page when the cursor or the window comes within one window height of the last loaded row; `End` loads what is left (page by page) and goes to the last row; reload brings back the row the cursor was on.
- The pinned header and total rows of WP-16A are unchanged while rows arrive.
- Text mode follows `more` to the end.
- The status line shows `<loaded> of <n> loaded` while a list is incomplete.
- A failed `more` call leaves the loaded rows and shows the error like any other; the next scroll tries again.

## Tests

- Core: for every paging list on the samples and every sort, the pages put end to end equal the whole list read in one query (ids in order, no row twice, none missing), with a small page size given to the screen under test; totals of the first page equal the sums over all pages' rows.
- Golden cases for a first page with `more` and for a `more` answer, at one size each (rows do not depend on size beyond the fields: say if they do).
- Client: scrolling through a three-page list in the in-memory terminal; `End`; reload on page three keeps the row; a failing `more`; text mode prints every row.
- `scripts/e2e`: a step that reads a month's transactions in text mode and compares its row count with the status count.
- Keep the tests fast: small page sizes, the shared samples home.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.
5. `grep -rn "Showing the" core/src/main` finds nothing.

## Out of scope

The by-year views (WP-20A). The dashboard's short lists, which are summaries and say so.

## Notes

- If a list cannot be given a total order from what is stored, stop and ask; do not page by row number over an order that can tie.
- No size targets. No new dependencies. Report the slowest test classes you touched.
