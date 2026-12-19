# WP-05A handoff

Branch `wp/05a-apple-format`.

## Done
- `budget.core.ingest.formats.FormatSupport`: `readRows` (well-formed check, re-read of the lines before a problem), `usDate` (`MM/DD/YYYY`), `cents` (capped at `MAX_CENTS`). BofA, Citi and Robinhood use it; their tests untouched and passing. Robinhood keeps its own ISO date. Own commit.
- `budget.core.ingest.formats.apple.AppleCardCsv`, check ids in its class comment (six `ERROR`, four `WARN`).
- Invented LF fixtures in `core/src/test/resources/formats/apple-card-csv/`, `AppleCardCsvTest` (fixtures, pinned identities, both samples), `FormatSupportTest`.
- `FormatDetectionTest`: the registry holds all four formats; 74 files claimed correctly.

## Next
- Nothing. All acceptance commands pass.

## Decisions
- `FormatSupport.MAX_CENTS` is the one bound (same value all three had).
- Same pattern as Citi: `records` hold the data rows before the first structure problem; the WARN self-checks run only when no structure check failed.
- `apple.text` looks at the identity text fields: `Description`, `Type`, `Purchased By`.
- `apple.sign` judges the file's `Amount (USD)` (charges not negative, payments and credits not positive; zero passes). A row of unknown `Type` gets no sign rule; it fails `apple.type` and is still read as a posted transaction.
- `apple.date` is one check for both date columns; the message says which one.
- Amounts are parsed with the shared `cents`, which also takes `,`-grouped thousands, as the other formats do. The samples have none.
- Quoting of individual fields (dates unquoted, the rest quoted) is not checked; values are used after unquoting.

## Shapes seen in the samples that 01 §5 does not describe
- None. Every row has eight fields, dates unquoted and all else quoted, two-decimal amounts without separators, only the four known types with the described signs, clearing dates never increasing, no final newline. One clearing date in the early cut is ten days after its transaction date, the edge of the range 01 §5 gives.

## Open questions
- None.
