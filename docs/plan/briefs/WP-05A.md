# WP-05A: Apple Card format and shared format helpers

Branch: `wp/05a-apple-format`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`. The committed files under `samples/` are scrubbed and may be read freely.

## Goal

The fourth and last source format, `apple-card-csv`, and one tidy-up: the three existing formats each carry their own copy of the same small helpers.

## Read

- `docs/design/01-data-sources.md` §1, §5, §6
- `core/src/main/java/budget/core/ingest/` and the three existing formats with their tests (`formats/bofa`, `formats/citi`, `formats/robinhood`): this is the pattern.

## State of the repo

WP-03, 04 and 05 are merged. `samples/apple-card-csv/1-early.csv` and `1-late.csv` are two overlapping scrubbed cuts of one export; neither ends with a newline.

## Deliver

### 1. Shared helpers, first, as its own commit

`budget.core.ingest.formats.FormatSupport` (a final class of static functions): the pieces now copied in `BofaCheckingCsv`, `CitiCardCsv` and `RobinhoodCardCsv`: reading CSV rows with the well-formed check and the re-read of the lines before a problem, the `MM/DD/YYYY` date, the capped amount. Change the three formats to use it. No behaviour changes: their existing tests pass untouched, and you do not edit those tests in this commit.

### 2. `budget.core.ingest.formats.apple.AppleCardCsv`

Pure. `parserVersion` 1. Everything in the 01 §5 table:

- Detect: line 1 is exactly the header. Exactly eight fields per row.
- Both dates are `MM/DD/YYYY`. The file is newest first by `Clearing Date`; `observations` are in chronological order, which is the file reversed; `records` stay in file order.
- Amount: canonical amount is `-Amount (USD)`.
- Status always `POSTED`. Every row is `TXN`. `date` is `Transaction Date`.
- Identity: `v1`, transaction date, clearing date, description, `Type`, canonical amount in cents, `Purchased By`.
- `merchantHint`: `Merchant`. `attrs`: `clearing_date` (ISO), `type`, `apple_category`, `merchant`, `purchased_by`.
- `fileFacts`: empty.

Checks, ids prefixed `apple.`, listed in the class comment:
- structure, `ERROR`: well-formed UTF-8 CSV; header exact; eight fields; valid dates in both columns; parseable amount; no identity field containing `U+001F`;
- `WARN`: clearing date not before transaction date; sign agrees with `Type` (`Purchase` and `Debit` not negative, `Payment` and `Credit` not positive); clearing dates never increase going down the file; `Type` values known (another value is named in the message and the row is still read).

As before: `parse` never throws for bad content, a failed `ERROR` leaves no observations, a `WARN` still gives them, and a check with nothing left to look at is not reported.

### 3. Tests

- Quirk fixtures in `core/src/test/resources/formats/apple-card-csv/`, invented, LF line ends: a good file with all four types and no final newline; the same file with a final newline also parses; one fixture per `ERROR` check that trips exactly that check; each `WARN` case with observations still produced; four identical rows giving four equal identities; a description and a merchant with quoted commas; a payment, a `DAILY CASH ADJUSTMENT` debit and a refund credit; two rows equal except for the clearing date, giving different identities; a header-only file.
- Identity pinned: one purchase and one credit, exact strings.
- Samples: both cuts parse with every check passed; observation count equals data rows; observations are chronological by clearing date; rows the cuts share have equal identities; identical rows inside a file have equal identities.
- Add the format to `FormatDetectionTest`; a registry of all four formats claims every sample and fixture with the right one.
- A small test of `FormatSupport` itself.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/check core` shows the new tests counted and passing; `scripts/check tools` still passes.
3. `git status --short` is empty afterwards.
4. `git show --stat` of the helper commit touches no file under `core/src/test`.

## Out of scope

The reconciler, transaction keys, storage, `tools`, `scripts/`, the build. Any change to what the three existing formats accept, report or produce.

## Notes

- If the samples show something 01 §5 does not describe, write it in the handoff note as a shape, handle it the strict way, and say so in your reply.
- Aim for under 800 lines of change including tests and fixtures.
