# WP-21E handoff

Branch `wp/21e-core-test-support`. Done: every part of the brief but one relation of §3, which is under
Open questions.

## Test time before (main at f7fccfd)

Measured as: `scripts/check core` three times; for each run the sum of surefire's `Time elapsed` over the
core's test classes (`core/target/surefire-reports/*.txt`), and per class the mean of the three runs.

- Runs: 30.7 s, 30.6 s, 30.9 s. 1512 tests, 79 classes.
- Ten slowest classes (mean of three):

| Class | Seconds | Tests |
| --- | --- | --- |
| `app.RebuildServiceTest` | 5.17 | 11 |
| `rpc.TxnScreensTest` | 3.00 | 23 |
| `app.SamplesPipelineTest` | 2.97 | 8 |
| `app.ReparseServiceTest` | 2.35 | 11 |
| `rpc.CategoryScreensTest` | 2.06 | 5 |
| `rpc.RuleScreensTest` | 2.04 | 11 |
| `app.SamplesConfigTest` | 1.76 | 1 |
| `rpc.ProtocolGoldenTest` | 1.46 | 251 |
| `rpc.BudgetScreensTest` | 1.41 | 18 |
| `app.BackupServiceTest` | 1.18 | 24 |

## Test time after

Measured the same way, on the last commit of the branch.

- Runs: 24.0 s, 24.4 s, 24.2 s. 1514 tests, 80 classes (the two new tests and the new class are
  `BuiltHomeTest`).
- Ten slowest classes (mean of three):

| Class | Seconds | Tests |
| --- | --- | --- |
| `app.RebuildServiceTest` | 5.14 | 11 |
| `app.SamplesPipelineTest` | 2.96 | 8 |
| `app.ReparseServiceTest` | 2.36 | 11 |
| `rpc.CategoryScreensTest` | 1.44 | 5 |
| `app.SamplesConfigTest` | 1.34 | 1 |
| `rpc.ProtocolGoldenTest` | 1.23 | 251 |
| `app.BackupServiceTest` | 1.13 | 24 |
| `ledger.ReconcilerPropertiesTest` | 1.04 | 256 |
| `rpc.TxnScreensTest` | 0.98 | 23 |
| `rpc.BudgetScreensTest` | 0.80 | 18 |

- The classes that built a samples home, before and after: `rpc.TxnScreensTest` 3.00 to 0.98,
  `rpc.RuleScreensTest` 2.04 to 0.64, `rpc.CategoryScreensTest` 2.06 to 1.44, `rpc.BudgetScreensTest` 1.41 to
  0.80, `rpc.ProtocolGoldenTest` 1.46 to 1.23, `rpc.ScreensTest` 0.48 to 0.28, `app.SamplesConfigTest` 1.76 to
  1.34, `app.SamplesClassifyTest` 0.74 to 0.27, `app.SamplesBudgetTest` 0.53 to 0.05.
- The three slowest are about importing (a rebuild history, the pipeline over every sample, a reparse of
  every sample) and build what they test; their content was out of scope. `CategoryScreensTest` is one test
  that asks for the transactions of every category in every month (some 900 calls), `SamplesConfigTest` one
  that exports and applies the whole configuration.

## Done
- The two measurements.
- **§4 Samples and formats said once (L1, C1, AT2, L2, C2, RT5, AT3).**
  - Main code: `budget.core.ingest.formats.Formats` (`all()`, `registry()`) is the one list of the four
    formats. `server` `Core` uses it (its own `Core.formats()` is gone; nothing else called it), and so do
    `tools` `RealDataTest` (which hands the registry to `RealHome`), core's `Pipeline`, `ScreensFixture`,
    `FixedCiti`, `FormatDetectionTest`, `LedgerSamplesTest`, `MerchantNormalizerTest`, `SuggestedConditionTest`.
  - Test support: `budget.core.Samples` (`of(formatId)` gives each sample with its `path`, `name`, `bytes`,
    `sha256`; `bytes("citi-card-csv/1-early.csv")` gives one). It replaces the hand-written path in the four
    parser tests, `FormatDetectionTest`, `LedgerSamplesTest`, `MerchantNormalizerTest`,
    `SuggestedConditionTest`, `SamplesPipelineTest`, `ScreensFixture`, `ScreensTest` and `Pipeline.sample`
    (gone). Its javadoc says the samples are frozen and how to find the tests that pin them.
- **§1 Each samples home is built once per test run (RT1, AT1).**
  - Test support: `budget.core.BuiltHome`. A `BuiltHome(name, build)` runs `build` at the first `copyTo` and
    never again; the built folder lives under one temporary folder that a shutdown hook removes when the JVM
    ends. `BuiltHome.copy(from, to)` copies a closed home with the mode of every folder and file
    (`Pipeline.onCopyOf` uses it; its own copy lost the folders' modes). `BuiltHomeTest` covers the single
    build, the independence of copies, the modes and the removal.
  - The screens home: `ScreensFixture.samples(folder)` keeps its signature and now answers a copy of the
    home that `ScreensFixture.buildSamples` makes once, with the clock at the instant the build ends
    (2026-11-30T14:00Z). The constructor only wires services; `started` is the part that writes (accounts,
    default categories) and is what `empty`, `small`, `behind` and the build use. All 28 callers are served
    by one build.
  - The samples home of the app tests: `budget.core.app.SamplesHome`. `started(folder)` is the new home
    (an account per format, default categories), `imported(folder)` a copy of the home with both cuts of
    every format's first export, `ruled(folder)` a copy of that home after `SampleRules.install`. The import
    loop is in `SamplesHome.build` only. `SamplesBudgetTest` and `SamplesClassifyTest
    .theSampleRulesCategoriseAReasonableShare` take `ruled`; `SamplesConfigTest` takes `ruled` for the home
    it authors in (its `author()` no longer installs the rules itself) and `imported` for the fresh one;
    `SamplesClassifyTest.importsWithdrawal...` is about importing and starts from `started`.
  - `ReparseServiceTest.theSamplesReadAgain...` and `RebuildServiceTest.history` keep their histories. They
    read sample bytes through `Samples`, and the reparse test takes the formats from the pipeline's registry
    and the cuts from `Samples.of`. Their account lists stay their own (six and seven accounts, with second
    cards and a renamed one), through `Pipeline.accounts` and `AccountService.sync` as before.
- **§2 One RPC test client and one view (RT2, RT3, RT4).** Three test-support classes in
  `core/src/test/java/budget/core/rpc/`:
  - `Params`: the params of a request made from values, names and values in turn, order kept
    (`Params.of("month", "2023-03", "account", "citi-card")`, `.with(...)` adds or replaces, a value may be
    text, a number, a boolean, null, a list, another `Params` or a node the core sent). Jackson writes the JSON.
  - `Rpc`: a client over a dispatcher. `ask(method, params)`, `follow(call)`, `follow(call, ref)` and
    `submit(call, values)` merge as a client does and answer a `Shown`, failing on an error; `error(...)` and
    `response(...)` give the error or the whole response; `as(size, blocks...)` is the same client at another
    size. `ScreensFixture.rpc` is the client of the fixture's dispatcher.
  - `Shown`: the view over a result. `nav()`, `said()`/`said(nav)`, `screen()`, `form()` (which asserts nav
    `none`). `Screen` has title, subtitle, status, source, actions, blocks, `stats()`/`stat(label)`, `texts()`,
    `detail()`, `list()`, `lists()`, `listWith(field)`. `ListView` gives `lines()`, `data()`, `totals()`,
    `ids()`, `row(id)`, `column(field)`; a `Line` reads its cells by field name (`text`, `cents`, `number`,
    `style`, `category()`), as `BudgetScreensTest.Line` did. `Form` has title, submit, `fields()`,
    `field(name)`, `value(name)`, `errors()`, `filled()`, `values()`, `options(name)`, `lines()`.
  - `ScreensTest`, `BudgetScreensTest`, `CategoryScreensTest`, `RuleScreensTest`, `TxnScreensTest` and
    `ConfigScreensTest` use them; their own `rpc`/`result`/`follow`/`send`/`done`/`said`/`form`/`errors`/
    `filled`/`options`/`lines`/`list`/`row`/`rows`/`column`/`cells`/`action`/`blocks`/`text`/`cents`/`number`
    are gone. What stays in a class is what only that class says (the rule form's `filled` without the
    default operator, `totals` by label, `decisions`, `unbudgeted`, `figures`, `amounts`, `shown`).
  - Cells that tests read by index (`cells.get(2)`) are read by field name now, and form fields that were
    read by index (`fields.get(0)`) by their name.
  - `ScreenCases` builds every golden request with `Params`; `ProtocolGoldenTest.call` and `.client` are
    gone. The golden request files are byte for byte the same.
  - `Demo.method` and `Demo.Body` are gone; `Demo` and `JsonRpcDispatcherTest` use `RpcMethod.of`.
    `JsonRpcDispatcherTest` builds the params of its calls with `Params`; the request envelopes it sends
    malformed on purpose, and the response lines it expects, stay as text because the text is what it tests.
- **§3 Counts that need no hand edit (RT6).** In `ProtocolGoldenTest`:
  - `ScreenCases.cases(...)` runs once, in `@BeforeAll`; the golden results on file are read once, by the
    first test that asks (not in `@BeforeAll`, so that `update-golden` can write a new case's files first).
  - `RESULTS = 8 + 199` is gone: `goldenResultsRoundTrip` asserts that every response on file is an error,
    the hello's, or a `UiResult` that round-trips. `assertEquals(90, n)` is gone:
    `everySourceRegeneratesItsScreen` asserts that every result of `ui.home` or a `screen.*` method has a
    screen, and that every screen on file is made again by its source. `noFileWithoutACase` was a relation
    already (every case has its pair and no file is left over).

## Next
Nothing. The acceptance commands of the brief were run after the last commit.

## Decisions
- **Every user of a shared home gets a copy; nobody opens the built home.** The brief allowed readers to
  open it as it is. I did not, because "only reads" does not hold for the screens classes: the golden case
  `import.upload.duplicate` sends an upload, and an upload writes a `change_log` row for every attempt, so a
  shared open home would change under the classes that run later and the golden output would depend on class
  order. A copy is the database and the archived files.
- **Rules after imports in the shared ruled home.** `SamplesBudgetTest` and `SamplesClassifyTest` used to
  install the sample rules before importing; `SamplesHome.ruled` installs them after. The classification is a
  function of the transactions and the rules, the rule ids are 1 to 10 either way, and every assertion holds
  unchanged. What differs is the order of `change_log` rows, which neither test reads.
- **`Shown.form()` asserts nav `none`.** `TxnScreensTest`, `RuleScreensTest` and `CategoryScreensTest`
  asserted it in their `form` helpers; the other classes read `result.form` without. One accessor now
  asserts it for all, which adds a check to those tests and removes none (every golden result with a form
  has nav `none`).
- **Indexes became names.** Reading a cell or a form field by name instead of by position asserts the same
  value of the same cell; the field names are the ones the screens send (checked against the golden files).

## Open questions
- **"Every registered method has a case" is not asserted.** `MethodRegistry` has `find(name)` only, so a
  test cannot list the registered methods without a main-code change (a `names()` accessor), which this
  package may not make. It would also fail today: `config.export`, `rule.toggle` and `txn.merchant` have no
  golden case of their own (they are reached through actions and submits, and `ScreenCases` holds only
  cases that change nothing). Wanted: `MethodRegistry.names()` plus three cases, or leave as is?
