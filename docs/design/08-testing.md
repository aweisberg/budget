# 08 Testing

## 1. Layers

| Layer | What it proves | Uses |
| --- | --- | --- |
| Unit, pure code | CSV reader, money, each parser, reconciler, rules, normaliser, budget maths, formatters | In-memory inputs, fixtures |
| Store | Migrations, repositories, archive | A real SQLite file in a temporary folder; no mocks |
| Service | Import pipeline, withdraw, reparse, categoriser, export and apply | Temporary `$BUDGET_HOME`, sample files, a fixed `Clock` |
| Protocol | Every screen and form against golden JSON; reserved-key and duplicate-key rule | `protocol/golden/` |
| Server | Mutual TLS accept and reject matrix, address filter, size limit | Certificates generated per test run |
| Client | Layout, views, controller | Golden JSON and text snapshots |
| End to end | Real core process, generated certificates, sample import, the real client through `MemoryTerm`. A step that fails is named, its temporary folder is kept and the end of each log in it is printed (WP-49) | `scripts/e2e` |
| Guards | No certificates, keys or bank exports in the repo; package dependency rules | Module `tools` |
| Real data, local only | Your actual files parse, reconcile and keep their keys | `BUDGET_REAL_DATA` |

`scripts/check` runs everything except the last row and prints one summary line per suite. Output is quiet on success so agents do not spend tokens reading it.

Rules for all tests: no network beyond loopback, no real clock (inject `java.time.Clock`), no dependence on the machine's time zone or locale, temporary folders only.

### Reconciler properties
Beyond examples, generated tests build random sets of overlapping files from a pool of observations (including identical rows and pending rows) and assert the six properties in [02-ingest-ledger.md](02-ingest-ledger.md) §4. A fixed seed list keeps them reproducible.

### Server reject matrix
Accepted: valid client certificate from the CA. Rejected: no client certificate; a certificate from a different CA; a self-signed client certificate; an expired client certificate; plain HTTP; TLS 1.2; a peer address outside `allowed_networks` (tested on the filter directly).

## 2. Fixtures

Two kinds, both committed.

**Quirk fixtures**, written by hand, a few lines each, one per behaviour: `core/src/test/resources/formats/<format>/<case>.csv`. Examples: quoted commas, the Citi suffix, four identical rows, a BofA file whose totals do not add up, a Robinhood pending row that later posts with a different amount, an unknown status value, a missing final newline, a UTF-8 byte-order mark.

**Scrubbed samples** in `samples/`, produced from your real exports by the scrubber, so that tests see realistic shapes and volumes: about 200 rows per source (all four), and for each source two overlapping cuts (an earlier export and a later one) to exercise re-import.

Decided by the user, 2026-12-07: `samples/` holds **every row** of the real exports, scrubbed, not a selection, so that unusual rows are always in front of the tests. Each input file is still written as two overlapping cuts.

## 3. The scrubber

`tools` module, run by `scripts/scrub-samples`. It reads `$BUDGET_REAL_DATA` and writes `samples/`. It is the only code path from real data to the repo, so it is **deny by default**: nothing is copied from the input unless a rule allows it.

| Input | Output |
| --- | --- |
| Structure: delimiters, quoting of each field, line ends, header and preamble text, column order | Kept exactly |
| Enumerated columns (`Status`, `Type`) | Kept if the value is in the format's known list; otherwise the run stops |
| Dates | All shifted by one random whole number of weeks, the same for every file |
| Amounts | Each distinct absolute value maps to a random value with the same number of digits; sign kept; zero stays zero |
| Balances, BofA summary totals, Robinhood points | Recomputed from the new amounts so every self-check still holds |
| Runs of letters | Kept only if on the structural allow-list (`DES`, `ID`, `INDN`, `CO`, `PPD`, `Check`, `null`, `AUTOPAY`, `PAYMENT`, `Refund`, processor tags, runs of `X`, and so on). Otherwise replaced by an invented word of the same length and capitalisation |
| Runs of digits | Replaced by random digits of the same length |
| Punctuation and spaces | Kept |

Additions decided 2026-12-07, when the scrubber was briefed:
- Robinhood `Time` is copied unchanged (it must have the form `h:mm AM` or `h:mm PM`). With dates shifted and everything else replaced, a time of day identifies nothing.
- Apple `Category` is treated as text, not as an enumeration.
- A word maps to the same invented word whatever its case, with the capitalisation pattern kept, and the allow-list compares ignoring case.
- Before mapping, every letter run and digit run of the input is collected; a generated token that equals an input run of four or more letters or five or more digits is regenerated, so the self check cannot fail by chance.
- Robinhood `Points` is the original scaled by new amount over old amount.
- The scrubber writes every row of a file and recomputes over all of them. Only the samples run leaves rows out, by cutting a file in two (below), and it recomputes each cut's summary itself, so a cut still passes its self-checks. (The scrubber's own row selection was removed in WP-21I: nothing but its tests used it.)
- Recomputed cells (balances, BofA summary totals, Robinhood points) are exempt from the self check. They are sums and ratios of the new amounts, so a match with an unrelated input number is chance, and without the exemption most whole-file runs fail. Every other cell is checked.
- Each input file is written as two overlapping cuts, early and late, at boundaries that never split a day. Balances are recomputed once before cutting; each BofA cut gets its own preamble.

- The same input token always maps to the same output token within a run, using an HMAC with a random key that is never saved. Identical rows stay identical, a merchant keeps one invented name across all three files, and a card payment keeps matching amounts on both sides.
- Rows are then selected: enough to cover every structural shape the census finds, all pending and void rows, several identical-row groups, several cross-account payment pairs, and a shared three-month window.
- After writing, the scrubber checks its own output: no letter run of four or more characters from the input, and no digit run of five or more, appears in the output unless allow-listed.
- **Review gate**: the samples are not committed until you have read them. The canary hook ([06-security.md](06-security.md)) is a second check.

The scrubber's own unit tests use invented input. One of them runs the scrubber with identity mappings and requires byte-for-byte equal output, which proves the reader and writer preserve structure.

## 4. The local real-data suite

`scripts/check-real` runs JUnit tests tagged `real` when `BUDGET_REAL_DATA` points at a folder of original files (your exports folder, or the core's `archive/`). It never runs as part of `scripts/check`.

1. Every file is claimed by exactly one format, parses, and passes all `ERROR` checks.
2. Reading and rewriting each file with identity mappings reproduces it byte for byte.
3. Importing everything into a temporary home, then importing it all again, changes nothing.
4. Three different import orders give identical ledgers.
5. **Key stability**: the set of transaction keys is compared with a snapshot stored beside the real data (`$BUDGET_REAL_DATA/.snapshots/`). A key that existed and is now gone fails the test. The snapshot is refreshed only by an explicit flag.
6. Census: every structural shape found in the real files has a representative in `samples/`; missing shapes are listed.
7. Every card payment on a card account has a partner in checking where the dates are covered.

Failure messages contain file names, line numbers, counts and shapes (letters as `A`, digits as `9`), never row text. Agents run this suite only in work packages marked `real-data`, and report counts only.
