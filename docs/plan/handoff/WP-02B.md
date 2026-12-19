# WP-02B handoff

## Done
- Engine: `KeyedMapping` draws one word per lower-cased run and applies the run's capitals; `AllowList` compares ignoring case (runs of upper-case `X` unchanged). Allow-list gains `Gold`, `Annual`, `Subscription`, `SUBSCRIPTIO`; the four lines that now repeat ignoring case (`Wire`, `CHECK`, `PAYMENT`, `TRANSFER`) are gone, and `parse` refuses such repeats.
- Tests: `AllowListTest` updated; case tests in `KeyedMappingTest`; Apple `Category`, Robinhood `Merchant`, one-name-across-case-and-files and mixed-case listed merchants in `KeyedRunTest`; points on a zero amount in `StopConditionTest`.

- `Census` (lenient reader, shapes, per-file report, renderer with safety check), `ScrubSamples` main (`check`, `census`, labels by size), `scripts/scrub-samples`. Tests: `CensusTest`, `ScrubSamplesTest` (invented file names with fake account numbers never reach output).

- Real run 2026-12-07 (results below). `scripts/check` exits 0 with five summary lines (tools 142 tests); tree clean; no `samples/`.

## Real run
`scripts/scrub-samples check`:

| Label | Layout | Rows | Identity |
| --- | --- | --- | --- |
| file-1 | citi-card-csv | 183 | byte-exact |
| file-2 | bofa-checking-csv | 204 | byte-exact |
| file-3 | apple-card-csv | 391 | byte-exact |
| file-4 | citi-card-csv | 1082 | byte-exact |
| file-5 | robinhood-card-csv | 1246 | byte-exact |
| file-6 | robinhood-card-csv | 1250 | byte-exact |

Keyed run over all six: **self check failed**: file-5, line 1207, column `Balance`, rule "self check: a digit run of the input appears in the output". Input cell shape `9999.99` (a posted row). Counts-only diagnosis over 10 fresh keys (scratch code, not committed): every collision is a recomputed Robinhood `Balance` whose whole-dollar run (5+ digits) equals some *other* input digit run of 5+ (the input has 433 such runs); never the same cell's own value. 6 of 10 keys hit at least one (2 to 8 collisions, in pairs because file-5 and file-6 overlap). Not fixed: see open questions.

`scripts/scrub-samples census`: no stops, no unknown enumerated values, no misfit rows, 0 shapes withheld; an independent check of the output found no digit in any shape and no letter run outside the allow-list, layout words and census labels.
- Distinct shapes: bofa-checking-csv 22, citi-card-csv 37 (two files), robinhood-card-csv 44 (two files), apple-card-csv 14. Total 117.
- Flags: 10 shapes with a comma in a text cell, 1 with non-ASCII, none with a double quote or line break. 14 shapes are identical-row group members.
- Line ends, BOM, final newline all as 01 says (BofA CRLF, others LF, no BOM, Apple without final newline).
- Robinhood `Status` and `Type` both use `Other`, which is in the known lists.

## Next
- Nothing in this package beyond the open question. WP-02C needs a keyed run that passes.

## Decisions
- Census reads leniently (its own CSV read and layout detection), so it describes files the scrubber stops on; unknown enumerated values show as `?` and are counted.
- Shape notation: cells joined by ` | `; quoted cells wrapped in `"`; empty cell `empty`; dates `date`, times `time`; amounts and derived cells `+`, `-` or `zero` (a word, so shapes hold no digit at all); text: allow-listed words as written, any stretch between them that is not just spaces as `_`, then flags `+comma`, `+quote`, `+nonascii`, `+linebreak`; a row with the wrong field count is `misfit`; `| group N` when the row is in a group of N identical rows (non-derived columns).
- The safety check covers every shape cell and printed enumerated value: no digit, letters only allow-listed, layout words or census labels, other characters only space, `"`, `_`, `+`, `-`, `?`. The numbers in the census output are its own counts, group sizes and the year-month range the brief asks for.
- Date range is earliest to latest year-month of the layout's first date column.
- `check` runs the keyed scrub over the files that passed the identity run, and says how many.

## Open questions
- **Recomputed Robinhood balances fail the self check by chance in most keyed runs** (above). 08 §3 says the self check "cannot fail by chance", but regeneration covers only generated tokens; recomputed balances, totals and points are not regenerated (02A noted this, remedy "a new key"). Options for the lead: (a) the program tries fresh keys until one passes, up to a bound, and says how many it tried (about 4 in 10 pass today, so 20 tries all fail with odds below 1e-4); (b) exempt derived cells from the digit rule (weakens the gate; not recommended); (c) make amount mapping steer balances away from input runs (complex). I did not choose: it touches the security check.
