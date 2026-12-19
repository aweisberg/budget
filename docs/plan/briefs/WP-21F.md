# WP-21F: Formats: one parse driver, one parser test support

Branch: `wp/21f-format-driver`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`.

## Goal

The four parsers are correct and say the same things four times. Each `parse` is the same skeleton (declare the checks, read the rows, check the header, loop over the rows keeping the intact ones, pass the structure checks, run the self-checks, build the observations), and each parser test class carries the same helpers and the same three parameterised tests. Say the skeleton once and the test support once. **What a parser gives for any input must not change by one character**: identities, check ids, their order, their messages, warnings, observations, raw records.

## Read

- `CLAUDE.md`
- `docs/plan/review-2026-12-08.md`: findings F1, F2
- `docs/design/01-data-sources.md` (the four formats and their checks), `docs/design/02-ingest-ledger.md` §3 (checks: an unevaluated check is never reported)
- `core/src/main/java/budget/core/ingest/` (all of it), `core/src/main/java/budget/core/ingest/formats/` (`FormatSupport` and the four parsers)
- `core/src/test/java/budget/core/ingest/` (all of it, fixtures listed, not necessarily all opened)
- `docs/plan/handoff/WP-21E.md` (the samples helper and the one list of formats it added: use them)
- `docs/plan/handoff/WP-21L.md` (the excerpt of a file under a failed check reads line numbers from the checks: they must not move)

## Deliver

### 1. One driver for a CSV format (F1)

- Citi, Robinhood and Apple `parse` are the same skeleton line for line, and each `row` builds the same header-keyed field map. Bank of America repeats the row loop after its preamble.
- Put the skeleton in one place in `budget.core.ingest.formats` (in or beside `FormatSupport`): what a format hands it is its own rules only: the header it expects, the ids of its structure checks, a function from a row to its record or its failure, its self-checks, and for Bank of America what comes before the header. Choose the shape that leaves each parser reading as a description of its format; do not build a framework for formats that do not exist.
- Check ids, their declared order, which checks are reported when there is nothing to look at, and every message stay exactly as they are.
- `SourceFormat.cardPayment` and each card format's payment forms (WP-24, `CardPaymentFormsTest`) are a format's own rules: they stay in the format and say what they say now.

### 2. One parser test support (F2)

- `BofaCheckingCsvTest`, `CitiCardCsvTest`, `RobinhoodCardCsvTest` and `AppleCardCsvTest` each carry `fixture`, `bytes`, `entries`, `failedIds`, `reportedIds`, `failure`, an `assertAllPassed` that differs only by a count, `identitiesByRow`, the loop that checks the early and late cut agree, and the same three parameterised tests (`eachErrorFixtureTripsExactlyItsCheck`, `warnFixturesStillGiveObservations`, `checksWithNothingToLookAtAreNotReported`).
- One test-support class holds the helpers, taking the format. The three shared tests are written once and run for each format (an abstract contract class the four extend, or parameterised over the formats: whichever keeps a failing test's name saying which format failed). What is particular to a format (its quirk fixtures, its pinned identity strings, the Robinhood time-shift cases) stays in its class.
- Every existing test keeps its assertions. The number of tests the core reports must not go down.

## Tests

- The proof that nothing changed is what already exists: the identity strings pinned in all four formats, the fixtures that trip exactly one check each, the sample files with every check passing, `ProtocolGoldenTest`, and `scripts/check-real` is **not** yours to run (the lead runs it before merging).
- Before you start, record for every committed sample and every fixture of the four formats the full `ParsedFile` as text (checks with ids, status and messages; records; observations with identities) into a scratch folder outside the repo; after the change, record again and compare byte for byte. Say in the handoff note that they are equal and how many files were compared. Do not commit the recordings.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.
5. In the handoff note: the before/after comparison of §Tests, and the test count of `core` before and after.

## Out of scope

Any change to a check, a message, an identity or a parser version. The scrubber's own layouts in `tools`. New formats.

## Notes

- This package is next to transaction keys. If the driver cannot be made without changing what a parser gives, stop and write the question in the handoff note.
- Parser versions do not change: nothing a parser gives changes, so no reparse is due.
- No size targets. No new dependencies.
