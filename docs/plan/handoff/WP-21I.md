# WP-21I handoff

Branch `wp/21i-client-scripts-tools`, from `main` at 7f349ae. Done: the three core items carried in and items 1
to 9, each its own commit, and one more commit for the end-to-end test (under item 3).

## Times before (main at 7f349ae)

Measured on a quiet machine: `scripts/check` twice by the wall clock; the client's suite three times as
`scripts/check tui` runs it, with `--durations 0`, a class's time being the sum of its tests; the Java classes
from surefire's `Time elapsed` in the second `scripts/check`.

- `scripts/check`: 74.7 s, 71.3 s (pki 50, core 1915, server 108, tools 174, tui 285).
- The client's suite: 29.5 s, 28.9 s, 29.0 s for 285 tests.
- Slowest classes of the client (mean of three): `test_views.ShapeTest` 7.50, `test_app.ScrollTest` 3.21,
  `test_views.PinTest` 3.06, `test_snapshots.SnapshotTest` 1.43, `test_install.InstallTest` 1.18,
  `test_suggest.SuggestTest` 1.10, `test_app.FormTest` 0.79. The tests add up to 20 s; the other 9 s are the
  class set-ups, which the durations leave out: the two that make a PKI through `scripts/pki`.
- Slowest classes of the others:
  - pki (1.6 s in all): `HandshakeTest` 0.83, `PkiTest` 0.59, `MainTest` 0.10.
  - core (31.4 s): `SamplesPipelineTest` 2.97, `ReparseServiceTest` 2.26, `ProtocolGoldenTest` 2.19,
    `PagingTest` 1.98, `PeriodScreensTest` 1.74.
  - server (3.7 s): `CoreTest` 1.28, `CoreBackupTest` 1.00, `BackupSchedulerTest` 0.73, `RpcServerTest` 0.53.
  - tools (2.3 s): `CanaryHookTest` 0.76, `PkiGuardTest` 0.73, `BankExportGuardTest` 0.37, `SamplesTest` 0.11.

## Times after (the last commit)

Measured the same way.

- `scripts/check`: 57.8 s, 57.1 s (pki 50, core 1915, server 108, tools 171, tui 290). Before: 74.7 s, 71.3 s.
- The client's suite: 15.4 s, 15.2 s, 15.2 s for 290 tests. Before: 29.5 s, 28.9 s, 29.0 s for 285.
- Slowest classes of the client (mean of three), with the time before: `test_views.ShapeTest` 4.96 (7.50),
  `test_app.ScrollTest` 2.37 (3.21), `test_snapshots.SnapshotTest` 1.27 (1.43), `test_install.InstallTest` 1.15
  (1.18), `test_views.PinTest` 0.92 (3.06), `test_app.FormTest` 0.77 (0.79), `test_suggest.SuggestTest` 0.59
  (1.10, not touched: it starts processes and varies). The set-ups that made the PKI took 9 s and now take
  about 1 s (the suite's time less the sum of its tests).
- Slowest classes of the others, which this package did not set out to speed up:
  - pki (1.5 s in all): `HandshakeTest` 0.80, `PkiTest` 0.60, `MainTest` 0.10.
  - core (31.1 s): `SamplesPipelineTest` 2.92, `ReparseServiceTest` 2.35, `ProtocolGoldenTest` 2.20,
    `PagingTest` 1.90, `PeriodScreensTest` 1.70.
  - server (3.6 s): `CoreTest` 1.24, `BackupSchedulerTest` 0.78, `CoreBackupTest` 0.78, `RpcServerTest` 0.54.
  - tools (2.2 s): `PkiGuardTest` 0.81, `CanaryHookTest` 0.61, `BankExportGuardTest` 0.36, `SamplesTest` 0.11.
- What the client's time is now: drawing. A draw of a golden screen takes about 1.5 ms, the client lays a list
  out several times for one key (to fill, to draw, to page), and `ShapeTest` still makes 5,643 draws, 2,222 of
  them of the 101 screens that differ without their blocks, which are cheap. A
  faster layout is main code and was not in this package.

## Acceptance (after the last commit)
- `scripts/check`: exit 0; pki 50, core 1915, server 108, tools 171, tui 290.
- `scripts/dev/update-golden`: golden files unchanged. `scripts/dev/update-snapshots`: snapshots unchanged.
- `scripts/e2e`: 18 steps, ok. Also run, though not asked: `scripts/e2e-dist`, 10 steps, ok.
- `git status --short`: empty.
- Not run, as the brief says: `scripts/scrub-samples check`, `scripts/check-real`.

## Done
- **Carried in from the WP-21H review (core, one commit).**
  - `UiResult.said(text)` is the reload under a line saying what happened; the three `done(said)` and the five
    places that spelled it out use it.
  - `UiMethods.text(typed)` is the one reading of a typed field; `BudgetMethods`, `CategoryMethods` and
    `SearchValues` import it.
  - `Formatters.transactionsOrNo(n)` (`no transactions`, for inside a sentence) replaces the four copies.
    `RuleWords.transactionsOrNone` stays: it starts a cell with a capital.
  - Imports back in order in `ImportForms`, `ConfigApplyServiceTest` and `ReparseServiceTest` (the three files
    WP-21H left out of order).
  - `scripts/check core` 1915, golden files and snapshots unchanged.
- **1. A saved export is the owner's alone.** `App.save` makes the file with mode 0600 through `open`'s
  `opener`; it is still an exclusive create, so a file that was there is never opened and keeps its mode. One
  test, under a umask of 0, which fails without the change.
- **2. One connection (T1).** `rpc.Client` keeps its `HTTPSConnection` from call to call (`close()` ends it).
  How it tells whether a request may have reached the core:
  - *Before sending*, on a connection that answered an earlier call, it looks whether there is anything to read.
    No answer is awaited then, so something to read is the core closing the connection (the JDK's server closes
    one left idle for 30 seconds). That connection is dropped and the call goes out once on a new one, whatever
    the method: nothing was sent on the old one. This is the usual case, a key pressed after a pause.
  - *After sending*, a failure on a used connection cannot be told from a request that was handled and whose
    answer was lost. So only `screen.*`, `ui.*`, `*.form` and `*.more` are sent again, once, on a new
    connection (`rpc.READS`); anything else is reported. `system.hello`, `rule.preview` and `config.export`
    change nothing either but are not in the brief's list, so they are not sent again.
  - A failure on a new connection is reported at once, as before. A time-out on a used connection counts as a
    failure like any other, so a read then waits twice the 30 seconds before it reports.
  - Tests against the loopback server, which now keeps connections open (HTTP/1.1, a thread per connection):
    two calls on one connection; a write after the server closed the idle connection goes out once on a new
    one; a read that fails on a used connection is sent again and is reported when it fails twice; four calls
    that are not reads are sent once and reported; a failure on a new connection is sent once. Each was seen to
    fail with its part of the rule taken out.
  - `scripts/e2e` passes against the real core with it.
- **3. Small copies (T2, T3).** Both came out clean.
  - `protocol.cell_text(cell)` reads a cell; `views.text_of` cleans and strikes what it gives, and `cli.report`
    uses it as it is. On what the core sends nothing changes. On a cell that is malformed, text mode now does
    what the screen did: a cell that is null prints nothing instead of `None`, and a `text` that is no string is
    printed instead of failing.
  - `controller.cursor_rows(screen, select)` takes the kind of list to keep to, and `toggle_mark` asks it for
    the rows of `multi` lists.
  - `scripts/lib/e2e.py` read cells with `cli.text`, which this removed: the end-to-end test failed from this
    commit until the commit that points it at `protocol.cell_text` (the last code commit of the branch). I ran
    `scripts/check` after this item and `scripts/e2e` only at the end.
- **4. The tests draw what they need (T4, T7).** T4 held in part: WP-33 had already taken every golden off the
  grid of all sizes. A `subTest` turned out to cost next to nothing (3,780 draws took 2.76 s with it and 2.70 s
  without), so the time is the draws, and the saving is in drawing fewer. The hot loops now assert with a
  message. What remains, and why it is enough:
  - `ShapeTest.ANY`, 22 sizes where it was 40. Widths 1, 23, 24, 50, 59, 60, 80, 140: the least, either side of
    the box that takes the whole width under 24, either side of two-line records under 60, and the three the
    client's snapshots use. Heights 1, 3, 10, 24: one line under three rows, three rows with no body, a body
    most screens overflow, a whole terminal. The width decides what a line holds and the height how many lines
    there are; they meet where a narrow line makes more lines in a short terminal. So every width is drawn at
    10 and 24 rows, and every height at 1, 59 and 60 columns. Widths 7 and 10 went: nothing changes between 1
    and 23. 79/80 and 119/120 are not in it: the client draws the same either side, it only asks the core for
    another screen there.
  - Every golden result is still drawn at the three client sizes. The help over it is drawn once for each
    list of actions (80 of them among 164 screens): the help says a screen's actions and nothing else of it.
  - What is around a body is drawn once for each screen that differs without its blocks.
  - `PinTest.test_any_size_and_scroll`: widths 10, 59, 60 (80 draws as 60 does; 11 and 30 as 10); heights 3, 4,
    5, 6, 9 (no body line; a row; its total; its header; rows between); cursors on the first row, a later one,
    another list, none, a row that is gone; scrolls 0, 1, 12, 999. 900 draws where there were 3,780.
  - `ScrollTest.test_tiny_terminals_never_fail`: widths 10, 59, 60 and heights 3, 4, 6, 8, 9, which run from no
    body line to room for a two-line row under three totals and a header. 15 runs of 31 keys where there were 35.
  - `test_snapshots` makes one temporary folder for all its draws (T7).
  - Seconds, before and after: `ShapeTest` 7.5 to 5.0, `PinTest` 3.1 to 0.9, `ScrollTest` 3.2 to 2.4. The
    largest part left in `ShapeTest` is every golden at three sizes (1.9 s), which is the property itself.
- **5. One test support (T6).** `tui/tests/support.py` has:
  - the golden answers: `golden(name)`, `goldens()` (every `UiResult`), `drawable()` (those with a screen or a
    form) and `golden_pages()` (each `more` call on file with its answer), in place of `test_views.goldens`,
    `test_snapshots.drawable` and `golden_pages`, `test_controller_golden.ui_results`, `test_main.golden` and
    the six places that read a golden file by hand, `PeriodKeysTest` among them;
  - one scripted core, `Core(*script, otherwise=..., **by_method)`: the next of the script, then the answer for
    the method, then `otherwise`. It stands for `test_app.Core` (by method), `test_controller.FakeCall` and
    `test_main.Fake` (a script) and `test_controller_golden.Recorder` (one answer for everything). It always
    answers with a copy;
  - the builders `call`, `action`, `row`, `listing`, `screen`, `push`, `pages`, and the invented ledger that
    `test_views` and `test_app` both draw (`LIST`, `ledger`, `three_totals`, `TOTALS`, `LONG`, `WRAPPED`).
    `test_views.screen` is now two lines over `support.screen`. A row built by `row` says `Row <id>` and refers
    to `{"r": id}` everywhere, so five expected values in `test_controller` and `test_main` changed their
    spelling (`{"txn": ...}` to `{"r": ...}`, `t0` to `Row t0`); no assertion went.
  - No test module imports another any more, but `test_suggest`, which takes `run` from `test_main` and the
    rest from the support (two import lines; it is to be deleted).
- **6. The PKI is made once (T5, S2).** `support.pki()` makes the certificates on first use, once for the test
  process, in a temporary folder that goes when the process ends: a CA, a server certificate for localhost and
  one client through `devcore.make_pki`, and a second CA through `devcore.pki`. The tests import
  `scripts/lib/devcore.py` for that, so `pki` and `make_pki` are written once; a `Failure` from them skips the
  tests with its text, as a missing JDK did. `test_rpc` uses the folder as it is. `test_install` copies it and
  writes its own `pki.yaml` over the copy (the file names a second client that has no certificate, and a
  port). Four runs of `scripts/pki` where there were six.
- **7. Java set-up once (S4, S1).** `scripts/lib/java.sh` has `require_java NAME` (exports `JAVA_HOME`, or one
  line and status 1) and `maven_errors LOG` (the error lines up to the goal that failed, without Maven's advice,
  40 at most: the filter `check` had). `check`, `pki`, `scrub-samples`, `lib/real.sh` (so `check-real`) and
  `dev/update-golden` use both; `propose-real` is gone. `pki`, `scrub-samples` and `update-golden` used to print
  every `[ERROR]` line of a failed build, 20 or 40 of them; they now print the filtered ones.
  - `scripts/pki` keeps the classpath of its last build in `pki/target/run-classpath` and builds only when that
    file is missing or older than `pom.xml`, `pki/pom.xml` or anything under `pki/src/main`. Seen: 1.4 s with
    the build, 0.3 s without, and a build again with the file made old.
  - Not run by me, as the brief says: `scrub-samples` and `check-real`. Both pass `bash -n`, and the lines
    changed in them are the ones `check` and `update-golden` run.
  - `devcore.py` has its own lookup and filter in Python for the scripts written in Python; S4 names the shell
    scripts, so it stays.
- **8. Server tests (V1).** `CoreTest` captures the log with `LogCapture` and writes its configuration with
  `TestHome.writeConfig`, which has a second form taking the YAML for the two tests that change the example.
  `LogCapture` keeps messages without the logger's name, so one expected line lost its `budget.server.Core `
  prefix and another no longer cuts the name off; what the lines say is asserted as before.
- **9. The scrubber (W1 to W5).**
  - W1: `RowSelection`, `Scrubber.select`, `RowSelectionTest` (two tests) and
    `StopConditionTest.selectionReturningAForeignRowStops` are gone; `new Scrubber(allow)`. `Parsed.rows()` is
    the index of every data row, which `Scrubber` wrote out twice and `Samples` once.
  - W2: `Recompute.Totals.of` adds up the credits and the debits of some rows with `addExact`, for
    `Recompute.bofa` and for `Samples.bofaPreamble`. The behaviour change: a cut whose totals overflow now
    stops with `balances overflow` where it wrapped around. Nothing else of what is written changes: the same
    sums of the same cells.
  - W3: `ScrubException.selfCheck(...)` makes the stop of the leak check and puts `self check: ` before its
    text; `selfCheck()` says so, and `ScrubSamples.check` asks it. The messages are the same. Both leak tests
    assert it, and every stop for a fault of the input asserts that it is not one.
  - W4: `Fixtures.scrubber()` in the six classes; `Fixtures.Wrapped`, a mapping over another, for the three
    wrappers (now `leaky`, `unshifted`, `lettersKept`, each overriding what it changes); `KeyedRunTest` uses
    `SampleFixtures.US` and `ISO`.
  - W5 no longer holds: `RealHome` already builds its services with `Services.over`.
  - tools: 171 tests (174 less the three that were only about `RowSelection`).

## Next
Nothing.

## Decisions
- Item 2: a connection the core closed is told before sending, by looking for something to read; after sending
  it cannot be told, so only the brief's four kinds of call are sent again. A time-out is sent again like any
  other failure of a read, as the brief words it.
- Item 4: the sizes were cut by reasoning about where a layout changes (07 §3 and the constants of `layout.py`
  and `views.py`), not by measuring coverage. 79/80 and 119/120, which the brief names, are left out because
  the client draws the same either side of them.
- Item 5: one `Core` for the four scripted cores, with the script first and the answers by method after it,
  rather than two classes.
- Item 6: the PKI lives for the test process (`functools.cache`, removed at exit), not for a module.
- Item 9: a field on `ScrubException` rather than a subtype; the class stays final.

## Open questions
- `docs/design/08-testing.md` line 58 says "Recomputation runs after row selection, so cut-down files still
  pass their self-checks". There is no row selection any more; the cuts of `Samples` are what is cut down now.
  The line is the lead's to reword.
