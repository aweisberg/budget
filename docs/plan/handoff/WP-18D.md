# WP-18D handoff

Branch `wp/18d-paging`, from `main` at 75be47f.

## Done
- **Core (first commit).** `ListBlock.more`, `UiResult.rows`, `Page` (`budget.core.app`, `Page.SIZE = 200`, the
  one constant), `Paging` (`budget.core.view.screens`: the name `<method>.more` and the `more` call of a list).
  - The transactions list is read from the database a page at a time (`Txns.page`, `LIMIT ? OFFSET ?`) in a
    total order (`Txns.Order`): what the sort names, then the date, newest first, then the place the ledger
    gives the transaction (the id of its first version), latest first. The search and the two sorts by text are
    done in SQL with a function `fold` that `Db` registers on its connection: Java's lower case, as before.
  - Totals and the status count come from one aggregate query over everything found (`Txns.sums`), summed by
    payment, card side and kind of category, and put together in `BrowseService.transactions(query, page)`.
  - `screen.transactions.more`, `screen.rule.more`, `rule.preview.more`, `config.apply.more`.
  - The caps and their texts are gone (see the list below).
- **Core tests.** `PagingTest` (new, on the shared samples home): every month in every sort, narrowed lists,
  every rule's transactions, two previews and a file's changes, each read a few rows at a time and compared as
  a whole screen with the same screen read in one page; a first page's totals against the test's own sums;
  changed `more` calls; a `more` past the end; the page of 200. `BrowseClassifiedTest`: ties and case beyond
  ASCII on invented rows. `RuleServiceTest`: a page of a preview and of a rule's uses. Test support:
  `Shown.rows()`, `ListView.more()`/`with(rows)`, `Screen.more()`, `Rpc.whole(screen)`,
  `ScreensFixture.paged(size)`.
- **Goldens.** New: `screen.transactions.paged`/`.more`, `screen.rule.paged`/`.more`, `rule.preview.more`,
  `config.apply.changes.paged`, `config.apply.more`. `rule.preview.many`, `.edit` and `.disabled` are now sent
  20 rows a page (a dispatcher of the fixture with that page size) and so are first pages with `more`; with
  the core's 200 they would hold 265, 136 and 83 rows. Rows do not depend on the client's size.

- **Client (second commit).**
  - `controller.py`: `take_rows` (the answer's rows after the list's last row that is no total, its `more`
    in place of the list's), `Controller.more(block)`, `load_rest()` (End), and `_catch_up` in the reload:
    pages are fetched until the cursor's row is back or as many rows are here as before. `request` is the one
    place a call's params get their merges and the client.
  - `views.py`: `Body.wanting` and `wanting(screen, …)` say which list to fetch more of: one whose lines end
    within one window height of the cursor row or of the window. `status_of` puts how many rows are loaded
    before the screen's status.
  - `app.py`: `fill()` before each draw; `End` calls `load_rest()` and then moves. Nothing is fetched while a
    form or the help is open. A `more` that fails leaves the rows and shows the error; the next key tries
    again, and the error goes when the page comes.
  - `cli.py`: `whole(call, client, result)` follows `more` to the end; `budget import` prints through it.
  - Tests: `PagingTest` in `test_controller.py` and in `test_app.py` (three pages in the in-memory terminal,
    `End`, reload on page three, a failing `more`, header and total while rows arrive), `StatusTest` in
    `test_views.py`, two in `test_main.py` (text mode prints every row; a page that does not come), one in
    `test_controller_golden.py` (each golden `more` request is what the client sends for a golden first page,
    and its answer is taken). The helper `pages(list, size)` in `test_controller.py` is shared by the three.
  - Snapshots: the harness answers a `more` call with its golden answer where one is on file and else with no
    rows, which ends the list. New: the three `*.paged` goldens, `rule.preview.many.first-page` (80 by 8: the
    status says `20 loaded so far`) and `screen.rule.paged.end`. Changed: `rule.preview.many`, `.edit`,
    `.disabled` (the heading, and at 50 columns the status).
- **`scripts/e2e`**: the step `text_mode_reads_every_row`, after the client browses: the browsed month in text
  mode has as many rows as its status counts; and, since no month of the samples reaches a page of 200, the
  preview of a rule that matches every charge is read in text mode too, in three calls or more, and every
  match is printed.

- **Second pass (three commits after the lead's review).**
  - A. `Txns.Shown` carries the transaction's `txn_class` row (`classification`): the three queries that read
    a `Shown` take it from the join `SHOWN` already makes, through `TxnClasses.map`. `BrowseService` no longer
    calls `classes.byKey` for a row of the transactions list, of a rule's uses or of a transaction's history.
    `BrowseService.transactions(query)` reads the rows alone (`rows`), and `transactions(query, page)` adds
    `totals`; so `BudgetService.cell` is one query for the month and pays for no sums, without a change there.
  - B. `is_list`, `has_more`, `unfinished` and `loaded` are in `protocol.py`, after the types. `views.py`
    imports neither `controller` nor anything that does; `controller.py`, `cli.py` and the two controller
    tests take them from `protocol`.
  - C. `BrowseService.ruleUses(long)` is gone; `RuleServiceTest` asks for `Page.WHOLE` through one helper.
    It was the only whole-list overload of this package that only tests called.
  - No test was added: the goldens, `PagingTest` and `BrowseClassifiedTest` pin the rows' categories and
    merchants, and they pass unchanged.

## Next
- Nothing.

## Caps found, and what became of each
| Where | What it was | Now |
| --- | --- | --- |
| `TransactionsScreen.CAP` (1,000), "Showing the first …" | the transactions list | pages; text gone |
| `RuleScreen` cap (the same 1,000), "Showing the newest …" | a rule's transactions | pages; text gone |
| `RulePreviewScreen.SAMPLE` (20), "The newest 20 of the …" | a preview's matches | pages, every match |
| `ConfigPlanScreen.SAMPLE` (20), "The newest 20 of the … that change" | the transactions a file changes | pages as `config.apply.more` (see Decisions) |
| `HomeScreen.most` (5, 8 or 12 by size), "The first N of M … Budget shows them all." | the dashboard's budgets | left: out of scope, a summary that says so |
| `SpendingScreen.MOST_MONTHS` (36) | how many month columns a request may ask for | left: a bound on a param, refused with a message, not a list cut short |
| `Excerpt.CONTEXT` (3 lines around a named line) | the import report's lines | left: context around what a check names, not a list |
| `RpcServer.MAX_BODY` (32 MiB) | request size | left: transport |
| `PatternsScreen` | not capped | left whole |
| client `layout.FIELD_MAX`, `views.BOX_MAX`, the footer's "as many as fit" | widths, and keys behind `?` | left: not results |

## Decisions
- **Paging is by row count** (`after` = rows already sent), over an order that cannot tie, as the brief's
  note allows. A page is "of the data as it is at that call" (05 §12).
- **A rule's transactions, a preview's matches and a file's changes are computed, not stored**: which rule
  acts on a transaction is worked out by the engine over every current transaction. Each call does that
  again, in the order newest first then the ledger's place, and cuts the page from the result. So for these
  three the query is not bounded; only the rows built and sent are. The transactions list is bounded in SQL.
- **`config.apply.more`**: 05 §12 names three lists; the list of transactions a file changes was a fourth
  that was cut short (20). 05 §5.2 says no list is cut short and §12 says the method is the screen's own with
  `.more`, so it pages by the same rule. Its `more` carries the file again, as the screen's `source` does.
- **A changed `more` call**: `after` must be a whole number of pages and at least one (`Pages.after`), the
  transactions list needs `month` and `sort`, a preview's values must check: otherwise invalid params
  (`InvalidParams`, a new exception of `rpc` that the dispatcher answers with −32602 and the param's name).
  A `more` whose own params were changed into those of another list that exists cannot be told from that
  list's `more`: the core keeps no state between calls.
- A preview's `more` for a rule that can no longer be saved (its category archived since) is a domain error
  with the message saving would give.
- The headings of the preview and of the file's changes are as they were when nothing was cut ("The
  transactions it matches", "The transactions that change").
- `Txns.Order.STATEMENT_TEXT` takes a hint for none when SQLite's `TRIM` leaves nothing (spaces); the screen
  shows the description when Java's `isBlank` says so (any white space). They differ only for a hint made of
  tabs or the like, and then only in where the row sorts.

## Open questions
None. The lead's answers to the three of the first pass:
1. The status stays `<n> loaded so far`, before the screen's own status. The list gets no count field; the
   brief's `<loaded> of <n> loaded` is withdrawn. The lead records it in 05 §12 and 07 §3.
2. `config.apply.more` is wanted; the lead adds it to 05 §12.
3. Recomputing a rule's transactions, a preview's matches and a file's changes at each call, and cutting the
   page from the result, is accepted as built.

Not asked, for the lead to judge: `RuleService.preview` and `ConfigApplyService` still read `classes.all`
beside `txns.shown`; with `Shown.classification` they could read it from the row. Left alone: outside the
three changes.

## Test time
- `scripts/check tui` before: 30.3 s, 29.8 s, 30.0 s (208 tests). After: 30.5 s, 31.2 s (227 tests).
- The tui classes touched, before to after: `test_views` 15.3 to 15.7 s (it draws every golden screen at forty
  sizes, and there are seven more goldens; `StatusTest` is 0.1 s of it), `test_app` 3.6 to 3.9 s (`PagingTest`
  0.3 s), `test_snapshots` 0.92 to 0.96 s, `test_controller_golden` 0.1 s, `test_controller` and `test_main`
  under 0.01 s.
- Core, slowest classes before (last full run on `main`): `RebuildServiceTest` 6.0 s, `SamplesPipelineTest`
  2.8, `ReparseServiceTest` 2.5, `SamplesPatternsTest` 1.7, `CategoryScreensTest` 1.6, `ProtocolGoldenTest`
  1.6, `TxnScreensTest` 1.4, `CardPaymentScreensTest` 1.4, `RuleScreensTest` 1.3.
- Core after: `RebuildServiceTest` 6.0, `SamplesPipelineTest` 2.8, `ReparseServiceTest` 2.5,
  `ProtocolGoldenTest` 1.7 (270 to 284 cases), `SamplesPatternsTest` 1.7, `PagingTest` 1.5 (new; 0.8 s of it
  is every month in every sort), `TxnScreensTest` 1.4, `RuleScreensTest` 1.2,
  `CardPaymentScreensTest` 1.2, `CategoryScreensTest` 1.2. `BrowseClassifiedTest` and `RuleServiceTest` are
  under 0.5 s each.

- Second pass: `scripts/check tui` 31.0 s. Core slowest: `RebuildServiceTest` 6.3, `SamplesPipelineTest` 2.8,
  `ReparseServiceTest` 2.6, `ProtocolGoldenTest` 1.8, `SamplesPatternsTest` 1.8, `PagingTest` 1.5,
  `TxnScreensTest` 1.4, `RuleScreensTest` 1.3: as before, within what two runs differ by.

## Acceptance
Run after the first pass and again after the second, with the same results:
- `scripts/check`: exit 0; pki 50, core 1633, server 107, tools 174, tui 227.
- `scripts/dev/update-golden`: "golden files unchanged". `scripts/dev/update-snapshots`: "snapshots unchanged".
- `scripts/e2e`: exit 0, "e2e: 10 steps, ok (8 files imported, 2849 transactions)".
- `git status --short`: empty.
- `grep -rn "Showing the" core/src/main`: nothing.
