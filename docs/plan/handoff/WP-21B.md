# WP-21B handoff

Branch `wp/21b-export-apply`. Done.

## Done
- **The file** (step 1): `ConfigDocument` (records, categories by name) and `ConfigYaml` (`write(document,
  generated)`, `read(text)` giving the document or every `Problem(path, message)`). `ConfigYamlTest`: the round
  trip, the layout, a loosely hand-written file, each thing wrong with its path, one problem per wrong line.
- **Store operations** an applied file needs: `ChangeLog.under(parent)` and `parts(sql, parent)`,
  `Budgets.put` and `remove`.
- **Export** (step 2): `ConfigExportService.export()`; `Authored` is what the database holds, read in one place.
- **Plan and apply** (steps 3 and 4): `ConfigPlan` (the changes), `RuleDiff` and `ConfigPlanner` (pure: document
  against what is saved), `ConfigApplier` (makes a plan's changes through the store classes),
  `ConfigApplyService.plan(bytes, sampleSize)` and `apply(bytes)`, `ConfigRefused`, `SnapshotReason.APPLY`,
  `DecisionService.replace` (a whole decision in one version). `ConfigApplyServiceTest` covers the export text,
  an export that plans and applies nothing, the hand-edited file with four changes, what a file leaves out,
  renames, rules, decisions, refusals, a failure injected at each log row, and a failing snapshot.

- `RuleDiffTest`; `SamplesConfigTest`: an export applied to a fresh home after the same imports reproduces
  every category, rule, budget, decision and `txn_class` row (ids are each database's own, so categories are
  compared by name and rules by position).

- **Nightly export** (step 2, second half): `BackupService` takes the `ConfigExportService`; `nightly()` writes
  `<snapshot stem>.yaml` beside the snapshot (temporary name first, 0600) and retention deletes the pair.
  `Core` builds the export service before the backup service. Tests in `BackupServiceTest`, `CoreBackupTest`.

- **Screens** (step 4): `ConfigMethods` (`config.export`, `config.apply.form`, `config.apply`), `ConfigForms`,
  `ConfigPlanScreen`; Export (`E`) and Apply a file (`F`) on the home screen; `Core` builds both services.
  `ConfigScreensTest`; golden cases `config.apply.*` and `refused.apply-another-file`; client snapshots for
  them, and `config.apply.applied`, the plan screen after `y` with the result message.

- **End to end**: `scripts/e2e` has a step that exports over the real connection, applies the export as it
  is (nothing to apply) and with a rule added (applied after a snapshot, then nothing to apply).

- **Second pass** (the lead's three changes): categories are never deleted; a plan that would take a held
  name is refused; the applied file is kept and named in the `apply` row. Details under Decisions.

## Next
- Nothing: the four acceptance commands pass.

## Decisions
- All classes live in `budget.core.app` (the architecture check allows no new layer).
- Two services so that nothing is circular: `BackupService` needs the export for the nightly run, and apply
  needs `BackupService` for its snapshot. `ConfigExportService` exports; `ConfigApplyService` plans and applies.
- **The file.** `conditions` is the list itself (no `all:` wrapper), each condition with exactly the keys of
  03 §2.1. Keys whose value is null are left out on writing; a reader takes them left out or as `null`.
  `categories`, `rules` and `budgets` must be present, `decisions` may be left out. Text that would read as a
  number, a boolean or null has to be quoted; the writer quotes every string. Money takes a quoted string or a
  plain number with at most two decimals. Split amounts are signed money strings. Budgets are sorted by
  category name and month, decisions by key.
- **Archived categories** may be named by rules, budgets and decisions in a file: a restore needs it.
  `Budgets.put` writes a row for an archived category, which the budget screen's own path refuses.
- **A new name is a rename** when exactly one saved category that the file leaves out has the same group,
  kind and order, and exactly one new name in the file is like it. Otherwise it is a new category and the
  saved one is left out. The file's header says so. Names differing only in capitals are the same category.
- **A category the file leaves out** is archived, whether or not anything refers to it (second pass, the
  lead's decision: a category is never deleted). One that is archived already and left out plans nothing.
  `Categories.delete` and the `Delete` change are gone, and `Categories` is as it was on `main`. The seed and
  the excluded top-up needed no change: they look at every category, archived ones too, so after a file that
  leaves out the excluded categories, or every category, a start of the core adds none (tested through
  `CategoryService.seedDefaults`, which is what `Core.start` calls). An archived category that the file
  leaves out is still a candidate for the rename rule.
- **Rules.** A saved rule equal to a file's rule in everything is that rule; failing that, one with the same
  conditions is, and its category, merchant, note or enabled change. The longest run of those that keeps its
  order stays where it is and the others move. Leftovers between two rules that stay are paired in order as
  a changed rule; the rest is added or removed. A kept or changed rule keeps its id and created time.
- **Budgets.** A category with rows in the file gets exactly those rows. A category with none has its budget
  ended from the current month of the core's clock if one is running; rows starting later are removed and
  earlier rows stay, so past months keep their numbers. Rows of categories that are not expense categories are
  neither exported nor touched.
- **Decisions** are compared before anything else, so an export applied to its own database plans nothing even
  for keys that are no longer current. A differing entry whose key is not a current posted transaction is
  passed over and listed. An entry with nothing set clears the decision. Hiding more copies than the
  transaction has is an error with its path.
- **The `apply` row and its parts.** `change_log` has no parent column, so each part carries
  `"parent": <id>` in its `detail_json`; `ChangeLog.parts` reads them. No schema change. The parent's detail is
  `{sha256, file, categories, rules, budgets, decisions: {add, change, remove}, skipped,
  transactions_changed}`.
- **The applied file is kept** (second pass): `budget.core.store.AppliedFiles` writes the bytes to
  `$BUDGET_HOME/applied/<sha256>.yaml` (folder 0700, file 0400, temporary name then rename) after the snapshot
  and before the write begins; the same bytes kept already are left as they are, and anything else at that
  path, or a failure to write, applies nothing (a `DomainException`, and a warning that names the first 16
  characters of the hash). The `apply` row's detail has `"file": "applied/<sha256>.yaml"`. A file that
  changes nothing is not kept. If the database changes between the first plan and the write so that nothing
  is left to apply, the file stays kept without a row naming it.
- **What a rebuild needs to replay an `apply` row.** The bytes are at `detail.file` under the home, and
  `detail.sha256` is their hash: check it before using them. Replaying is planning the file against the state
  the replay has reached and making that plan, as `ConfigApplyService.apply` does inside its transaction
  (`ConfigPlanner` and `ConfigApplier` are the two halves; neither takes a snapshot or keeps a file). The
  plan depends on three things besides the file: the month of the row's `at`, in the core's zone, from which
  a budget the file leaves out is ended, so the replay must plan with that month and not with today's; the
  ledger as it was, since a decision whose transaction is not a current posted one is passed over; and the
  categories, rules, budgets and decisions as they were. The rows with `"parent": <the apply row's id>` are
  what the apply itself wrote: a replay makes them again and must not replay them one by one as well. Ids of
  categories and rules that an apply adds are given in the order the changes are made (categories in the
  file's order, new rules last first), so a faithful replay gives the same ids only if every earlier insert
  is replayed too. The counts in the detail can be compared with the replayed plan's to see that it came out
  the same.
- **Apply.** A file that changes nothing takes no snapshot and writes no row. Otherwise: snapshot, then one
  transaction that plans again, writes the parent row, makes the changes (categories added and changed, rules,
  budgets, decisions), recomputes once, archives or deletes the categories that leave, and plans once more:
  anything still planned is a bug and rolls everything back.
- **Nightly export.** When the export cannot be written the run logs a warning, deletes nothing that night
  and still succeeds; the snapshot stays without an export. Retention deletes a snapshot's export only when it
  is a regular file of exactly the snapshot's stem; a `.yaml` without its snapshot is never touched. Only the
  nightly run exports: a manual, migration or apply snapshot has no export beside it.
- **Methods.** `config.apply` without a file answers the form (so does `config.apply.form`); with
  `values.file` or `file` it answers the screen of changes, whose `source` is `config.apply {file}`; with
  `file` and `sha256` it applies and answers `pop` with a message. A `sha256` that is not the file's is
  refused. The result message is short enough for a status line ("Applied 6 changes; 3 transactions changed.
  A snapshot was taken first."); the counts by section are on the screen it was applied from.
- **The screen** says each section's changes in words ("1 changed, 1 removed") in a two-column list, which
  reads at every width; an archived category and an ended budget count as removed, and any removal makes
  Apply destructive. What is wrong with a file is a text block, one line a problem as `path: message`, since a
  list cuts long cells short. The sample is the newest 20 transactions that change, as in the rule preview.
- **Golden files.** The one case that applies (`config.apply.applied`) is sent to a fixture of its own, a twin
  of the small one, so that no other case sees the change. `config.export` has no golden file: its answer is
  one opaque download, which `demo.export` already shows the shape of; `ConfigScreensTest` checks it.
- **Client snapshot of the result message**: `tests/test_snapshots.py` gained `ANSWERED`: a golden screen, a
  key, and the golden answer to that key's action.
- **CLI.** `budget export` and `budget apply FILE` are not built. The client already saves a download and
  fills a `file` field, so `budget export` would be one call; `budget apply FILE` needs a confirmation step
  between the plan and the apply that the command line has no pattern for yet.
- Only the file's sha256 is checked between plan and apply, not the plan: if the database changed in between,
  what is applied is the plan as it is then.

## Open questions
- Split sums are not checked against the transaction's amount (split forms are WP-25).
- Account ids in rule conditions are not checked against the accounts: an unknown one never matches.
- 04 §3 should say that a part of a change names its parent in `detail_json`.
- **Renames that collide (second pass, for the lead).** The first pass's open question was mistaken: no file
  reaches the store with a name that is taken. A category is the saved one of its name, so a file in which two
  names change places, or pass along a chain, is planned as those categories keeping their names and taking
  each other's group, kind and order; a rename is only ever to a name no saved category has. Applied, the
  database says by name exactly what the file says, and rules, budgets and decisions follow the names
  (`namesThatChangePlaces…` in `ConfigApplyServiceTest`). Such a file cannot be refused as a colliding
  rename without also refusing the plain edit of exchanging two categories' order, which is the same text. What
  was built is the guarantee itself: `ConfigPlanner.takesAHeldName` walks the planned category changes as
  the store would make them and refuses the plan at `categories[i].name` with "rename in two steps" if one
  takes a name still held; `ConfigPlannerTest` shows it on hand-written changes (a swap, a chain, a new name
  held by an archived category). Whether names changing places should mean something else is the lead's to say.
- The terminal client applies a destructive screen action without asking again; the screen of changes is
  taken to be the confirmation.
