# WP-02D: Samples hold every row

Branch: `wp/02d-full-samples`. **`real-data`**: the rules in `CLAUDE.md` apply in full. Counts and shapes only. Never print, log, copy, quote or commit a row, a cell, a token, an amount, a date or a real file name, and never put any of it in the handoff note, a commit message or your reply. Do not open the real files, **or the sample files this package writes**, with a viewer, `cat`, `head`, `grep` or an editor: only through the program and the test suite. The new samples are unreviewed until the user has read them.

## Goal

Decided by the user, 2026-12-07: the samples are the **whole** scrubbed data set, not a selection, so that every unusual row in the real exports is in front of the parsers and later tests. `scripts/scrub-samples write` keeps every row of every input file.

## Read

- `docs/design/08-testing.md` §2 and §3
- `tools/src/main/java/budget/tools/scrub/` (`Samples`, `SampleSelection`, `Cuts`, `ScrubSamples`) and their tests
- `docs/plan/briefs/WP-02C.md` for how the stages fit together

## State of the repo

`samples/` holds 12 committed files made by WP-02C from a selection of rows (rules 1 to 6 of that brief). Three parsers in `core` (`bofa`, `citi`, `robinhood`) have tests that read these files; Apple's parser does not exist yet. `FormatDetectionTest` counts the files it sees.

## Deliver

1. **No selection.** `write` keeps every row. Remove the selection rules, the floor and their tests (`SampleSelection`, `SampleFloorTest`, `SampleSelectionTest` and whatever only they use). Keep the `RowSelection` hook in the engine and its test. The summary no longer prints counts by rule; it prints rows per layout.
2. **Cuts stay**: two overlapping cuts per input file, clean boundaries, BofA preamble per cut, exactly as now. Every input row is in at least one cut of its file. Add a test for that on invented input.
3. **Verification before writing stays**: identity run byte-exact on every cut, self leak check against the whole input, every census shape present (now true by construction; keep the assertion).
4. **Run it**: `scripts/scrub-samples write --replace` on the real folder. Leave the changed `samples/` files **uncommitted** in the working tree. Do not open them.
5. **Run `scripts/check`** with the new samples in place. The parser tests in `core` now read every real row shape.
   - If a `core` test fails only because it assumes something about the old samples that is not a parser rule (a count, a particular overlap), fix the test.
   - If a parser check fails on a sample, or a parser throws, that is a finding about the real data. **Do not change the parser or the check.** Record it in the handoff note as: format, check id, how many rows, and the shape of the cell (letters as `A`, digits as `9`, punctuation kept), never the text. Leave that test failing and say so in your reply.

## Acceptance

1. `scripts/check tools` passes.
2. `scripts/scrub-samples write --replace` exits 0 on the real folder and prints, per sample file, its path, row count and first and last year-month after the shift.
3. `scripts/check` passes, or every failure is a parser finding recorded as above.
4. `git status --short` shows only modified files under `samples/`; `git log` on your branch contains no change under `samples/`.

## Out of scope

Committing samples, parser changes in `core`, the Apple format, any change to the mapping, the allow-list or the leak check.

## Notes

- Aim for a net reduction in lines.
- Your reply gives the row count of each sample file, so the lead can tell the user how much there is to read.
