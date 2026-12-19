# WP-21E: Core test support: each samples home once, one RPC test client

Branch: `wp/21e-core-test-support`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`. Every test uses a temporary home outside the repo.

## Goal

The core's tests are correct and thorough, and they repeat themselves: the same samples are imported into a fresh database about thirty times a run, five screens test classes each declare the same dozen helpers, and "the committed samples of a format" is loaded by hand in a dozen places. Make the test code say each thing once and build each expensive fixture once. **No assertion is lost or weakened, and no main code changes** except the one constant named in §4.

## Read

- `CLAUDE.md` (the test rule: DRY and fast)
- `docs/plan/review-2026-12-08.md`: findings RT1, RT2, RT3, RT4, RT6, AT1, AT2, L1, C1, L2, C2, RT5, AT3, and the test times at its top
- `docs/design/08-testing.md`
- `core/src/test/java/budget/core/rpc/` (all of it), `core/src/test/java/budget/core/app/Pipeline.java`, `SampleRules.java`, `FixedCiti.java`, the `Samples*Test` classes, `ReparseServiceTest`, `RebuildServiceTest`
- `docs/plan/handoff/WP-21C.md`, "Second pass" item 4 (what was already shared: `Pipeline.onCopyOf`, `FixedCiti.registry`, the rebuild history built once)

## State of the repo

- `ScreensFixture.samples(dir)` builds one scripted home (rules, five sample files, three offered files, a withdrawal, decisions, budgets). It is called once per class by `ProtocolGoldenTest`, `ScreensTest`, `CategoryScreensTest`, `RuleScreensTest`, `TxnScreensTest`, `BudgetScreensTest`, and again by every test that writes (about 22 of them): about 28 builds, 7 to 8 of the core's 23 seconds.
- A second home, "the accounts, the default categories and both cuts of all four sample formats", is written out as a loop in `SamplesClassifyTest`, `SamplesBudgetTest` (in `@BeforeEach`), `SamplesConfigTest` (twice per test), and with variations in `ReparseServiceTest.theSamplesReadAgain…` and `RebuildServiceTest.history`.
- `Pipeline.onCopyOf(from, to)` opens a pipeline over a copy of a closed home; `RebuildServiceTest` already builds its history once per class and works on copies.
- Surefire runs the module's tests in one JVM.

## Deliver

### 1. Each samples home is built at most once per test run (RT1, AT1)

- A home that several classes use is built once for the whole JVM, closed, and kept until the JVM ends. A class that only reads opens it as it is (find out whether two open `Db`s on one file are safe for readers here, or give each reading class its own copy: a copy is a few file copies, a build is a few hundred milliseconds of imports). A test that writes gets its own copy with the clock at the same instant. The temporary folder is removed when the run ends.
- The screens home and the samples home may share a base (accounts, default categories, imports) if that comes out simpler; they need not. What must hold: every sequence of sample imports exists in exactly one place in test code, and nothing is imported twice in a run except where a test is about importing.
- `RebuildServiceTest.history` and `ReparseServiceTest.theSamplesReadAgain…` build histories of their own on purpose (import order and outcomes are what they test). Leave their content; let them use the shared helpers for accounts, sample bytes and formats.
- Golden files and client snapshots must not change: the homes hold what they held.

### 2. One RPC test client (RT2, RT3, RT4)

- `BudgetScreensTest`, `CategoryScreensTest`, `RuleScreensTest`, `TxnScreensTest` and `ConfigScreensTest` each declare the same helpers (`send`, `said`, `form`, `errors`, `filled`, `options`, `lines`, `list`, `row`, `column`, `id`, and in `ConfigScreensTest` again the `rpc`/`result`/`follow`/`action` that `ScreensTest` has). One test-support client over a dispatcher (call a method, follow an action, send a form) and one view over a result (what was said, the form with its errors and filled values, the list as rows whose cells are read by field name: `BudgetScreensTest.Line` is the model) replace them.
- Request params are concatenated, hand-escaped JSON strings throughout (`"\"ref\": {\"txn\": \"" + key + "\"}"`). Build them from values (a `Map`, or a small builder) and let Jackson write the JSON.
- `Demo.method` and `Demo.Body` repeat `RpcMethod.of`: use it.

### 3. Counts that need no hand edit (RT6)

`ProtocolGoldenTest` has `RESULTS = 8 + 187` and `assertEquals(87, n)`-style literals that must be edited with every new golden case, and `ScreenCases.cases(...)` is rebuilt (queries and an export each time) for each of its six uses in a run. Compute the cases once per run, and assert relations that stay true when a case is added (every case has its pair on disk and no file is left over; every registered method has a case) instead of totals.

### 4. Samples and formats said once (L1, C1, AT2, L2)

- One test-support helper gives the committed samples of a format: the paths, the bytes, the sha256 where a test needs it. It replaces the hand-written `Path.of(System.getProperty("budget.repo.root"), "samples", …)` in the four parser tests, `FormatDetectionTest`, `LedgerSamplesTest`, `MerchantNormalizerTest`, `SuggestedConditionTest`, `SamplesPipelineTest`, `Pipeline.sample` and `ScreensFixture`.
- The list of the four formats is spelled out in a dozen test files, in `server` `Core` and in `tools` `RealDataTest`. Give the core one place for it in main code (for example a factory beside `FormatRegistry`), use it in `Core`, `RealDataTest`/`RealHome`, `Pipeline`, `ScreensFixture`, `FixedCiti` and the tests. This is the only main-code change of the package.
- The samples are frozen fixtures: many tests pin counts and values taken from them (C2, RT5, AT3). Say so once, in the javadoc of the samples helper: `samples/` changes only together with those tests, and how to find them. Do not change the pinned numbers and do not add files under `samples/`.

## Tests

- Every existing test method keeps its name and its assertions (moved between classes or onto the shared helpers is fine). The number of tests the core reports must not go down.
- The shared homes are fixtures, so they need a test of their own only where they have logic (the copy, the clean-up).

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git diff main --stat -- core/src/main server/src/main tools/src/main` shows only the format-list change.
5. `git status --short` is empty afterwards.
6. In the handoff note: the core's surefire time and its ten slowest classes, before and after, from three runs each.

## Out of scope

The parser tests' shared helpers (WP-21F). The app and store tests' other duplications (WP-21G). The client's tests (WP-21I). Any change to what a test asserts.

## Notes

- If a test turns out to depend on a fresh home in a way a copy cannot give, say which and why in the handoff note and leave that one building its own.
- No size targets. No new dependencies.
