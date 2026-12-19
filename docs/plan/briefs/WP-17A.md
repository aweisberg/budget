# WP-17A: Excluded categories

Branch: `wp/17a-excluded-categories`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`.

## Goal

The user needs to take an expense out of their spending because it was reimbursed, refunded or for some other reason, and to say which reason. Decided by the lead (2026-12-08, recorded in `docs/design/03-domain.md` §1): the reason is a category, of a fourth kind `excluded`. Assigning a transaction to an excluded category, by hand, by a rule or for part of it by a split, takes that amount out of spending, income and budgets, exactly as a `transfer` category does, but it is not a transfer: it never takes part in transfer pairing. The reimbursement that arrives later goes in the same category, so the category's own total shows what is still owed.

This package adds the kind to the domain and the store. Screens, forms and the budget maths that use it are later packages.

## Read

- `docs/design/03-domain.md` §1, §3, §5
- `docs/design/04-storage.md` §2 (migrations: an applied migration is never edited; each has a pinned checksum) and §3
- `docs/plan/handoff/WP-06.md` (the migrator and its tests) and `WP-17.md`
- `core/src/main/resources/db/V001__init.sql`, `core/src/main/java/budget/core/store/Migrator.java`, `Categories.java`, `core/src/main/java/budget/core/classify/` (`CategoryKind`, `DefaultCategories`), `core/src/main/java/budget/core/app/CategoryService.java`, `server/src/main/java/budget/server/Core.java`

## Deliver

1. **Kind.** `CategoryKind.EXCLUDED`, stored as `excluded`. A helper on the kind (or the category) that answers whether its amounts count towards spending and income: true for `expense` and `income`, false for `transfer` and `excluded`. Later packages use it; nothing should compare against `TRANSFER` to mean "not counted".
2. **Migration `V002`.** The `category.kind` check accepts `excluded`. `V001__init.sql` is not edited and its pinned checksum does not change; add `V002` with its own pinned checksum. SQLite cannot alter a check constraint in place, so the table is rebuilt; every row, every id and every reference from other tables (`rule`, `budget`, `txn_class`, the override and split tables) and every view and trigger must come through intact, with foreign keys enforced at the end. Whether a fresh database and a migrated one have the same schema is a test (compare `sqlite_schema` for the affected objects, normalised for white space).
3. **Defaults.** `DefaultCategories` gains the group `Excluded` with `Reimbursed` and `Refunded`, kind `excluded`. A database with no category at all is seeded with the whole list, as now. A database that has categories but none of kind `excluded` (one made before this package) is given the default excluded categories whose names are free, once, logged like any category insert; one that has any category of kind `excluded`, archived or not, is left alone. Wire it into `Core` beside the existing seed.
4. **Design text is the lead's.** Do not edit `docs/design/`. Say in your reply what `04-storage.md` should show for the new check and the migration list.

## Tests

- **Migration**: a database created by `V001` alone and holding categories, rules, a budget row, override versions with a category, a split and `txn_class` rows migrates to `V002` with every row and id unchanged; `PRAGMA foreign_key_check` is empty; the append-only triggers still refuse updates and deletes; `allocation` and `txn_total` still answer; inserting an `excluded` category now works and an unknown kind is still refused. A fresh database equals a migrated one in schema. Migrating twice does nothing. Checksums of both files are pinned.
- **Defaults**: fresh database (whole list, both excluded ones present, logged); database with categories and no excluded kind (exactly the two added, logged, names already taken are skipped without error); database with an archived excluded category (nothing added); second start adds nothing.
- **Counting helper**: each kind.
- **Classification and `allocation`**: a rule and a manual decision can each assign an excluded category; `allocation` carries the amounts under that category (it is the reports that leave them out, not the view); a split to an excluded category moves that part.
- Golden files and client snapshots: regenerate if the seed list shows on any screen, and say which changed.
- The architecture test still passes.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.

## Out of scope

Any screen, form or protocol method; budget maths; transfer pairing; reports.

## Notes

- This is a schema change, made here on the lead's decision and limited to what is written above. If the table rebuild cannot be made safe inside the migrator's one transaction per file (for example because foreign keys cannot be deferred there), do not weaken foreign keys for the whole database and do not edit `V001`: stop that part, keep the rest, and report exactly what SQLite refused.
- Log lines carry ids and counts only.
- There are no size targets: aim for clean design and implementation.
