# WP-02B: Census and first real-data run

Branch: `wp/02b-census`. **`real-data`**: you may run tools over the real exports. The rules in `CLAUDE.md` apply in full: counts and shapes only. Never print, log, copy, quote or commit a row, a cell, a token, an amount, a date or a file name's personal part from the real files, and never put any of it in the handoff note, a commit message or your reply. Do not open the real files with a file viewer, `cat`, `head`, `grep` or an editor: only through the tools this brief describes.

## Goal

Find out, safely, whether the scrubber engine accepts the real exports and what shapes they contain. No samples are written in this package; that is WP-02C.

## Read

- `docs/design/08-testing.md` §3
- `docs/design/01-data-sources.md` §2–§5 (column roles and description shapes)
- `tools/src/main/java/budget/tools/scrub/` and `docs/plan/handoff/WP-02A.md`

## State of the repo

WP-02A is merged: `budget.tools.scrub.Scrubber` scrubs bytes to bytes with layouts, keyed and identity mappings, recomputation, a row-selection hook and a self leak check. Nothing reads a folder yet. The real exports are six files in `~/budget-data/exports/`; scripts take the folder from `BUDGET_REAL_DATA` and default to that path.

## Deliver

### 1. Two changes to the engine (invented-input tests for each)

- **One invented word per real word, whatever its case.** Today `Willow`, `WILLOW` and `willow` map to three unrelated words, so a merchant does not keep one invented name across files and columns as 08 §3 requires. Draw the word from the lower-cased run and then apply the run's capitalisation pattern.
- **The allow-list compares ignoring case.** `Payment`, `Refund`, `Ach Deposit Internet Transfer From Account Ending In` and `Daily Cash Adjustment` then pass like their upper-case forms. Add `Gold`, `Annual`, `Subscription` and `SUBSCRIPTIO` (Robinhood's own fee text, from 01 §4). Runs of `X` stay as they are. Add nothing else.

- **Tests the 02A review found missing.** Add: Apple `Category` values and the Robinhood `Merchant` column come out replaced in a keyed run (today's name list in `Fixtures` leaves out the category words, so nothing proves it); non-zero points on a zero amount stop the run; a file name never reaches a message when the caller passes a label (below).
- `AllowListTest` asserts the old exact-case behaviour and that `Gold` and `Annual` are not listed. Update it to the new rules rather than deleting it.

### 2. Census (`budget.tools.scrub` or a sub-package)

A pure function from parsed files to a table of **shapes** with counts. A shape describes a row using only things that are safe to print:

- the layout name;
- for each column: empty or not, quoted or not;
- the value of each enumerated column;
- the sign of each amount column (`+`, `-`, `0`, empty);
- for each text column: the sequence of allow-listed words it contains, in order, with everything between them collapsed to `_` (so an ACH description reads `_ DES _ ID _ INDN _ CO ID _ PPD` and an ordinary merchant reads `_`), plus flags for: contains a comma, a double quote, a non-ASCII character, a line break;
- whether the row belongs to a group of rows identical in every non-derived column (and the group size).

A shape must never contain a letter run that is not allow-listed or a layout word, nor any digit from the file. Test that with invented input, including a description made only of non-allow-listed words.

Per file the census also reports: layout, row count, first and last date **as year and month only**, count of rows per enumerated value, number of identical-row groups by size, line ends, BOM, final newline.

### 3. `scripts/scrub-samples`

Bash, sets `JAVA_HOME` like `scripts/check`, builds quietly, runs a `main` in `tools`. In this package it has two subcommands:

- `scripts/scrub-samples check`: for every file in the folder, parse and run the identity mapping; print one line per file: an opaque label (`file-1` … in size order, never the name), layout, row count, and `identity: byte-exact` or the stop reason as file label, line, column name and rule. Then run a keyed scrub in memory with a fresh random 32-byte key from `SecureRandom` (never printed, never saved), discard the output, and print whether the self leak check passed.
- `scripts/scrub-samples census`: print the census tables.

The real file names may themselves hold account numbers or names. The program gives the engine the label as the `ExportFile` name, so no message, exception or stack trace can carry a real name; it never prints a path below the folder.

Neither subcommand writes anything anywhere. Output goes to the terminal only. A folder that does not exist is a clear error.

### 4. Run it on the real exports

Run both subcommands. Put in the handoff note: per file label the layout, row count and result; the number of distinct shapes per layout; and each stop as label, line, column and rule. The shape tables themselves are safe by construction, but do not paste them into the handoff note: say how many there are.

If the engine stops on a real file:
- If the cause is strictness about form (a number style, a preamble detail, a column the layout treats too narrowly) and the fix cannot let more input text through, fix it with an invented-input test and run again.
- If the fix would copy anything from the input that is copied today only after mapping, or needs a judgement about what is private, do not fix it. Record label, line, column, rule and the shape of the cell (letters as `A`, digits as `9`, punctuation kept) and stop that part.
- An unknown enumerated value: report the column and the count, not the value.

## Acceptance

1. `scripts/check` exits 0 with five summary lines; the new invented-input tests are in `tools`.
2. `scripts/scrub-samples check` on the real folder: every file reports `identity: byte-exact` and the keyed run's self check passes; or each exception is recorded as above.
3. `scripts/scrub-samples census` runs and its output contains no digit and no letter run outside the allow-list, layout words and the census's own labels (assert this in the program before printing: if a shape would violate it, print a count of withheld shapes instead).
4. `git status --short` is empty afterwards: nothing from the real folder is in the repo, and no `samples/` folder exists.

## Out of scope

Choosing rows, cutting overlapping exports, writing `samples/`, `scripts/check-real`, parsers in `core`.
