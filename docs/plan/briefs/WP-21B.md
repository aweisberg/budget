# WP-21B: Authored export and apply

Branch: `wp/21b-export-apply`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`. Every test uses a temporary home outside the repo.

## Goal

Everything the user has authored (categories, rules, budgets and manual decisions) can be written out as one readable YAML file, edited by hand, and applied back after the core has shown exactly what would change. It is the bulk-edit path for the first set of rules and budgets, and with the archive it is the disaster-recovery copy of the user's work.

## Read

- `docs/design/04-storage.md` §3 (settings tables, `change_log`, kind `apply`), §4, §5
- `docs/design/03-domain.md` §1, §2 (2.1: the conditions JSON), §4
- `docs/design/05-protocol.md` (`download` in a `UiResult`; `file` form fields; `config.export`, `config.apply.form`, `config.apply`)
- `docs/design/09-build-deploy.md` §2 (package rule: `ConfigExportService`), §3 (dependencies: Jackson's YAML module is already there)
- `docs/plan/handoff/WP-17.md`, `WP-17A.md`, `WP-18B.md`, `WP-19.md`, `WP-21A.md`

## State of the repo

Categories, rules, budgets and manual decisions each have a store class and a service that logs every change. Snapshots exist (WP-21A): `BackupService.snapshot(reason)` and `nightly()`, a scheduler, and retention that deletes only `nightly` snapshots (04 §4). Read `docs/plan/handoff/WP-21A.md`, "For later packages": a snapshot is taken before `db.write` begins, never inside it, and there is one `BackupService` in `Core`. Nothing reads or writes YAML for these.

## Deliver

### 1. The file

One YAML document, stable and diff-friendly (fixed key order, sorted where order has no meaning, no anchors, no tags), with a `version: 1` key:
- `categories`: name, group, kind, sort order, archived;
- `rules`: in position order: conditions (the same shape as 03 §2.1, written as YAML), category by **name**, merchant name, note, enabled;
- `budgets`: category by name, start month, amount as a decimal money string (`"400.00"`) or `null` to end, rollover;
- `decisions`: by transaction key: category by name, merchant, note, hidden count; only keys that have a decision in force; splits if any exist.
Categories are referenced by name everywhere, never by id. Amounts in rule conditions stay signed cents (as in the JSON), with a comment at the top of the file saying so; budget amounts are money strings. Write and read through one class with a round-trip test. State any other choice in the handoff note and in a short comment header in the file itself (generated time, what the file is, how to apply it).

### 2. Export

`ConfigExportService.export()` returns the document for the current database. `config.export` answers a `download` (`budget-config-<yyyymmdd-hhmm>.yaml`). The nightly run also writes the export beside its snapshot with the same stem (`.yaml` for `.sqlite3`), and when retention deletes a nightly snapshot its export goes with it. A failure to write the export is logged and does not fail the nightly run or delete anything. It is written even when nothing has been authored: an empty export is valid.

### 3. Apply

- `plan(yaml)`: parses and validates the whole file and returns either errors (each with the path in the document, such as `rules[3].conditions[0].op`, and a message fit to show) or a plan: for each of categories, rules, budgets and decisions, the rows to add, change and remove (by name, position or key), plus how many current transactions would change category or merchant name. A plan writes nothing (test: row counts of every table unchanged).
- What a file means: it is the **whole** authored state for categories, rules and budgets. A category in the database and not in the file is archived (never deleted) if anything uses it, and refused as an error if the file itself still refers to it by name. Rules are replaced by the file's list in its order (a rule equal in everything keeps its id and created time, so an unchanged file plans nothing). Budget rows not in the file are ended or removed: choose the reading that keeps past months' numbers unless the file says otherwise, and state it. For decisions the file is **additive**: listed keys are set to what the file says; keys not listed are left alone; a key that is not a current posted transaction is reported in the plan as skipped, not an error.
- Validation covers: unknown keys, wrong types, duplicate category names (ignoring case), a rule or budget naming a category the file does not define, every `InvalidRule`, a budget on a non-expense category, a bad month or amount, more than one budget row for a category and month, a version other than 1.
- `apply(yaml)`: plans again inside one database transaction and makes exactly the planned changes through the existing store classes, so each is logged as it would be from the UI, all under one parent `change_log` row of kind `apply` (holding counts, and the sha256 of the file); then recomputes classification once. Either everything is applied or nothing. A snapshot (a new `SnapshotReason.APPLY`) is taken first, before the write begins; if it fails nothing is applied.
- Applying the export of a database to that same database plans nothing and applies nothing (test). Applying it to a freshly seeded empty home, after importing the same files, reproduces every category, rule, budget and decision, and every `txn_class` row (test, on the committed samples with the WP-17 sample rules plus a few budgets and decisions).

### 4. Screens

- `config.apply.form`: a `file` field. Submitting shows a plan screen: counts per section (add, change, remove), the transactions that would change category or name (count and a sample, as the rule preview does), skipped decisions, and either "Apply" (with the destructive style when anything is removed or archived) or the list of errors with their paths. `config.apply` applies what was planned: the file travels with the plan screen's action so that what is applied is what was shown (the sha256 is checked).
- Reachable from home or the rules and categories screens: "Export" and "Apply a file". Golden files and client snapshots for the form, a plan with changes, a plan with errors, an empty plan, and the result message.
- `budget export` and `budget apply FILE` in the terminal client are out of scope unless the client's existing download and file-field support already make them free; say what you found.

## Tests

As listed inline, plus: the round trip (export → parse → export is byte-identical); every validation error with its path; a hand-edited file that renames a category, reorders two rules, changes a budget and adds a decision plans exactly those four changes; apply is atomic (a failure injected half-way leaves every table as it was); the `apply` change row and its children in the log; the nightly export beside its snapshot and retention keeping pairs together; log lines carry counts only; the architecture test; `scripts/e2e`.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards, and nothing was written under `~/Budget`.

## Out of scope

Reparse and rebuild (next package), the inbox, any change to how accounts are configured (`core.yaml` stays the owner of accounts).

## Notes

- If `ChangeKind` or the schema cannot express the `apply` parent row with its children, stop that part and say what is missing; do not change the schema.
- There are no size targets: aim for clean design and implementation.
