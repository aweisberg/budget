# WP-17A handoff

Branch `wp/17a-excluded-categories`. Complete: every acceptance command passes.

## Done
- **Kind.** `CategoryKind.EXCLUDED`, stored as `excluded`, and `CategoryKind.counts()`: true for expense and
  income, false for transfer and excluded. Nothing in the code compared against `TRANSFER`. `CategoryKindTest`.
- **Migration.** `db/V002__excluded_categories.sql` rebuilds `category` with the wider check, in the migrator's
  one transaction, with foreign keys on throughout. `V001` and its pin are untouched; `V002` is pinned in
  `MigratorTest`. `V002MigrationTest` starts from a database made by `V001` alone with a row in every table
  (categories with gaps in their ids and an archived one, rules, budget rows, two override versions with a
  category, splits, `txn_class` rows) and checks: every table and view has the same rows afterwards;
  `foreign_key_check` is empty and foreign keys are on and no longer deferred; a reference to a missing category
  is refused from each of the five referencing tables; the log tables refuse update and delete; `excluded` is
  accepted and an unknown kind refused; the schema equals a fresh database's and the `category` text equals
  04 §3; a second run changes nothing.
- **Migrator.** After each file, inside its transaction, it runs `PRAGMA foreign_key_check` and rolls the file
  back if any row references a missing one. The message names tables only.
- **Defaults.** `DefaultCategories` has the group `Excluded` (`Reimbursed`, `Refunded`). `Categories.seed` gives
  an empty table the whole list and a table with categories but none of kind `excluded` the excluded defaults
  whose names are free; `CategoryService.seedDefaults` and `Core` call it as before, so the one startup call
  does both and logs the count. Tests in `CategoriesTest`, `V002MigrationTest` (migrate, then seed) and
  `CoreTest`.
- **Classification and `allocation`.** `AllocationViewTest`: a rule and a manual decision each assign an excluded
  category, a split moves part of a transaction to one, `allocation` carries all of it, and summing only the
  kinds that count leaves it out.
- **Golden files and snapshots: none changed.** No screen shows the category list yet.

## Next
- Nothing.

## Decisions
- The helper is on the kind: `kind.counts()`.
- **How the rebuild keeps foreign keys on.** `PRAGMA foreign_keys` cannot be changed inside a transaction, and
  with it on SQLite refuses to drop a table that rows reference, unless `PRAGMA defer_foreign_keys = ON` is set
  first. That pragma is per transaction (SQLite switches it off at the next COMMIT or ROLLBACK) and only moves
  the check to the COMMIT: the drop counts every referencing row as an outstanding violation, each category
  put back under its old id clears the ones for it, and the COMMIT fails if the count is not zero. So the file
  is: copy `category` to `category_v1`, drop `category`, create it again with the new check, copy the rows
  back with their ids, drop the copy. The table keeps its name, so the `REFERENCES category(id)` clauses of
  the other tables are never rewritten. No view, trigger or index names `category`, so none is rebuilt.
  (Renaming a new table into place, as SQLite's generic recipe does, does not work here: the violations counted
  by the drop are only cleared by inserts into a table named `category`. Tried: the COMMIT is refused.)
- The migrator's `foreign_key_check` is a second, independent guard for every later migration, not only this
  one.
- **Top-up rule.** Names are compared ignoring case, as everywhere. A default whose name is taken by a category
  of another kind is skipped and that category is left as it is. If both names are taken nothing is added and
  the next start looks again (still nothing to do, unless the user has renamed one since). An added default
  keeps its sort order from the list.
- `MigratorTest` no longer assumes one shipped file: its extra scripts are appended to whatever `FILES` holds.

## For the lead: design text
- 04 §2 and the `category` listing in §3 already say what the code does. The heading "§3 Schema, version 1" now
  describes version 2.
- 04 §2 could add: a migration that must rebuild a referenced table sets `PRAGMA defer_foreign_keys = ON` (never
  `foreign_keys = OFF`), keeps the table's name, and the migrator runs `foreign_key_check` before committing
  each file.
- Migration list: `V001__init.sql`, `V002__excluded_categories.sql`.
- 03 §2 "The seed list is in `DefaultCategories`" could add that a database without an excluded category is
  given the excluded defaults at startup.

## Open questions
- **Snapshot before a migration.** 04 §4 says one is taken before every migration. No snapshot code exists yet,
  so a database from before this package is migrated by `V002` without one. The migration is one transaction
  and is rolled back whole on any failure, but the lead may want the snapshot package before this reaches a
  database that matters, or a copy of the file made by hand first.
- **Rebuild and the top-up.** As for the seed (03 §2): a rebuild that replays logged category inserts must not
  run the top-up first, or the replayed `Reimbursed` and `Refunded` inserts collide with it.
