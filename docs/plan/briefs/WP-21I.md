# WP-21I: Client, scripts, server and tools clean-up

Branch: `wp/21i-client-scripts-tools`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`, and do not run `scripts/check-real`, `scripts/propose-real` or `scripts/scrub-samples` in any form.

## Goal

The last of the full review's findings: the client's tests draw far more screens than they need and repeat their scaffolding, the scripts repeat their Java set-up, and the tools and server tests have a few copies. Say each thing once and make the client's tests fast. **No behaviour changes** but the three named in items 1, 2 and 9.

## Read

- `CLAUDE.md` (the test rule; Python 3.15, standard library only)
- `docs/plan/review-2026-12-08.md`: findings T1 to T7, S1, S2, S4, V1, V3, W1 to W5, and "Found while reviewing WP-21D"
- `docs/design/07-tui.md`, `docs/design/06-security.md` §3 (what the client keeps on disk)
- `tui/` (all of it), `scripts/` (all of it), `server/src/test/`, `tools/src/` (scrub and its tests)
- `docs/plan/handoff/WP-15A.md`, `WP-16.md`, `WP-21E.md`

The findings are of 2026-12-08 and the code has moved since. Where a finding no longer holds, say so in the handoff note and skip it; where the same thing has appeared again in newer code, it is in scope.

## Deliver

### Client
1. **A saved export is the owner's alone.** `app.save` writes a downloaded file with the default mode; it holds rules and notes. Create it owner-only (0600), never widening a file that exists. One test.
2. **One connection (T1).** `rpc.Client` opens a TLS connection for every call. Keep one open and use it again; when a call fails on a connection that was used before, connect once more and try once more, and only then report. A request is never sent twice when the first may have reached the core and it is not a read: say in the handoff note how you tell, and if you cannot tell cleanly, retry only `screen.*`, `ui.*` and `*.form`/`*.more` calls. Tests against the loopback server the tests already start.
3. **Small copies (T2, T3).** `cli` and `views` read cells their own ways; `controller.toggle_mark` repeats `cursor_rows`' filter. Once each, if it comes out clean.
4. **The tests draw what they need (T4, T7).** `ShapeTest`, `PinTest` and `ScrollTest` draw every golden at a grid of sizes, each in a `subTest`, and `test_snapshots.draw` makes a temporary folder per draw. Keep the properties and cut the grid to the sizes where layout changes (the boundaries between compact, regular and wide, the smallest and one large), and assert with a message instead of a `subTest` in the hot loops. Say in the handoff note which sizes remain and why they are enough.
5. **One test support (T6).** The golden loader is defined three or four times, the scripted core four times, the screen, row and action builders twice. One `tests/support.py`; `PeriodKeysTest` and the newer classes use it too.
6. **The PKI is made once (T5, S2).** `test_rpc` and `test_install` each make a PKI through `scripts/pki`, which runs Maven on every call. Make it once for the client's test run, and share the `pki(...)` and `make_pki` helpers with `scripts/lib/devcore.py` rather than copying them.

### Scripts
7. **Java set-up once (S4, S1).** `scripts/check`, `check-real`, `scrub-samples`, `propose-real`, `pki` and `dev/update-golden` each repeat the `JAVA_HOME` lookup and the Maven error filter: one `scripts/lib/java.sh`, as `python.sh` is for Python. `scripts/pki` skips its build when the classes are newer than the sources.

### Server and tools
8. **Server tests (V1).** `CoreTest` has its own log handler and `writeConfig` where `LogCapture` and `TestHome.writeConfig` exist. Use them.
9. **The scrubber (W1 to W5).**
   - `RowSelection`: every caller passes `RowSelection.all()` since the samples hold every row. Remove the seam, `Scrubber.select` and the tests that are only about it.
   - `Samples.bofaPreamble` sums again what `Recompute.bofa` computed: once, with the exact arithmetic.
   - `ScrubSamples.check` tells a leak-check stop from another by `getMessage().contains("self check")`: a subtype or a field on the exception.
   - The three delegating `Mapping` wrappers in the tests, `new Scrubber(AllowList.standard(), ...)` in six classes and the date formatters declared twice: once each in the test support.

Each numbered item is its own commit.

## Tests

- Every existing test keeps its assertions, but for the tests that are only about `RowSelection`.
- In the handoff note: the client's test time and `scripts/check`'s wall time before and after, and the slowest test classes of each module.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `scripts/scrub-samples check` is **not** yours to run (it reads the real exports); the lead runs it and `scripts/check-real` before merging.
5. `git status --short` is empty afterwards.

## Out of scope

`CursesTerm` tests. `budget export` and `budget apply FILE` on the command line. A test-jar for the PKI's test fixture (V3 stays as it is). Anything in `core`.

## Notes

- Nothing a script or a test does may touch `~/budget-secrets`, `~/.local`, `~/Budget` or `~/Library`; temporary folders outside the repo only.
- The committed `samples/` must not change: item 9 changes how the scrubber is built, not what it writes. The lead checks that with `scripts/scrub-samples check`.
- No size targets. No new dependencies.
