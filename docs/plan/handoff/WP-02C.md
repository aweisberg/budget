# WP-02C handoff

## Done
- `LeakCheck` skips recomputed cells: derived columns (balances, Robinhood `Points`, the BofA beginning-balance row's balance) and the four BofA summary amounts. It reads each output's layout from its own first line; an output no layout claims is checked in full. `LeakCheckTest`.
- `SampleSelection` (cross-file row selection, rules 1-5 of the brief) with `SampleSelectionTest`; `SampleFixtures` builds invented exports of any length whose balances hold.
- `Cuts` (clean boundaries, placement) with `CutsTest`; `Samples` (the pipeline: map, select, recompute, cut, BofA cut preambles, in-memory verification) with `SamplesTest`. `Scrubber` split into stages (`verifyOwnBalances`, `map`, `amounts`, `assemble`) that `Samples` reuses.
- `ScrubSamples write <folder> <samples folder> [--replace]` and `scripts/scrub-samples write [--replace]` (writes `$root/samples`). Tests in `ScrubSamplesTest`: writes eight cuts that pass the identity run, refuses a non-empty folder, `--replace` clears it, nothing written when the leak check fails.

- Rule 6 (floor, lead's decision after review): after rules 1-5, a layout with fewer than 150 distinct kept keys is topped up to 150 (or all its keys) with keys drawn at random from the seeded stream; a key brings every row that has it in every file, so groups stay whole and a row in two files counts once. Printed as "floor". `SampleSelection` and `Samples` take the floor as a constructor argument (150 in production; the earlier rule tests use 0 so their small fixtures are not filled up). `SampleFloorTest`.
- Real run 2026-12-07: `scripts/check` passes the keyed run three times in three (exemption works). `scripts/scrub-samples write` exits 0 (summary below). `samples/` written, untracked, not opened, not committed.
- Acceptance 2026-12-07: `scripts/check` exits 0 with five summary lines (tools 181 tests); `git status --short` shows only `?? samples/`; no file under `samples/` in the branch log; `scripts/check tools` passes with `samples/` present.

## Real run summary (rerun with the floor, `write --replace`, 2026-12-07; year-months are after the shift)
Selected rows by rule (each row counted under the first rule that kept it; rows summed over a layout's files, so identical-row groups and rows in two files count once per row in each file):

| Layout | Window | Pending/void | Groups | Payments | Shapes | Floor | Total |
| --- | --- | --- | --- | --- | --- | --- | --- |
| bofa-checking-csv | 34 | 0 | 0 | 2 | 12 | 102 | 150 |
| citi-card-csv | 45 | 0 | 8 | 0 | 28 | 81 | 162 |
| robinhood-card-csv | 556 | 38 | 8 | 0 | 48 | 0 | 650 |
| apple-card-csv | 2 | 0 | 8 | 2 | 10 | 133 | 155 |

Shared window: 2025-05 to 2025-07. Census shapes: 117, covered 117.

| Sample | Rows | First to last | Cuts placed |
| --- | --- | --- | --- |
| citi-card-csv/1-early.csv | 69 | 2024-01 to 2024-08 | thirds |
| citi-card-csv/1-late.csv | 69 | 2024-04 to 2024-12 | thirds |
| citi-card-csv/2-early.csv | 40 | 2025-01 to 2025-06 | window middle month |
| citi-card-csv/2-late.csv | 29 | 2025-06 to 2025-09 | window middle month |
| bofa-checking-csv/1-early.csv | 103 | 2024-07 to 2025-06 | window middle month |
| bofa-checking-csv/1-late.csv | 57 | 2025-06 to 2025-12 | window middle month |
| apple-card-csv/1-early.csv | 103 | 2023-01 to 2024-01 | thirds |
| apple-card-csv/1-late.csv | 103 | 2023-05 to 2025-06 | thirds |
| robinhood-card-csv/1-early.csv | 203 | 2024-11 to 2025-06 | window middle month |
| robinhood-card-csv/1-late.csv | 220 | 2025-06 to 2025-12 | window middle month |
| robinhood-card-csv/2-early.csv | 203 | 2024-11 to 2025-06 | window middle month |
| robinhood-card-csv/2-late.csv | 224 | 2025-06 to 2025-12 | window middle month |

Acceptance after the rerun: `scripts/check` exits 0 with five summary lines (tools 187 tests); `git status --short` shows only `?? samples/`; no file under `samples/` in the branch log; `scripts/check tools` passes with `samples/` present.

Before the floor (first run): totals were BofA 49, Citi 82, Robinhood 692, Apple 22.

Counts-only check on two fresh draws (scratch code, not committed): per card layout at least 3 payment pairs kept with their BofA rows (pairs exist: Citi 16, Robinhood 17, Apple 8); groups kept Citi 4-5 of 59, Robinhood 5 of 6, Apple 3 of 3, the largest size kept in each; BofA has no groups.

## Next
- Gate G1: the user reads `samples/` before anything is committed.

## Decisions
- Selection works on the input as read (row identity by the census group key: all non-derived cells) with dates shifted by the run's weeks before months are compared, so the window is whole months of the shifted dates.
- Rules are applied in the order window, pending and void, groups, payments, shapes; each row counts under the first rule that kept it. Groups and payments only top up what earlier rules already kept ("at least three").
- A layout covers a month when every day of it lies between the first and last date (first date column) of some file of the layout. The window is the latest three consecutive months every layout covers.
- Pending partners: posted rows of another file of the same layout equal on `Date`, `Time`, `Cardholder`, `Amount`, `Merchant`; all such rows are kept.
- Payment pairs: card row keys in file order; a Citi payment is a description whose census shape equals that of `AUTOPAY 0RAUTOPAY AUTO-PMT`. A card row's BofA partner is one already kept if any, else the nearest in date.

- Cuts: positions in chronological order (BofA file order, others reversed). A position is clean when every row before it is dated strictly before every row after it, which also keeps groups whole. Nearest clean position to the target; ties go to the side that gives more overlap. A file "covers the window" when its own first and last dates span all three months. If no two clean positions give overlapping, non-empty cuts, the run stops naming the file.
- When the window's middle month gives no overlap for a file (no row of the file's selection in that month, so both boundaries land on one position), that file's cuts fall back to the thirds rule; the output says per file which rule placed its cuts. Found on the first real run: the Apple file stopped with "no clean boundaries give two overlapping cuts" although it had clean positions. The brief is silent on this case; cut placement touches no key, schema, protocol or security rule.
- A file with no selected row stops the run (cannot be cut).
- BofA cut: beginning balance = first row's balance minus its amount; ending = last row's balance; totals of the cut's rows; both `as of` dates and the beginning-balance row from the first and last row dates.

- `write` key 32 bytes and seed from `SecureRandom`; key zeroed after the run. With `--replace` everything inside the samples folder is deleted (links removed, not followed) only after verification passed. A non-empty folder without `--replace` exits 1 before any input is read.

## Open questions
- None open. (Volume was answered by the lead with the floor rule.) Note: the Apple cuts are placed at thirds because the window's middle month has no selected Apple row; its late cut reaches back to 2023-05 while its early cut ends 2024-01 (correct by the clean rule).
