# WP-07A handoff

Branch `wp/07a-newest-wins`.

## Done
- Store: `unconfirmed_count` dropped from `V001__init.sql`, `TxnVersion`, `Txns`; `MigratorTest` pin updated.
- `LedgerTxn.unconfirmedCount` removed. `Reconciler` rewritten to 02 §4: rank (`receivedAt`, sha256); posted counted from the highest-ranked covering file and above, 0 means absent; pending decided per date by the highest-ranked file whose latest observation reaches it.
- `ReconcilerTest`: §9 worked example with `LedgerDiff`, fresh download of an older period, old download imported late, edges, rank.
- `ReconcilerPropertiesTest`: seven properties over 32 seeds plus the true-history check. Generator: `receivedAt` in download order on distinct days; files may now also start partway through their first day (only where the previous file has that day strictly inside), so a covering rule that counted edge days fails the properties.
- `LedgerSamplesTest`: superseded-row count asserted 0 per format (passes for all four); Robinhood pending test follows the deciding-file rule.

## Next
- Nothing. Acceptance passes: `scripts/check` five lines ok, unconfirmed grep empty, tree clean.

## Decisions
- §9 diff: `change` holds CAFE as well as GROCER, because CAFE's newest file becomes B. The test asserts both.
- Property 5 is tested as: reconciling without the file gives the count rule over the rest, in any order, with no provenance from the file, and every posted key it has that the full ledger lacks is on a day the withdrawn file covers.
- Property 7 is tested over every subset: on each day the subset's newest file covers, posted identities and counts equal that file's rows.
- A pending identity's date is the same in every file (it is part of the identity), so the deciding file always exists.

## Open questions
- None.
