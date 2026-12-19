# 02 Ingest and ledger

How a downloaded file becomes transactions, and why importing is safe to repeat.

## 1. Archive

Every file handed to the core is archived **before anything else looks at it**, whether or not it later parses.

- Location: `$BUDGET_HOME/archive/<yyyy-mm of receipt>/<first 16 hex of sha256>_<sanitised original name>`.
- Beside it, a sidecar `<same name>.meta.json` with `sha256`, `original_name`, `size_bytes`, `received_at` (UTC), `channel` (`upload`, the one way a file comes in), and later `account_id`. Nothing reads a sidecar back (WP-27B); it is there so that the archive folder says what each file is without the database.
- Written to a temporary name, fsynced, renamed, then made read-only. Archived bytes are never modified or deleted by the core.
- A file whose sha256 is already archived is a **duplicate**: nothing is written and the report says so.

## 2. Import pipeline

`IngestService.ingest(bytes, originalName, channel, accountIdOrNull)` runs these steps. Steps 3 to 7 are one database transaction.

1. Hash. Write a `change_log` row of kind `import`: every attempt gets one, and everything the attempt writes points to it. If the hash is known, the row notes the duplicate and the existing file's report is returned marked `duplicate`.
2. Archive (§1) and insert the `import_file` row, which holds the archive path and never changes. Each later step that settles the file's status adds an `import_file_state` row.
3. Detect the format. Exactly one registered `SourceFormat` must claim the file, otherwise status `unrecognized`.
4. Resolve the account. If one configured account uses the format, take it. If several do and none was given, status `needs_account`; the UI gets a form and calls `import.assign`.
5. Parse, then run the format's cross-file checks against the account's accepted files ([01-data-sources.md](01-data-sources.md) §6). Store every `RawRecord` with its observation columns. If any `ERROR` check failed, status `failed` and stop; the file contributes nothing.
6. Status `accepted`. Recompute the account's ledger (§4) and append the difference to the transaction log (§4.1).
7. Re-run categorisation for transactions that were added or changed ([03-domain.md](03-domain.md)).
8. Return the import report (§7).

Offering the bytes of a withdrawn file again **restores** it: an `import` change marked `restored`, then steps 5 and 6 again, into the account given or else the one it was withdrawn from. It keeps its original `received_at`, so it ranks where it did. If steps 3 to 6 of an import fail, the archived file, its `import_file` row and its `import` change remain, and offering the bytes again resumes that file.

An accepted file can later be **withdrawn** (wrong file, wrong account). Its bytes stay archived, a new state row says `withdrawn` under a `withdraw` change, and the account's ledger is recomputed without it. Transactions only that file supported get a `remove` version; importing the file's rows again later brings them back as new versions.

## 3. One transaction per identity, with a count

The banks give no transaction IDs, and some charges repeat exactly: same day, same description, same amount. Rows like that cannot be told apart, so the ledger does not pretend to. (Decided 2026-12-07.)

```
key   = "t" + first 24 chars of lowercase base32( SHA-256( account_id ␟ class ␟ identity ) )
class = "posted" or "pending";  ␟ = U+001F
count = how many times the bank charged it
```

- A ledger transaction is one **identity** on one account. The amount is part of every identity, so two charges on the same day with different amounts are two transactions.
- When rows share a whole identity, they are one transaction with `count` greater than 1. Its total is `amount × count`. The list shows it once, marked `×2`, with the total; the detail screen lists every source row, including whatever does differ between copies, such as Robinhood's time and balance.
- A category, note or rule result applies to the transaction, so to all its copies. The one way to treat copies differently is to hide some of them.

**The count rule.** A transaction's `count` is the largest number of rows with that identity found in any single accepted file, unless a more recently received file covers that day, in which case that file decides (§4). Seeing the same two rows again in an overlapping export leaves the count at 2. A later export with three raises it to 3. A later export that covers the day and lists one lowers it to 1, and one that lists none removes the transaction. Every such change is a new version in the log, so nothing is lost by it.

## 4. The ledger is a pure function of the accepted files

`Reconciler.reconcile(accountId, files) → List<LedgerTxn>` takes all accepted files of one account and returns its whole ledger. It reads no database and no clock. Because the data is small (thousands of rows per account), the core **recomputes the whole account on every import** and appends the difference to the `txn` log (§4.1). There is no separate incremental path that could drift from the definition.

Definitions (the newest-download rule was decided by the user, 2026-12-07: a fresh download resolves what it covers automatically, and the log keeps the record):
- **File rank**: files are ordered by (`received_at`, sha256). The most recently received file is the **newest**: it is the freshest statement of what the bank says. The dates inside a file do not affect its rank, so a fresh download of an old period outranks an earlier download of a later one.
- **Covering file**: a file *covers* a date when the date lies strictly inside the file's posted dates (`min < date < max`). The first and last day of a file may be partial, so they are not covered.
- **Posted transactions**: for an identity dated `d`, let F be the highest-ranked file that covers `d`.
  - If there is no such file, `count` is the largest number of rows with that identity in any single file.
  - If there is, `count` is the largest number of rows with that identity in F or in any file ranked above F. Files below F no longer count for that day: F is a newer and complete statement of it.
  - An identity whose count comes out 0 is not a transaction. If it was one before, the log gets a `remove` version under the import that caused it, and it comes back if that file is withdrawn.
  - Date, amount and description are fixed by the identity. `merchantHint`, `attrs` and the display position come from the highest-ranked file that contains the identity; where its copies disagree on an attribute, only the attributes on which they agree are kept, and the first copy's `merchantHint`.
- **Pending transactions**: a pending identity dated `d` is a transaction when the highest-ranked file whose latest observation date is `d` or later lists it as pending; its count is the number of such rows in that file. So a newer export that reaches that day and no longer lists the row ends it, which is what happens when it posts, changes amount or is cancelled, while a fresh download of an older period leaves it alone.
- **Sources**: each transaction records every raw record that observed it (`txn_source`), oldest file first, which is the provenance shown on the detail screen.
- **Superseded**: a posted row in a lower-ranked file that the rule above no longer counts. Nothing is stored for it in the ledger; the import report counts the charges an import superseded, and the transaction's history in the log shows the version before.
- **Display order** within an account: date, then the order in which transactions first entered the ledger (the id of the key's first version). The reconciler returns each import's new transactions in file rank and chronological order, and they are appended in that order. The position is not stored on the version, so a transaction keeps its place for ever and a new, earlier-dated one changes nothing else.

Properties, each enforced by a test:
1. **Idempotent**: reconciling the same set twice gives the same ledger, and adding the same rows again as a newer file changes nothing but provenance.
2. **Order-independent**: the same files, each with its own `received_at`, give the same ledger in whatever order they are passed, byte for byte.
3. **Monotone where not covered**: adding a file never removes a posted transaction or lowers its count on a date that file does not cover.
4. **Count rule**: for every identity, `count` is as defined above; in particular with no covering file it equals the largest number of rows with that identity in any single file.
5. **Withdrawal**: reconciling without a file equals never having imported it, so anything that file superseded is back.
6. **Totals**: for a single file, the sum of `amount × count` over its transactions equals the sum of its posted rows.
7. **Newest wins**: if the newest file covers a date, the posted transactions on that date are exactly that file's rows for it.

## 4.1 The ledger's history is a log

Decided by the user, 2026-12-07. Schema in [04-storage.md](04-storage.md) §3.

- `txn` holds every version of every transaction. Nothing in it is updated or deleted.
- After each reconcile the core compares the result with `txn_current` and appends, under the change that caused it:
  - `add` for a key that is not current. If the key existed before and was removed, `prev_id` is that removal;
  - `change` for a current key whose status, date, amount, count, description, merchant hint or attributes differ, copying all columns. Which file is the newest to list a transaction is not stored on it (that is in `txn_source`), so repeating known rows in a later export writes nothing;
  - `remove` for a current key the result no longer has, copying the version it removes. This is how a pending transaction leaves.
- A key with no difference gets no row.
- The first version of a key names the change that introduced the transaction; that change names the file; the file row gives the archive path.
- The reconciler stays pure. The log records results and is never an input to it.

Two more properties, each enforced by a test:

8. **Current equals computed**: after any sequence of imports, withdrawals and reparses, `txn_current` for an account equals `reconcile` over its accepted files.
9. **Nothing is lost**: after any such sequence every earlier version is still present and unchanged, and replaying the versions up to any change gives the ledger as it stood then.

## 5. Pending rows and your decisions

Pending transactions are categorised by rules like any other and count as spending, shown with a marker. They cannot take manual decisions (category override, note): the form explains that the transaction has not posted. The reason is that no reliable link exists between a pending row and the posted row that replaces it; the description appears and the amount can change.

## 6. What may not change

A transaction's key depends on two things: the account ID in `core.yaml` and the format's identity definition. These are frozen once real data is in. The local real-data suite keeps a snapshot of all keys and fails if any existing key disappears ([08-testing.md](08-testing.md)).

`merchantHint`, `attrs`, row ordering, the normaliser, rules and all display logic can change freely; they are not part of the key.

## 7. Import report

Stored as JSON on the `import_file` row and shown as a screen.

```
file        original name, size, sha256 (short), received, channel
outcome     accepted | duplicate | failed | unrecognized | needs_account
format      id, parser version          account   id, name
dates       first and last date in the file
rows        total, posted, pending, void
ledger      charges added, charges already known, pending replaced, charges superseded (count lowered or removed)
checks      id, severity, passed, message          (all of them, failures first)
```
"Charges" counts copies, so a row that raises a count from 2 to 3 is one charge added.

**The lines a failed check names** (user, 2026-12-08: "include a few context lines around, include line numbers prefixing each line, and an indication of which line is the alleged problem line"). Under the file's details and above the list of checks, the report screen shows, for each check that did not pass and names a line, that line of the file with the three before it and the three after it, each prefixed by its line number, the named line marked `>`:

```
citi.date (error, line 214): date is not a valid MM/DD/YYYY
    213  Cleared,03/02/2024,TEA,1.00,
  > 214  Cleared,13/45/2024,SCONE,1.00,
    215  Cleared,03/03/2024,BOOKS,30.00,
```

- The lines are not stored: they are read from the archived file when the report is shown, so every earlier import shows them too. One function makes the excerpt for the screen, the `budget import` output and the log (06 §5).
- Lines are the file's physical lines as the CSV reader counts them, whole and with their own spaces; a client that breaks a wide line keeps the number and the mark beside it and keeps the spaces inside it.
- An archived file that cannot be read, or is no longer the file imported, gives one line saying which in place of the lines, and a full WARNING in the log. A line number past the end of the file gives a sentence saying so.

**Several files are one import (WP-41).** User, 2026-12-11: "the typical workflow is to import a month at a time from multiple sources and I want to do that as a workflow with a single invocation and relatively minimal interactions that are per file. From the outside it should look like it's just a bunch of transactions imported at once."

- `import.upload` takes one file or more. Each goes through §2 by itself, in its own transaction and under its own `import` change, so a file that fails, is not recognised or needs an account does not stop the others, and the log is as if they had been sent one by one.
- **Order.** The files are imported so that, of two that turn out to be of one account, the one whose rows reach the later date is imported later, and files that tie keep the order they were given in. The files of an account change places among themselves only: a file whose account or last date is not known before it is imported (unrecognised, needing an account, failing its parse) and one whose bytes are held already keep the place they were given. Rank is by `received_at` (§4), so each file's `received_at` is later than that of the file before it in the same import, by a millisecond where the clock did not move. The bytes of a file sent twice are a duplicate the second time, as ever.
- **One report.** One file answers its own report, as before. Several answer one screen over them: first the totals (files accepted and not; over the accepted ones charges added, already known, pending replaced and superseded; and how many of the transactions added have no category), then a row per file with its account, its outcome and its counts or the message of its first failed check. A row opens that file's report, where a file that needs an account is assigned one as before.
- **The upload form asks for files and nothing else.** The account choice it had is gone, in the service too: bytes come in one way, a file's format decides its account, and a format that two accounts share is settled from the report (`import.assign`).
- **Not imported is never fine.** The answer carries a warning unless every file sent is accepted now, whether this import brought it in or its bytes were held. A file refused before anything was written (a withdrawn file whose account is no longer active) is counted among those not imported and named with the reason; when every file is refused, that is the error. In the report of several, `Duplicate` is said only of a held file that is accepted: a file sent before that failed, was not recognised or waits for an account shows that state and its reason again. `budget import` exits 0 only without the warning.
- **What the one report counts.** Files imported are those this import brought in. Added, already known, pending replaced and superseded are summed over their own reports as they are now, so a file given its account from this screen joins them; a file a reparse has read again has no counts of its import (§8.1) and adds none. Uncategorised is of the transactions any change of those files added, its import or its assignment, that are current, posted and without a category now. What a reparse brings in is in neither: its change names no file.
- **Which rows are duplicates is read from the log** when the screen is made: the screen is named by its files' ids. If the same bytes are sent again from elsewhere while the screen is open, that row reads as a duplicate from then on. Accepted (lead, 2026-12-11): one user, and the exact form would carry change ids through the ingest for a case that needs two clients at once.
- `budget import FILE...` sends them in one call. In a terminal it then opens the client on the report; otherwise it prints the report, each file's lines under the totals.

## 8. Reparse

Reparse appends to the existing history. There is no rebuild: a replay of the whole log into a new database was built (WP-21C) and removed (WP-27B; user, 2026-12-09: "I want to get to the end goal with a minimum of superflous code"). The log, the archive and the snapshots are what keep the history; a log made by an older build may hold a `rebuild` row, which is read and shown as any other.

### 8.1 Reparse

How a parser fix or a new parser version reaches old data without losing history. `ReparseService.reparse()`:
1. Back up the database ([04-storage.md](04-storage.md)).
2. Open one `change_log` row of kind `reparse`. Nothing is deleted.
3. For every file not `withdrawn`, in `received_at` order: re-read the archived bytes, verify the sha256, detect, parse with the current parser, and compare the result with the file's stored parse. Only a file whose records, checks or status differ gets a new parse stored beside the old one and a new state row. A file that parses the same gets nothing new. An accepted file that had records and now reads as none at all is refused, by the preview and by the reparse, with a message that names the file by its id, and nothing is written: a parse has no id of its own in the schema (04 §3), so "this file now has no records" cannot be stored. A file that is not accepted and gives no records keeps the parse it has and gets one new state.
4. Recompute every account's ledger, append the differences as versions (§4.1), and recompute all categorisation.
5. Report: transactions before and after, keys that disappeared, and decisions whose key no longer exists (**orphans**). Orphans are kept and listed on the integrity screen.

Run on demand only, from the imports screen, with confirmation (decided by the user, 2026-12-07: never automatic, so a parser change does not fill the log with copies). When a registered format's version is newer than the one a file was parsed with, the imports screen says so and offers a preview: how many files and transactions a reparse would change. A reparse that changes nothing writes only its `change_log` row.

## 9. Worked example

Invented data, Citi account. File A is downloaded on 16 March, file B on 2 April.

| File A (1–16 Mar) | File B (1–31 Mar) |
| --- | --- |
| 03/09 CAFE 14.25 | 03/09 CAFE 14.25 |
| 03/09 CAFE 14.25 | 03/09 CAFE 14.25 |
| 03/12 BOOKS 30.00 | 03/12 BOOKSHOP 30.00 |
| 03/16 GROCER 52.10 | 03/16 GROCER 52.10 |
| | 03/16 GROCER 52.10 |
| | 03/28 FUEL 41.00 |

After A, three transactions: CAFE ×2, BOOKS, GROCER.

After B, four transactions:

| Transaction | Count | Why |
| --- | --- | --- |
| 03/09 CAFE 14.25 | 2 | 9 March is B's first day, so B does not cover it; both files have two |
| 03/12 BOOKSHOP 30.00 | 1 | New identity |
| 03/16 GROCER 52.10 | 2 | B covers the day and has two; the ledger had one |
| 03/28 FUEL 41.00 | 1 | New |

03/12 BOOKS 30.00 is gone from the ledger: B is newer, covers 12 March and does not list it. The log holds a `remove` version for it under B's import, and the import report says one charge was superseded. Withdrawing B brings it back.
