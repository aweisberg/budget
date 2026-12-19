# WP-02A: Scrubber engine

Branch: `wp/02a-scrubber-engine`. **Not `real-data`**: do not open `~/budget-data` or `~/budget-secrets`. Everything here is built and tested on invented input. The run against the real exports is WP-02B.

## Goal

The scrubber of `docs/design/08-testing.md` §3 as a pure library in `tools`: it takes export files as bytes and returns scrubbed files as bytes, deny by default. This is the only code path from real data to the repo, so correctness and refusal to guess matter more than convenience.

## Read

- `docs/design/08-testing.md` §3 (the specification; the additions dated 2026-12-07 are part of it)
- `docs/design/01-data-sources.md` §2–§5: the four file shapes, their columns and self-checks. You are not building parsers; you need the column roles and the balance rules.
- `core/src/main/java/budget/core/csv/` and `budget/core/model/Money.java`: use these, do not write another CSV reader.

## State of the repo

WP-00 and WP-01 are merged. `tools` depends on `core`. `tools` holds the guards in `budget.tools.guard`. There are no format parsers yet and you must not add any to `core`.

## Deliver

Package `budget.tools.scrub`, no new dependencies, no I/O in the library (bytes in, bytes out), no clock.

### 1. Layouts

One layout per format, chosen by exact header match as in 01 (`bofa-checking-csv`, `citi-card-csv`, `robinhood-card-csv`, `apple-card-csv`). A file no layout claims stops the run. A layout says, for each column, what the cell is:

| Role | Treatment |
| --- | --- |
| `DATE` (with its pattern) | Shifted |
| `TIME` | Robinhood `Time`: copied unchanged after checking it has the form `h:mm AM` or `h:mm PM`; any other shape stops the run |
| `AMOUNT` | Mapped by absolute value; sign and the cell's number style (thousands separators, quoting) kept |
| `DERIVED` | Balances, BofA summary totals, Robinhood `Points`: recomputed, never copied |
| `ENUM` (with its allowed values) | Kept if listed, otherwise the run stops, naming file, line and column but not the value |
| `TEXT` | Token rules below |

Enumerations: Citi `Status` {`Cleared`}; Robinhood `Status` {`Posted`, `Pending`, `Declined`, `Other`} and `Type` {`Purchase`, `Refund`, `Payment`, `Fee`, `Other`}; Apple `Type` {`Purchase`, `Debit`, `Payment`, `Credit`}. Apple `Category` is `TEXT`. Empty cells stay empty in every role.

Structure is kept exactly: BOM, line ends, quoting of every field, header and preamble text, field counts. A row with the wrong number of fields stops the run. The BofA preamble is handled by its layout: the two `as of MM/DD/YYYY` dates (and the same text in the beginning-balance row) are shifted, the four summary amounts are `DERIVED`.

### 2. Mappings

Behind one interface with two implementations: keyed (HMAC-SHA256 over the token, key supplied by the caller) and identity.

- **Dates**: one whole number of weeks for the whole run, taken from the key: 1 to 104 weeks earlier.
- **Amounts**: each distinct absolute value in cents maps to a value with the same number of digits; zero stays zero; the same value maps the same way in every file of the run.
- **Letter runs** in `TEXT` cells (maximal runs of Unicode letters): kept if on the allow-list, compared exactly including case; otherwise replaced by an invented pronounceable word of the same length and the same capitalisation pattern, ASCII letters only.
- **Digit runs** in `TEXT` cells: replaced by digits of the same length.
- Everything else in a `TEXT` cell (punctuation, spaces, symbols such as `’`) is kept.
- The same input token gives the same output token everywhere in a run.
- **No accidental leaks**: before mapping, collect every letter run and digit run of the whole input. A generated word or digit string that equals an input run of four or more letters (ignoring case) or five or more digits is regenerated with the next counter until it does not. Mapped amounts obey the same digit rule.

The allow-list is `tools/src/main/resources/scrub/allow-list.txt`, one token per line. Start it with exactly the structural words that appear in the description shapes of 01 §2–§5 (for example `DES`, `ID`, `INDN`, `CO`, `PPD`, `WEB`, `CCD`, `Check`, `null`, `AUTOPAY`, `RAUTOPAY`, `AUTO`, `PMT`, `PAYMENT`, `THANK`, `YOU`, `Refund`, `BKOFAMERICA`, `ATM`, `WITHDRWL`, `MOBILE`, `DEPOSIT`, `Zelle`, `Conf`, `WIRE`, `TRN`, `USA`, and runs consisting only of `X`). Take nothing from anywhere else. Invented names in the 01 examples (people, merchants, towns) do not go on the list.

### 3. Recomputation

Runs after mapping and after an optional row-selection step (a function from a layout's rows to the rows to keep; identity by default, WP-02B supplies the real one), so it must work on whatever rows remain.

- **BofA**: beginning balance is the mapped original; each row's balance is the previous plus the row's amount; summary credits, debits and ending balance follow from the rows. All five self-checks of 01 §2 hold on the output.
- **Robinhood**: over posted rows in chronological order (the file reversed). The balance before the oldest kept posted row is its original balance minus its original amount, mapped as an amount; each posted balance is the previous plus the row's amount. `Points` is the original points scaled by new amount over old amount, rounded half away from zero; zero stays zero.
- With the identity mapping and no selection, recomputation must reproduce the input exactly. If it would not (the input's own chain does not hold), the run stops and says which file and line.

### 4. Self leak check

After writing, compare output with input: no maximal letter run of four or more letters from the input (ignoring case) and no digit run of five or more digits appears as a run in the output, unless the letter run is on the allow-list or comes from the layout's own header, preamble or enumerations. A hit stops the run and reports file, line and column only.

### 5. Reporting

Every message, exception and log line from this package carries file name, line, column name and counts only. Never cell text, tokens or amounts, in either direction. Tests assert this for each stop condition.

## Tests

Invented input only, written by you in the shapes of the 01 examples (do not reuse the example names). Inline strings or files under `tools/src/test/resources/scrub/`.

- Identity run is byte-exact for a file of each format, including: CRLF with thousands separators (BofA), no final newline (Apple), a non-ASCII punctuation mark, identical rows, pending and declined Robinhood rows, a BOM.
- Keyed run with a fixed key: structure kept (same field count, quoting, line ends per line); every self-check listed in 01 for BofA and the Robinhood balance chain hold on the output; identical rows stay identical; a payment amount appearing in two files maps to the same value; the Citi ` null XXXXXXXXXXXX` suffix survives with new digits; dates all move by the same whole number of weeks.
- Two different keys give different output; the same key gives the same output.
- Each stop condition: unknown header, wrong field count, unknown enum value, broken input balance chain, a planted leak caught by the self check.
- The collision rule: force a generator collision and show it is regenerated.
- Row selection hook: drop rows from a BofA and a Robinhood file and show the recomputed chain and totals hold.
- Output of a keyed run over the test inputs contains none of the input's invented names.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/check tools` shows the new tests counted and passing.
3. `git status --short` is empty afterwards.

## Out of scope

The census, choosing which rows go into samples, cutting overlapping exports, `scripts/scrub-samples`, reading any folder, writing `samples/`. Parsers in `core`. Changes to `core`, the build or `scripts/`.

## Notes

- This package is dense. If you are past about 900 lines with work left, finish the current step, commit, and say in the handoff note what remains rather than cutting tests.
- If a rule here or in 08 §3 is ambiguous in a way that could let input text through, choose the stricter reading and note it.
