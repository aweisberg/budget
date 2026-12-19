# WP-02C: Row selection, cuts and samples

Branch: `wp/02c-samples`. **`real-data`**: the rules in `CLAUDE.md` apply in full. Counts and shapes only. Never print, log, copy, quote or commit a row, a cell, a token, an amount, a date or a real file name, and never put any of it in the handoff note, a commit message or your reply. Do not open the real files, **or the sample files this package writes**, with a viewer, `cat`, `head`, `grep` or an editor: only through the program. The samples are unreviewed until the user has read them (gate G1).

## Goal

`scripts/scrub-samples write` produces the proposed `samples/` folder from the real exports: a small, representative, scrubbed slice of each source, as two overlapping cuts per input file. The samples are written and **not committed**.

## Read

- `docs/design/08-testing.md` §2 and §3
- `docs/design/01-data-sources.md` §2–§5
- `tools/src/main/java/budget/tools/scrub/`, `docs/plan/handoff/WP-02A.md` and `WP-02B.md`

## State of the repo

WP-02B is merged. All six real files pass the identity run byte for byte. `scripts/scrub-samples check|census` exist and files are known only by labels `file-1` … `file-6`. The census finds 117 shapes. The keyed run over whole files fails the self leak check for about six keys in ten, always because a recomputed Robinhood balance happens to equal some other number in the input. The first decision below removes that.

## Decided by the lead

- **Recomputed cells are exempt from the self leak check** (decided by the user, 2026-12-07). Balances, BofA summary totals and Robinhood `Points` are sums and ratios of the new amounts, not copies, so a chance match with an unrelated input number means nothing. Change `LeakCheck` to skip cells whose column role is `Derived` and the four BofA summary amounts; every other cell is checked exactly as before. One key per run: any leak-check failure stops the run.
- **Order of stages:** map, select rows, recompute balances over the selected rows, cut, then rebuild the BofA preamble of each cut. The two cuts of one input file therefore agree on every balance they share.

## Deliver

### 1. Row selection (pure, tested on invented input)

Works on the parsed input files of a run and returns, per file, the rows to keep. Deterministic for a given seed; the program takes the seed from `SecureRandom`.

A row is identified across files by its non-derived cells, so a row that appears in two overlapping input files is kept in both or in neither. Keep:

1. **Every shape**: at least one row for each census shape of each layout.
2. **All pending and void rows** (Robinhood rows whose `Status` is not `Posted`), and for each pending row the posted row in another file that matches it on `Date`, `Time`, `Cardholder`, `Amount` and `Merchant`, if there is one.
3. **Identical-row groups**: whole groups only, never part of one. At least three groups per layout where that many exist, including one of the largest size present.
4. **Payment pairs**: for each card layout, at least three card-side payment rows (Citi rows whose description has the `AUTOPAY` shape; Robinhood `Type` `Payment`; Apple `Type` `Payment`) together with the BofA row of the same absolute amount dated within four days, where such pairs exist.
5. **A shared window**: every row dated in the latest three whole calendar months that all four layouts cover. If no such window exists, say so in the output and skip this rule.

6. **A floor** (added 2026-12-07 after the first real run gave BofA 49 rows and Apple 22): after rules 1 to 5, any layout with fewer than 150 distinct selected rows is topped up to 150 with rows picked at random from the rest of its files, whole identical-row groups only, or to all its rows if it has fewer. Counted under its own rule in the output.

Nothing else is kept. The output states, per layout, how many rows each rule contributed and the total. Expect a few hundred rows per source.

### 2. Cuts

Each input file's selected, recomputed rows are written twice: an **early** cut (the older part) and a **late** cut (the newer part), overlapping in the middle, as two exports taken at different times would.

- A cut boundary is **clean**: every row on the older side has an earlier date (the layout's first date column) than every row on the newer side. A boundary never falls inside a day or inside an identical-row group.
- Where the file covers the shared window, the overlap is the window's middle month: the late cut starts at the clean boundary nearest that month's start, the early cut ends at the clean boundary nearest its end. Otherwise the boundaries are the clean ones nearest one third and two thirds of the selected rows.
- **BofA**: each cut gets its own preamble. Beginning balance is the balance before the cut's first row; totals come from the cut's rows; the ending balance is the last row's; the beginning-balance row and the two `as of` dates are the cut's first and last row dates. All five self-checks of 01 §2 hold on each cut.
- **Robinhood**: balances are not recomputed per cut. The chain holds inside each cut because rows are in posting order and a cut is a contiguous run of them.
- Line ends, BOM, quoting and the missing final newline (Apple) are as in the input.

### 3. `scripts/scrub-samples write`

- Reads the folder, runs the stages and writes `samples/<layout>/<n>-early.csv` and `<n>-late.csv`, where `<n>` numbers that layout's input files from 1, oldest first by first date.
- Refuses to run if `samples/` exists and is not empty, unless given `--replace`.
- Before writing anything, verifies in memory and stops without writing if any fails:
  - every cut parses and passes the identity run byte for byte (so every self-check holds);
  - the self leak check passed, against the whole input;
  - every census shape of the real files has a selected row.
- Prints: per layout the selection counts by rule; per sample file its path, row count and first and last year-month **after** the date shift; the number of real shapes and the number covered.
- Never prints the key, the seed, the week shift, a real date or a real file name.

### 4. Tests (invented input)

Selection rules one by one, including a group never being split and a pending row's posted partner in another file; clean boundaries; BofA cut preambles passing all five checks; the two cuts of a file agreeing on shared rows byte for byte; the leak check skipping recomputed cells (a balance equal to an input number passes; the same number planted in a text cell or an amount cell still stops the run); `write` refusing a non-empty `samples/`; nothing written when verification fails.

### 5. Run it

Run `scripts/scrub-samples write` on the real folder. Do not commit `samples/`. Do not open the files. Record in the handoff note the printed summary: counts, year-months after the shift, coverage.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/scrub-samples write` exits 0 on the real folder; coverage is complete, or each uncovered shape is counted and explained by rule.
3. `git status --short` shows `samples/` as untracked and nothing else. `git log` on your branch contains no file under `samples/`.
4. `scripts/check tools` still passes with `samples/` present (the guards allow that folder).

## If something stops

Same rule as WP-02B: fix strictness about form with an invented-input test; anything that would let more input text through, or needs a judgement about what is private, goes in the handoff note as label, line, column, rule and cell shape, and you stop that part.

## Out of scope

Committing samples, `scripts/check-real`, parsers in `core`, any other change to the leak check.
