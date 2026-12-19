# WP-21F handoff

Branch `wp/21f-format-driver`, from `main` at 7980730.

## Done
- **The recording before** (first commit, nothing else in it). Outside the repo, with a recorder that is not
  committed either: for each of the 74 committed files of the four formats (12 samples, 62 fixtures) the whole
  `ParsedFile` as text: format id and parser version, the facts, every check (id, severity, passed or failed,
  line, message), every record (line, kind, fields in order), every observation (line, status, date, cents,
  description, hint, identity, attrs in order). 1923 parses in all:
  - the 74 files, each under its own format;
  - each of them under each of the other three formats (a file that is not the format's: the header and the
    preamble failures);
  - every fixture cut at each line end, three bytes before it and one byte after it, under its own format
    (files that stop early, in a quoted field or without their last newline);
  - seven odd inputs under each format (no bytes, empty lines, a byte-order mark alone, bytes that are not
    UTF-8, an unclosed quote, text after a closing quote).
  Recorded twice on `main`'s code: the two recordings are equal, so the recording is repeatable.
- **Before, for the comparison**: `core` reports 1680 tests. The four parser classes, three full runs of
  `scripts/check core`, seconds: `AppleCardCsvTest` 0.014, 0.013, 0.013 (18 tests); `BofaCheckingCsvTest`
  0.010, 0.009, 0.010 (20); `CitiCardCsvTest` 0.020, 0.018, 0.015 (17); `RobinhoodCardCsvTest` 0.038, 0.035,
  0.039 (24).

- **The driver (F1)**: `budget.core.ingest.formats.CsvTable<R>`, beside `FormatSupport`. A format makes one
  from its own rules: the header's names, the ids of its CSV, header and field-count checks, the ids its row
  rule may fail, the row rule (`RowRule<R>`: line number, the row's values by header name, the checks; null
  once the row is broken) and the kind of record a row is. The table does the rest: the header check, the
  field count, the values by name, which rows are kept, which structure checks pass when the whole file was
  seen, and at the end the self-checks and observations of a file with no failed `ERROR`.
  - Citi, Apple and Robinhood: `parse` declares the checks in order and is one call, `TABLE.parse(this,
    checks, bytes, selfChecks, observations)`.
  - Bank of America: `parse` reads the lines, finds the empty line, reads the summary above it, and gives the
    lines under it to `below(...)`; then the same end, `CsvTable.parsed(...)`, with its facts and with the
    summary bound into its self-checks. The table has no flag for it: `parse` is `below` over the whole file
    with the header named `line 1`.
  - `CheckList.declare(Severity, String...)` replaces `declare(String, Severity)`: a format's checks are two
    lines in the order reported.
- **The recording after the driver**: equal to the one before, byte for byte (`diff -r`): 359 recording files
  holding the 1923 parses of the 74 files.

- **The table's own test**, `CsvTableTest`: seven tests over a format invented in the test (a word and a
  number), for what the table decides: records by header name, where the records stop, the two header
  messages, no header line, malformed CSV, when self-checks and observations run, and a table under something
  that failed.
- **The parser test support (F2)**: `FormatContract`, an abstract class the four parser test classes extend.
  - The three shared tests are written once in it: `eachErrorFixtureTripsExactlyItsCheck`,
    `warnFixturesStillGiveObservations`, `checksWithNothingToLookAtAreNotReported`. A format's class gives its
    format, its error fixtures and warn fixtures as lists, and its structure checks in two lists (those before
    the rows, those of the rows). A failing test is reported under the format's own class, for instance
    `BofaCheckingCsvTest.eachErrorFixtureTripsExactlyItsCheck(Tripped)[5]`.
  - The helpers are in it once: `fixture`, `assertAllPassed`, `clean`, `failure`, `failedIds`, `reportedIds`,
    `entries`, `bytes`, `identitiesByRow`, `identitiesNewestFirst`, `assertCutsAgree`,
    `assertRowsOfOneCutHaveTheirOwnIdentity`.
  - What stays in each class: the good file, the pinned identities, the quirk fixtures, the sample cuts, and
    Robinhood's time-shift cases.
  - `FormatFixtures` reads the hand-written fixtures (`bytes(formatId, name)`, `of(formatId)`). The contract
    uses it, and so do the four other places that each read them by hand: `FormatDetectionTest`,
    `RuleServiceTest`, `IngestServiceTest`, `ScreensFixture`.
- **Assertions**: none lost. Where the shared test differs from what a class had, it asserts more:
  - `checksWithNothingToLookAtAreNotReported` runs over every error and warn fixture of the format, not the
    three or four each class named, and the structure checks are named in full for Robinhood (it had the count
    and the last one). Bank of America gets the file of no bytes, which its class did not have.
  - Bank of America's `decreasingDatesOnlyWarn` is its one row of `warnFixturesStillGiveObservations`: the
    check, the line and the three observations as before, and with them the severity, words of the message and
    the count of checks.
  - Citi's `'Pending'` and Apple's `'Installment'` are asserted with their quotes; `@CsvSource` had been
    taking the quotes off.
  - The cut comparison is two helpers, because the classes did not assert the same. All four assert that a
    row in both cuts has one identity and that some row is in both (`assertCutsAgree`). That a row of one cut
    alone has an identity no row of the other has (`assertRowsOfOneCutHaveTheirOwnIdentity`) is asserted by
    Citi and Apple for the early cut, by Bank of America for both, and by Robinhood for neither. Each class
    asserts what it did before.
- **Counts**: `core` reported 1680 tests before and reports 1687 after (the seven of `CsvTableTest`). The four
  parser classes have the same counts as before: 18, 20, 17, 24.
- **Times of the four parser classes**, three full runs of `scripts/check core` after, seconds:
  `AppleCardCsvTest` 0.013, 0.015, 0.013; `BofaCheckingCsvTest` 0.009, 0.009, 0.009; `CitiCardCsvTest` 0.014,
  0.012, 0.015; `RobinhoodCardCsvTest` 0.039, 0.035, 0.034. No change beyond run-to-run noise.
  `CsvTableTest` takes 0.002.
- **Slowest classes of `core`** (none touched): `RebuildServiceTest` 6.3 s, `SamplesPipelineTest` 2.8,
  `ReparseServiceTest` 2.5, `ProtocolGoldenTest` 1.9.
- **The recording after the last change to the code**: taken again, equal to the one before, byte for byte:
  359 recording files holding the 1923 parses of the 74 files. The recordings and the recorder are in the
  session's scratch folder and are not committed.

- **Acceptance**, run after the last commit:
  - `scripts/check`: exit 0; pki 50, core 1687, server 107, tools 174, tui 232.
  - `scripts/dev/update-golden`: golden files unchanged. `scripts/dev/update-snapshots`: snapshots unchanged.
  - `scripts/e2e`: exit 0, 11 steps.
  - `git status --short`: empty.
  - `scripts/check-real` not run: it is the lead's, before merging.

## Next
Nothing. The lead runs `scripts/check-real` before merging.

## Decisions
- **Which rows are kept** is said once, in the table: a row is kept while everything evaluated before it
  passed, other than the CSV check (malformed CSV is further down and only cuts the file short). For the three
  card formats that is the header and the rows above, as before. For Bank of America it is also the summary,
  which is what its `intact = !failed(PREAMBLE) && !failed(HEADER)` said; so the summary needs no hook.
- **The beginning-balance row** stays Bank of America's: its row rule is told whether the row is the one
  right under the header by line number, bound when it makes its table for the lines it found.
- **The field-count message** takes its number from the header's length; it was a literal in each format,
  always that same number.
- Row rules read values by header name (`fields.get("Debit")`) where Citi and Bank of America read them by
  position; the map is built from the header's names in order, so the values are the same.
- **The shared tests are an abstract class**, not one class parameterised over the formats: a failing test
  then carries the format's class name, and each format's particular tests sit beside its lists of fixtures.
  It runs `PER_CLASS` so that the lists of fixtures are plain methods of the class.

## Open questions
None. The driver did not need any change to what a parser gives.
