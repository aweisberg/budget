# Budget app design

Status: **draft for review**. Nothing is built yet. This page is the review entry point: it holds the shape of the system, the decisions that are expensive to change, and the questions I need answered. The numbered files are the specifications agents will build against.

| File | Contents |
| --- | --- |
| [01-data-sources.md](01-data-sources.md) | What each bank export looks like and how it maps to one canonical form |
| [02-ingest-ledger.md](02-ingest-ledger.md) | Archive, import pipeline, de-duplication, pending rows, integrity checks, reparse |
| [03-domain.md](03-domain.md) | Categories, rules, budgets and rollover maths, transfers |
| [04-storage.md](04-storage.md) | SQLite schema, derived versus authored data, backups |
| [05-protocol.md](05-protocol.md) | JSON-RPC transport and the server-driven UI protocol |
| [06-security.md](06-security.md) | Certificates, mutual TLS, network exposure, repo guards |
| [07-tui.md](07-tui.md) | The Python terminal client |
| [08-testing.md](08-testing.md) | Test strategy, scrubbed fixtures, the local real-data suite |
| [09-build-deploy.md](09-build-deploy.md) | Modules, dependencies, packaging, launchd |
| [10-web.md](10-web.md) | The web client for Safari, served by the core |
| [../plan/README.md](../plan/README.md) | How the build is run with Opus agents, and the work packages |

## 1. The system in one picture

```
 any Mac on the home network                 always-on Mac
┌────────────────────────────┐   HTTPS, TLS 1.3, client cert   ┌──────────────────────────────────────┐
│ budget  (Python, curses)   │ ───── JSON-RPC 2.0 ───────────▶ │ budget-core  (Java 25, launchd)      │
│  renders screens and forms │ ◀──── screens, forms ────────── │  rpc → view → services → SQLite      │
│  holds no data, no logic   │                                 │  archive/  every original file       │
└────────────────────────────┘                                 │  budget.sqlite3                      │
 later: a web page in Safari                                   │  core.yaml  hand-edited config       │
                                                               └──────────────────────────────────────┘
```

Three things get built: the **core** (Java service), the **TUI** (Python), and a small **PKI tool** (Java) that creates the certificates the builds bake in.

## 2. Decisions that shape everything else

### 2.1 The UI is driven by the core
The core does not return data for the UI to work on. It returns **screens** made of a few kinds of block (a list of records, a detail view, headline numbers, text), with every value already sorted, filtered and formatted, and a list of actions (label, role, the RPC call to make). Input is collected through **forms** the core sends on demand, already filled with defaults and choices in the order the core wants. The UI keeps only a navigation stack and a cursor.

The split is: the core decides **what** is shown and what matters most; each client decides **how it fits**. Every field in a list carries a role (title, value, subtitle and so on) and a priority. A wide terminal draws all of them as columns, a narrow one drops the least important, and a phone draws two-line cells. The core sends the same screen to each. This is a deliberate step back from "the core picks the columns": only the client knows its real space.

The consequence is that a new report, field, filter or workflow is a Java change only. A new client implements four block types, forms and actions, and then works with everything. Details in [05-protocol.md](05-protocol.md).

### 2.2 Two kinds of data: derived and authored
- **Derived** data can always be recomputed: parsed rows, the transaction ledger, the category each rule assigns. It comes from the archive of original files.
- **Authored** data is what you decide: categories, rules, budgets, manual category choices, notes. It cannot be recomputed, so it is backed up, exportable as YAML, and never deleted.

The database is a log: every import, every version of every transaction and every decision is kept, and nothing is updated or deleted. A `reparse` re-reads the archived originals with the current parsers and appends what changed, which is what makes "recheck the originals later" real.

### 2.3 Transactions get a stable key computed from the bank's own data
None of the three exports carries a transaction ID, and the Citi export contains genuinely identical rows (same day, merchant and amount, up to four times). Exports also overlap: a year-to-date file downloaded twice repeats everything in the first download.

Each transaction's key is a hash of the account and the fields that identify it (date, description, amount, and a few more per source). Different amounts always mean different transactions. Rows that agree on every identifying field cannot be told apart, so they are one transaction with a **count**: the list shows it once, marked `×2`, with the total. The count is the largest number of such rows in any single file, so an overlapping export never inflates it and a later export with one more raises it by one. The result does not depend on the order files are imported in, and importing the same file twice changes nothing. Because the key depends only on the bank's data, your manual decisions stay attached across rebuilds. Details in [02-ingest-ledger.md](02-ingest-ledger.md).

Pending rows (Robinhood has them; they lack the statement description and their amount can change) are treated as provisional: only the newest export's pending rows are shown, and they are replaced when they post.

### 2.4 Security in three layers
1. The core listens on IPv4 only and refuses any peer whose address is not private (RFC 1918) or loopback.
2. TLS 1.3 with a server certificate issued by your own private CA. Clients trust only that CA.
3. The core requires a client certificate issued by the same CA. No certificate, no response.

The CA, server and client certificates live in a folder outside the repo and are copied into build outputs only. Details in [06-security.md](06-security.md).

### 2.5 Few dependencies, all long-lived
Java 25 (LTS), Maven, SQLite through `sqlite-jdbc`, Jackson for JSON and YAML, JUnit 5, and BouncyCastle in the PKI tool only. The HTTPS server is the one in the JDK. CSV parsing and schema migration are small pieces of our own code. The Python client uses the standard library only (`curses`, `ssl`, `http.client`, `json`) and runs on the Python 3.9 that macOS developer tools install.

## 3. What I found in your exports

Measured on your five export files. Full catalogue in [01-data-sources.md](01-data-sources.md).

| | Bank of America | Citi | Robinhood | Apple Card |
| --- | --- | --- | --- | --- |
| Rows | 204 over 17 months | 1,265 over 2 files, 23 months | 1,246 over 13 months | 391 over 31 months |
| Sign of a purchase | negative | positive, in `Debit` | positive | positive |
| Row order | oldest first | newest first | newest first, by posting order | newest first, by clearing date |
| Running balance | every row | none | every posted row | none |
| Self-check available | summary totals and balance chain; all hold | none | balance chain; holds on all 1,226 posted rows | none |
| Rows that share a whole identity | none | 59 groups (56 pairs, 2 threes, 1 four), 63 extra rows | 3 posted groups (2 pairs, 1 four), 5 extra rows, once the time is counted | 3 groups (2 pairs, 1 four), 5 extra rows |
| Statuses | posted only | `Cleared` only | Posted, Pending (4), Declined (15), Other (1) | cleared only |
| Extras | ACH detail packed in the description | a ` null XXXXXXXXXXXX1234` suffix on 42% of rows | cardholder (two people), time, points, clean merchant name | clearing date, Apple's category, clean merchant name |

**On identical rows.** They are repeated real charges, not export noise, as far as the files can show:
- Robinhood's copies each have their own running balance, and the balance chain only holds with all of them. Most also have their own time, which is why the time is part of what identifies a Robinhood transaction.
- Citi's are concentrated in three merchants that bill small equal amounts repeatedly (51 of 59 groups). Three statement cycles that contain 15 of the extra rows add up to that month's autopay to the cent with the rows kept, and no cycle adds up only with them removed. (I could not reconcile the other cycles either way, because the CSV date is not the posting date.)
- Within one file the copies are always on adjacent lines.
- The two Citi files do not overlap, so there are no cross-file duplicates in the current data.

Card payments line up across accounts: all 32 card-side payments that fall inside the period the checking export covers have a checking debit of the same amount within four days. One Citi payment in checking has no card-side partner in these files, which is the kind of gap the integrity screen is meant to show. Matching makes it possible to exclude transfers from spending and to detect a missing export.

The exports are real, not scrubbed. On 2026-12-07 all five were moved out of the repo to `~/budget-data/exports/`, and `.gitignore` blocks bank exports anywhere outside the fixture folders. `samples/` will be produced by the scrubber and reviewed by you (gate G1).

## 4. Scope

**First release**
- Import of the three CSV formats by upload from the TUI (`budget import FILE...`), with archive, self-checks and an import report.
- Ledger across accounts with search and filters.
- Categories, rules (match on merchant, description, account, amount), manual categorisation, notes.
- Monthly budgets per category with optional rollover; a dashboard of budget against actual; a category-by-month spending report.
- Core as a launchd service; nightly database backup; YAML export and re-import of everything authored.
- Integrity screen: failed checks, charges a newer download superseded (from the log), unmatched card payments, stale accounts, certificate expiry.

**Designed for, built later**
- A drop folder on the core Mac that imports whatever lands in it.
- More sources: each is one new `SourceFormat` class plus fixtures. OFX, Plaid and alert emails fit the same pipeline; alert emails would enter as provisional rows the way pending rows do.
- A web page for Safari on the phone, against the same protocol (user, 2026-12-11, in place of an iOS app: "I don't have an Apple developer subscription and apple makes loading an iOS app a huge pain"). Every feature is therefore reached through the protocol alone, Claude included: a client runs nothing but screens.

**Not planned**
- Access from outside the house, multiple users, investments, encryption at rest.

## 5. Decisions (answered 2026-12-07)

| # | Question | Decision |
| --- | --- | --- |
| 1 | Where real exports live | `~/budget-data/exports/` on the development Mac. The local-only suite reads it through `BUDGET_REAL_DATA`. |
| 2 | Certificate folder | `~/budget-secrets/pki`, overridable with `BUDGET_PKI_DIR`. |
| 3 | Machines | The always-on Mac is a separate Mac mini; development is on the laptop for now and will move. The server certificate names both machines, so the core can run on either. Hostnames go in `pki.yaml` in the PKI folder, not in this repo. |
| 4 | Rollover | Deficits carry forward as well as surpluses. |
| 5 | Server certificate lifetime | 825 days, with a dashboard warning from 60 days before expiry. |
| 6 | Cardholder | Stored per transaction, usable in filters and rules. One shared budget. |
| 7 | Export habits | Any file is complete between its first and last date. Files may overlap in any way; imports de-duplicate and always add what is new. |
| 8 | Commits | Agents commit to local work-package branches; the lead merges to `main`. Nothing is pushed. |
| 9 | Untracked cards | Apple Card becomes a fourth tracked source. Payments to cards that stay untracked count as spending in a category you choose. |
| 10 | Identical rows | The bank data is taken as accurate. Amounts tell charges apart; rows that are otherwise identical are one transaction with a count. |
| 11 | Robinhood time | Part of the key. An import that looks time-shifted against existing data stops and reports. |

**Why 825 days.** Loading the app yourself does avoid App Store review, but the 825-day limit is not a review rule. iOS applies it when the app opens the TLS connection, however the app was installed. An app can replace the system's certificate check with its own, at the price of more security code in the client, which is the kind of code this design tries to keep out of clients. Keeping the server certificate at 825 days costs one renewal command and a redeploy about every two years, with a warning on the dashboard beforehand.

## 6. Risks I am carrying

- **Whether Robinhood's `Date` and `Time` follow the phone's time zone** is unknown. A second full export two days after the first reproduced every posted row's date and time exactly, but both were made in the same zone. The time is in the key anyway, by your decision, because it separates most otherwise identical charges. The guard is an import check: a file whose rows match existing ones except for a constant time shift is refused with a report. The check needs overlap to see anything, so an export that overlaps nothing and was made in another zone gets in, and the conflict is reported when the next overlapping export arrives.
- **Whether Citi ever rewrites a description after the fact** is unknown for the same reason, with the same safety net.
- **The scrubber is the one place real data could leak into the repo.** It is built deny-by-default, its output is a small slice, and you review that output before it is committed. See [08-testing.md](08-testing.md).
