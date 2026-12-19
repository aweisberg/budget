# WP-02D handoff

## Done
- Selection removed: `SampleSelection`, `SampleSelectionTest`, `SampleFloorTest` and `SampleFixtures.parse` deleted. `RowSelection` and its test kept.
- `Samples` maps every row, recomputes over all rows, cuts as before. The shared window (used only to place cuts) moved into `Samples`. Census coverage is computed from the rows that land in some cut and still asserted before writing. `Sample` carries its input record indices.
- `ScrubSamples write` prints rows per layout instead of counts by rule; no seed any more.
- New test `SamplesTest.theTwoCutsOfAFileTogetherHoldEveryRowOfIt`: the early cut is a prefix and the late cut a suffix of the whole-file keyed scrub, overlapping.
- Two `SamplesTest` month expectations moved from 2026-02 to 2026-01 (rows outside the window were dropped before; now kept).
- `scripts/check tools`: 171 tests, ok.

## Second pass (lead decision: cuts always at thirds)
- `Cuts.place(dates)` takes no month: late cut starts at the clean boundary nearest one third, early cut ends at the one nearest two thirds; stops with the existing error if they do not overlap. Window computation, `byWindow`, the `middle` parameter and the "shared window" summary line removed.
- Tests: window-specific `CutsTest` cases replaced by `rowsBunchedOnFewDatesStillOverlap`; `SamplesTest` month expectations updated for thirds. `scripts/check tools`: 169 tests, ok.

## Real run (`write --replace`, second pass, 2026-12-07; year-months after the shift, new random shift)
Exit 0. Rows per layout: bofa 204, citi 1265, robinhood 2496, apple 391. Census shapes 117, covered 117.

| Sample | Rows | First to last |
| --- | --- | --- |
| citi-card-csv/1-early.csv | 722 | 2023-06 to 2024-02 |
| citi-card-csv/1-late.csv | 723 | 2023-10 to 2024-06 |
| citi-card-csv/2-early.csv | 122 | 2024-06 to 2024-11 |
| citi-card-csv/2-late.csv | 122 | 2024-08 to 2025-05 |
| bofa-checking-csv/1-early.csv | 137 | 2023-12 to 2024-12 |
| bofa-checking-csv/1-late.csv | 136 | 2024-06 to 2025-05 |
| apple-card-csv/1-early.csv | 261 | 2022-06 to 2023-06 |
| apple-card-csv/1-late.csv | 261 | 2022-11 to 2025-01 |
| robinhood-card-csv/1-early.csv | 831 | 2024-04 to 2024-12 |
| robinhood-card-csv/1-late.csv | 832 | 2024-07 to 2025-05 |
| robinhood-card-csv/2-early.csv | 835 | 2024-04 to 2024-12 |
| robinhood-card-csv/2-late.csv | 831 | 2024-07 to 2025-05 |

`scripts/check` with these samples: exit 0 (pki 1, core 198, server 1, tools 169, tui 3). No parser finding; no `core` test changed.
`git status --short` shows only the 12 modified files under `samples/`; none is in the branch log. Not opened, not committed.

## Next
- Gate: the user reads `samples/` before they are committed.

## Decisions
- First pass kept the shared window for cut placement; the lead then removed it (cuts always at thirds).

## Open questions
- None.
