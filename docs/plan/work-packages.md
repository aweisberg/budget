# Work packages

Each is one agent sitting. "Reads" names the design files the brief will point at. Acceptance always includes `scripts/check` passing; the lines below are what is specific. The lead writes the full brief just before dispatch ([README.md](README.md) §2).

Packages marked **real-data** may open your real exports and report counts only.

## Milestone 1: files become a ledger

| WP | Title | Depends | Reads | Delivers | Accepted when |
| --- | --- | --- | --- | --- | --- |
| 00 | Bootstrap | | 09, 06 §4 | Maven parent, wrapper and the four modules; JUnit; quiet test output; `scripts/check`; Python skeleton with `unittest`; repo guard tests; architecture test | `scripts/check` passes from a clean clone; guard tests fail on a planted `.pem` and a planted `.csv` in a temporary copy |
| 01 | Money and CSV | 00 | 01 §1 | `Money`, amount parsing, `CsvReader` with per-field quoted flag and line numbers, `CsvWriter`, `Check` | Round trip of quirk inputs is byte-exact (CRLF, LF, quoted commas, doubled quotes, no final newline, BOM) |
| 02A | Scrubber engine | 01 | 08 §3, 01 | `budget.tools.scrub`: layouts for the four formats, keyed and identity mappings, recomputation of balances and totals, self leak check; invented input only | Identity-mapping run is byte-exact on invented input; self leak check passes; every stop condition has a test |
| 02B | Census and first real-data run, **real-data** | 02A | 08 §3, 01 | Case-insensitive word mapping and allow-list, census of shapes, `scripts/scrub-samples check` and `census` | Every real file is byte-exact under the identity mapping and passes the keyed self check, or each stop is recorded; nothing written |
| 02C | Row selection, cuts and samples, **real-data** | 02B | 08 §2–§3 | Row selection, two overlapping cuts per file, `scripts/scrub-samples write`, proposed `samples/` | Census shapes all represented; self-checks hold on every sample; samples written but **not committed** |
| | **Gate G1** | | | You read `samples/`; then the lead commits them | |
| 02D | Samples hold every row, **real-data** | 02C | 08 §2–§3 | Selection removed; `write --replace` over every row; parsers run on the full samples | `scripts/check` passes on the full samples, or each failure is a recorded parser finding; user re-reads the samples |
| 03 | Bank of America format | 01, G1 | 01 §2, §6 | `BofaCheckingCsv`, quirk fixtures | Sample parses with all checks passing; each `ERROR` check has a fixture that trips it |
| 04 | Citi format | 01, G1 | 01 §3 | `CitiCardCsv`, quirk fixtures | Identical rows, suffix, credits, unknown status all covered |
| 05 | Robinhood format | 01, G1 | 01 §4 | `RobinhoodCardCsv`, quirk fixtures | Posted, pending, void, balance chain, non-ASCII merchant all covered; the time-shift check fails on a three-hour-shifted copy, including rows pushed across midnight, and passes on a true overlap |
| 05A | Apple Card format | 01, G1 | 01 §5 | `AppleCardCsv`, quirk fixtures | Identical rows, all four types, quoted commas, missing final newline all covered |
| 06 | Storage | 00 | 04 | `Db`, `Migrator`, `V001__init.sql` with the append-only log tables and their triggers, `ArchiveStore` with sidecars, account sync | Migration checksum test; archive write is atomic and read-only; duplicate hash detected |
| 07 | Reconciler | 03–05A | 02 §3–§6 | `Reconciler` with counts, key derivation, generated property tests | The six properties hold over the fixed seed list; the worked example in 02 §9 is a test |
| 07A | Newest download wins | 07 | 02 §3–§4, §9 | Rank by receipt, covering file decides counts, superseded rows leave the ledger with a log record; `unconfirmed_count` dropped from schema and code | New properties hold over the seed list; the revised worked example is a test |
| 08 | Import pipeline | 06, 07 | 02 §1–§2, §7 | `IngestService` running self-checks and cross-file checks, `LedgerService` appending transaction versions under a `change_log` row, import report, withdraw | Overlapping sample cuts import with no duplicates in any order; failed and unrecognised files are archived and reported |
| 09 | Real-data suite, **real-data** | 08 | 08 §4 | `scripts/check-real`, tagged tests, key snapshot | Suite passes on your exports, or every failure is reported as a count with a proposed fix |

## Milestone 2: walking skeleton (import and browse from the terminal, over mutual TLS)

| WP | Title | Depends | Reads | Delivers | Accepted when |
| --- | --- | --- | --- | --- | --- |
| 10 | Protocol types and dispatcher | 08 | 05 | View records, `Formatters`, JSON mapping, `JsonRpcDispatcher`, `MethodRegistry`, `system.hello`, golden-file harness, key rules test | Golden round trip; every error code has a test |
| 11 | First screens | 10 | 05 §8 | `ui.home` (accounts and counts), transactions with month navigation, search and sort, transaction detail with provenance, imports list, import report, upload form | Golden files for each at every `size` |
| 12 | PKI tool | 00 | 06 §1 | `pki init`, `issue-server`, `issue-client`, `show`; PEM and PKCS#12 output | Generated chain verifies; extensions and lifetimes as specified; refuses to write inside a git tree |
| 13 | Server | 10, 12 | 06 §2–§3, 09 §4, §6 | `core.yaml` loading, HTTPS transport, address filter, `PkiSource`, `Main` | The accept and reject matrix in 08 §1 |
| 14 | Client library and controller | 10 | 07, 05 | `rpc.py`, `controller.py`, `budget import` | Controller tests for every `nav` value and the three merges |
| 15 | Client rendering | 14, 11 | 07 | `layout.py`, `views.py`, `term.py` with both backends, field fitting by priority, forms, help overlay | Text snapshots of all golden screens at 50, 80 and 140 columns |
| 16 | Run scripts and end-to-end | 13, 15 | 07 §4, 08 §1, 09 §5 | `scripts/dev/run-core`, `scripts/install-tui`, `scripts/e2e` | `scripts/e2e` imports the samples over mutual TLS and reads back the transactions screen |
| | **Gate G2** | | | You import your real exports and browse them | |

## Milestone 3: categorisation

| WP | Title | Depends | Reads | Delivers | Accepted when |
| --- | --- | --- | --- | --- | --- |
| 17 | Categories and rules engine | 08 | 03 §1–§3 | Category seed, `Condition`, `RuleEngine`, `MerchantNormalizer`, `Categorizer`, `txn_class`, `allocation` | Precedence manual, rule, none; rule order; every operator; normaliser cases |
| 16A | Totals and headers stay on screen (G2 finding) | 15 | 07 §3 | Pinned `total` rows and column header in the client; nothing unreachable by scrolling | A long list shows its total at every scroll position |
| 18 | Categorisation screens (split into 18A: transaction screens, totals without transfers, statement-text toggle; 18B: rules and categories screens) | 17, 11 | 03 §2, 05 | Categorise and note forms, rule from transaction with preview, rules list (edit, move, toggle, delete), categories list, filters by category and uncategorised | Golden files; pending transactions refuse manual decisions |

## Milestone 4: budgets and reports

| WP | Title | Depends | Reads | Delivers | Accepted when |
| --- | --- | --- | --- | --- | --- |
| 19 | Budget maths | 17 | 03 §4 | `BudgetCalculator`, `BudgetService`, monthly aggregates | The worked example in 03 §4; rollover on and off; budget changes mid-history; refunds; transfer exclusion |
| 20 | Budget and report screens | 19, 18 | 05 | Dashboard as `ui.home`, budget edit form, category-by-month spending report with drill-down and a `chart` block with fallback, accounts screen | Golden files at every `size`, with and without `chart` requested |

## Milestone 5: operations

| WP | Title | Depends | Reads | Delivers | Accepted when |
| --- | --- | --- | --- | --- | --- |
| 21 | Export, apply, backup, reparse, rebuild | 20 | 04 §4, 02 §8 | Authored YAML export and apply with dry run, snapshots and retention, scheduler, `ReparseService`, `RebuildService` replaying `change_log` into a new database | Export then apply into an empty home reproduces every report; rebuild leaves keys and overrides intact |
| 21K | Failures logged in full | 21D | 06 §5 | Throwables and stop reasons logged whole; `Trace` removed | A failure line carries the message and cause; routine lines unchanged |
| 24 | Card payments, credits and the view rule | 21K | 03 §4, §5 | Payments identified by format, paired with their bank side, counted by the view rule; credits reduce spending | All-accounts, checking-only and single-card totals agree with the rule on the samples and on the real exports (counts only) |
| 24A | Patterns | 24 | 03 §7 | `screen.patterns`, suggested rules, the `real-data` proposal file | Sample patterns are found; the proposal file applies cleanly |
| 18D | Paging | 24A | 05 | No row cap: lists page by further calls | A list longer than a page is read whole; totals unchanged |
| 20A | Annual spending | 18D | 03 §4, 05 | Spending by year beside spending by month | Year columns equal the sums of their months |
| 24D | No `Refunded` reason | 24C | 03 §1, §5.5 | `Reimbursed` is the one seeded exclusion reason; the exclude form says a refunded purchase needs no excluding | No `Refunded` in the main code; the old sample rule's credit is a refund |
| 27 | What is not spending goes | 21J | 03 §1, §4, §5.5 | Source attributes off the transaction screen; no income kind (`V005`); what is not counted as two lines; household default categories | Monthly spending of the samples identical before and after; no `income` in the main code |
| 27B | Rebuild goes, and the chart | 27 | 02 §8 | `RebuildService`, the replay and what only they used removed; reparse, snapshots and the log stay | No `rebuild` or `replay` in the main code beyond what old databases need read |
| 28 | The plan: a total, and discretionary | 27 | 03 §4.2 | `plan_total` (`V006`), `keeps` on a budget, discretionary on the budget screen and dashboard, the authored file's `plan:` | The worked example of §4.2 figure for figure; the invariant for every month of the samples |
| 28A | Looking ahead | 28 | 03 §4.2 | `screen.ahead`: twelve months of what discretionary will hold, at most and at the usual rate | `ahead` and `likely` equal their formulas for each month |
| 29 | Spending over any date range | 28 | 03 §4 | Spending by category for a day, week, month, 3 or 6 months, year to date, year or two dates | A range's total equals the sum of its days; a month's equals the monthly report |
| 30 | Splits go | 29 | 03 §3, 04 §3 | `txn_split` and the `splits` of the authored file removed; `allocation` is each transaction whole in its category | Every figure of every other test, golden file and snapshot is unchanged |
| 22 | Packaging and service | 16, 21 | 09 §5, 06 §1 | `scripts/build-dist` with baking and `jlink`, `install-core`, `uninstall-core`, operations guide | Distribution starts from a clean folder with no JDK on the path; missing PKI folder fails with a clear message |
| | **Gate G3** | | | You install on the always-on Mac and connect from another machine | |

## Milestone 6: integrity and extras

| WP | Title | Depends | Reads | Delivers | Accepted when |
| --- | --- | --- | --- | --- | --- |
| ~~23~~ | ~~Integrity screen~~ | | | cut 2026-12-09: not needed to track spending against a budget | |
| ~~25~~ | ~~Splits and bulk categorise~~ | | | cut 2026-12-09: not needed to track spending against a budget | |
| ~~26~~ | ~~Inbox folder~~ | | | cut 2026-12-09: not needed to track spending against a budget | |
| | **Gate G4** | | | Final acceptance | |

## Order and what can move

The order above is the default. Packages 12 (PKI) and 06 (storage) depend on little and can be pulled forward to fill a usage window that is too small for the next package in line. Milestone 6 packages are independent of each other.
