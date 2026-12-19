# WP-07A: Newest download wins

Branch: `wp/07a-newest-wins`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`. The committed files under `samples/` are scrubbed and may be read freely.

## Goal

Decided by the user, 2026-12-07: a fresh download resolves what it covers automatically, and the log keeps the record. The reconciler built in WP-07 keeps rows that a newer export no longer lists and marks them "unconfirmed" for the user to hide by hand. That is replaced: the most recently received file decides the days it covers, rows it supersedes leave the ledger, and nothing called "unconfirmed" remains anywhere.

## Read

- `docs/design/02-ingest-ledger.md` §3, §4 (rewritten: read it as new, not as a diff), §4.1, §9
- `docs/design/04-storage.md` §3, the `txn` table (the `unconfirmed_count` column is gone)
- `core/src/main/java/budget/core/ledger/` and its tests; `budget/core/store/Txns.java`, `TxnVersion.java`, `db/V001__init.sql`, `MigratorTest`

## State of the repo

WP-06 (store) and WP-07 (reconciler) are merged. No database with real data exists anywhere, so `V001__init.sql` may still be edited; this is the last time.

## Deliver

### 1. `Reconciler`, to 02 §4 as it now reads

- **Rank** is (`receivedAt`, sha256) only. The dates inside a file no longer affect rank.
- **Covering**: a file covers a date strictly inside its posted dates.
- **Posted**: for an identity dated `d`, with F the highest-ranked file covering `d`: no F, the largest count in any file; with F, the largest count in F or any file ranked above it. A count of 0 means no transaction. Attributes, `merchantHint` and display position come from the highest-ranked file that contains the identity.
- **Pending**: a pending identity dated `d` is a transaction when the highest-ranked file whose latest observation date (posted or pending) is `d` or later lists it as pending; count from that file. A file with no observations decides nothing.
- **Sources**: every observation of the identity in every file, oldest file first, including files whose rows no longer count. For pending transactions, the deciding file's rows.
- `unconfirmedCount` is removed from `LedgerTxn`. Nothing replaces it.

### 2. Store

Remove `unconfirmed_count` from `V001__init.sql`, `TxnVersion` and `Txns`; update the pinned checksum in `MigratorTest` and keep its comment that an applied migration is never edited.

### 3. Tests

- The **worked example of 02 §9** as it now reads: after A three transactions; after A and B four, `BOOKS` absent; reconciling A alone again (B withdrawn) has `BOOKS` back; `LedgerDiff` between the two ledgers has `BOOKS` in `remove`, `BOOKSHOP` and `FUEL` in `add`, `GROCER` in `change`.
- **The seven properties of §4**, each as its own test over the existing generator and at least 30 seeds. The generator must give files distinct `receivedAt` values in download order, and its exports stay complete for the days they cover, so "all files give the true history" still holds.
- **Fresh download of an older period**: files A (days 1 to 16, received first), B (days 1 to 31, received second), then C, received last, covering days 3 to 14 with one description changed and one row missing. The changed row's old identity and the missing row are gone, the new identity is present, days outside 4 to 13 are untouched, and B's pending rows dated after day 14 are still there.
- **An old download imported late** (the known cost of this rule): the same A and B received in the opposite order. A now decides the days it covers; assert exactly what that gives, with a comment that this is why downloads should be imported in the order they were made.
- **Edges**: the first and last day of the newest file are not covered (a row missing there is kept); a file ranked above F that lists more copies raises the count; a count lowered from 3 to 1; pending ended by a newer file that reaches its day; pending kept when the newer file stops before it; pending and posted with the same identity text still have different keys.
- **Samples**: as now, with one more assertion per format: reconciling all sample files gives exactly the posted identities and counts of the union of the files, that is, no sample row is superseded. If that fails for a format, do not change the rule: report the format and the number of rows superseded, as counts only.
- Store tests updated for the dropped column. No test or main code mentions "unconfirmed" afterwards.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `grep -ri unconfirmed core tools --include='*.java' --include='*.sql'` prints nothing.
3. `git status --short` is empty afterwards.

## Out of scope

The import pipeline, the import report, anything in `app`, the formats, identity, `TxnKey`.

## Notes

- If §4 as rewritten is ambiguous or two rules conflict on some input, write the case in the handoff note with a small invented example, take the reading that follows the most recently received file, and say so in your reply.
- Aim for a change under 700 lines.
