# 04 Storage

## 1. Layout on the always-on Mac

```
$BUDGET_HOME/                 default ~/Budget
  core.yaml                   hand-edited: listen address, allowed networks, accounts, backup retention
  budget.sqlite3              the database
  archive/                    original files, read-only (02-ingest-ledger.md §1)
  backups/                    database snapshots and authored-data exports
  applied/                    every authored-data file that was applied, read-only, named <sha256>.yaml
  logs/
```

## 2. Conventions

- Money: `INTEGER` cents. Dates: `TEXT` `YYYY-MM-DD`. Months: `TEXT` `YYYY-MM`. Timestamps: `TEXT` ISO-8601 UTC.
- All tables are `STRICT`. `PRAGMA foreign_keys = ON`, `journal_mode = WAL`, `synchronous = FULL`.
- One JDBC connection owned by `Db`. All access goes through `db.read(fn)` or `db.write(fn)`; `write` holds a lock and wraps `fn` in a transaction. Only the package `budget.core.store` imports `java.sql`.
- The schema is numbered SQL files under `db/`, applied in order in one transaction each, with the version in `meta`. There is one today, `db/V001__schema.sql`, which is the listing of §3: it was written (WP-40, 2026-12-11) before any database that matters existed, in place of the nine scripts the build had grown through, and a test proved it equal to them before they were deleted. **A shipped script is never edited**; a test pins the checksum of each one, and a change to the schema is a new numbered script. A database of a newer version than the build is refused. A database of an older one is snapshotted and then migrated (§4); the tests of that give the core a migrator with one script more than the shipped ones. A script that must rebuild a table other tables reference sets `PRAGMA defer_foreign_keys = ON` (never `foreign_keys = OFF`) and keeps the table's name; the migrator runs `foreign_key_check` before committing each script and rolls it back if a reference is broken.

## 3. Schema

**The database is a log** (decided by the user, 2026-12-07). Nothing that records what was imported, what the ledger held or what the user decided is ever updated or deleted. A change is a new row that copies every field and names the row it replaces; a removal is a row too. That way every state the ledger was ever in, and the import that produced it, can be read back.

- Every write belongs to one `change_log` row: an import attempt, an account assignment, a withdrawal, a reparse or a manual edit.
- The log tables are `change_log`, `import_file`, `import_file_state`, `raw_record`, `txn`, `txn_source` and `txn_override`. Each has triggers that abort any `UPDATE` or `DELETE`. A test tries both on every one of them.
- "Current" is always a view over the log (`*_current`). Code that lists or totals reads the views.
- `category`, `rule`, `budget` and `account` are edited in place, and each edit writes a `change_log` row holding the row before and after as JSON. A category is never deleted: one no longer wanted is archived.
- A change made of many (an applied file) is one `change_log` row followed by a row for each part, logged as that part would be by itself, with `"parent": <id of the first row>` added to its `detail_json`. There is no column for it (decided during WP-21B, no schema change).
- A budget or a total changed for a range of months (03 §4.2, WP-34) comes to several rows of its table. They are one change by the same rule: the first row written is logged as that edit would be by itself, and each later one the same with `"parent"`. The range itself is not named in the log; no new kind and no new name in the detail.
- **As built (WP-21G).** What each kind of row holds in `detail_json` is one record of `budget.core.store.ChangeDetail`, and every row is written and read through its record; no name of the format is spelled anywhere else. The JSON of every form is pinned in `ChangeDetailTest`. A row written again from its record is the row as stored (a test holds every kind to it), so a name added to a kind later is left out of the JSON when it has no value, as `duplicate`, `resumed`, `restored` and a decision's `field` or `fields` are. A budget row in the log says what it keeps as the word (`"keeps":"always"`); a total's row, which is logged as a budget row without a category, says `"keeps":null`.
- `txn_class` is the one cache: it is a pure function of the current transactions, rules and overrides, and is recomputed, not logged. A later script may drop and recreate it and the views that read it. A reason to exclude stands beside the category, in `excluded_id`, there and in `txn_override` (03 §2.3).

```sql
-- The schema: docs/design/04-storage.md §3. This script is never edited: a change to the schema is a new
-- numbered script.

CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL) STRICT;

-- THE LOG -------------------------------------------------------------------
-- Nothing here is ever updated or deleted: a change is a new row that names the row it replaces.

-- One row per thing that happened, in order. Every other log row points here.
CREATE TABLE change_log (
  id          INTEGER PRIMARY KEY,             -- increasing: the order of events
  at          TEXT NOT NULL,
  kind        TEXT NOT NULL CHECK (kind IN
                ('import','assign','withdraw','reparse','decision',
                 'category','rule','budget','account','apply')),
  file_id     INTEGER REFERENCES import_file(id),  -- import, assign, withdraw
  detail_json TEXT NOT NULL DEFAULT '{}'       -- e.g. duplicate import; before and after of an edited row
) STRICT;

-- One row per archived file: the facts that never change. The file's sidecar holds them too.
CREATE TABLE import_file (
  id             INTEGER PRIMARY KEY,
  sha256         TEXT NOT NULL UNIQUE,
  original_name  TEXT NOT NULL,
  size_bytes     INTEGER NOT NULL,
  received_at    TEXT NOT NULL,
  channel        TEXT NOT NULL,
  archive_path   TEXT NOT NULL                 -- relative to $BUDGET_HOME
) STRICT;

-- What the core made of a file, each time it looked. The newest row is the file's state.
CREATE TABLE import_file_state (
  id             INTEGER PRIMARY KEY,
  file_id        INTEGER NOT NULL REFERENCES import_file(id),
  change_id      INTEGER NOT NULL REFERENCES change_log(id),
  status         TEXT NOT NULL CHECK (status IN
                   ('accepted','failed','unrecognized','needs_account','withdrawn')),
  account_id     TEXT REFERENCES account(id),
  format_id      TEXT,
  parser_version INTEGER,
  min_date TEXT, max_date TEXT,                -- all observations
  min_posted_date TEXT, max_posted_date TEXT,  -- posted only
  report_json    TEXT
) STRICT;
CREATE INDEX import_file_state_file ON import_file_state(file_id, id);

-- Every distinct parse of every file. A reparse adds a new parse only where the result differs.
-- A file's current records are those of its newest parse (largest change_id).
CREATE TABLE raw_record (
  id            INTEGER PRIMARY KEY,
  file_id       INTEGER NOT NULL REFERENCES import_file(id),
  change_id     INTEGER NOT NULL REFERENCES change_log(id),
  line_no       INTEGER NOT NULL,
  kind          TEXT NOT NULL CHECK (kind IN ('txn','void','meta')),
  fields_json   TEXT NOT NULL,                 -- column name -> value, as in the file
  -- observation columns, NULL unless kind = 'txn'
  chrono_index  INTEGER,
  status        TEXT CHECK (status IN ('posted','pending')),
  date          TEXT,
  amount_cents  INTEGER,
  description   TEXT,
  merchant_hint TEXT,
  identity      TEXT,
  attrs_json    TEXT
) STRICT;
CREATE INDEX raw_record_file ON raw_record(file_id, change_id);

-- Every version of every transaction. The first version of a key says which
-- change introduced it; change_log.file_id leads to the archived file.
CREATE TABLE txn (
  id             INTEGER PRIMARY KEY,          -- version id
  key            TEXT NOT NULL,
  change_id      INTEGER NOT NULL REFERENCES change_log(id),
  op             TEXT NOT NULL CHECK (op IN ('add','change','remove')),
  prev_id        INTEGER REFERENCES txn(id),   -- the version this one replaces; NULL for a key's first
  -- the transaction as of this version; a 'remove' copies the version it removes
  account_id     TEXT NOT NULL REFERENCES account(id),
  status         TEXT NOT NULL CHECK (status IN ('posted','pending')),
  date           TEXT NOT NULL,
  amount_cents   INTEGER NOT NULL,             -- of one copy
  count          INTEGER NOT NULL CHECK (count >= 1),
  description    TEXT NOT NULL,
  merchant_hint  TEXT NOT NULL,
  attrs_json     TEXT NOT NULL
) STRICT;
CREATE INDEX txn_key ON txn(key, id);
CREATE UNIQUE INDEX txn_prev ON txn(prev_id) WHERE prev_id IS NOT NULL;  -- a version is replaced once
CREATE INDEX txn_date ON txn(date);
CREATE INDEX txn_account_date ON txn(account_id, date);

-- Which raw records observed a transaction. Rows are only ever added.
CREATE TABLE txn_source (
  txn_key       TEXT NOT NULL,
  raw_record_id INTEGER NOT NULL REFERENCES raw_record(id),
  PRIMARY KEY (txn_key, raw_record_id)
) STRICT;

-- Manual decisions, one version per edit. txn_key has no foreign key: a decision
-- outlives the transaction it was made on. Clearing a decision is a version with nothing set.
CREATE TABLE txn_override (
  id          INTEGER PRIMARY KEY,
  txn_key     TEXT NOT NULL,
  change_id   INTEGER NOT NULL REFERENCES change_log(id),
  prev_id     INTEGER REFERENCES txn_override(id),
  category_id INTEGER REFERENCES category(id),
  merchant    TEXT,
  note        TEXT,
  hidden_count INTEGER NOT NULL DEFAULT 0,     -- copies removed from every list and total
  excluded_id INTEGER REFERENCES category(id),   -- the reason it is excluded for, beside its category (03 §2.3)
  spread_months INTEGER CHECK (spread_months BETWEEN 2 AND 120)  -- over how many months it counts (03 §3.1)
) STRICT;
CREATE INDEX txn_override_key ON txn_override(txn_key, id);
CREATE UNIQUE INDEX txn_override_prev ON txn_override(prev_id) WHERE prev_id IS NOT NULL;

-- The log is append-only: every log table refuses UPDATE and DELETE.
CREATE TRIGGER change_log_no_update BEFORE UPDATE ON change_log
  BEGIN SELECT RAISE(ABORT, 'change_log is append-only'); END;
CREATE TRIGGER change_log_no_delete BEFORE DELETE ON change_log
  BEGIN SELECT RAISE(ABORT, 'change_log is append-only'); END;
CREATE TRIGGER import_file_no_update BEFORE UPDATE ON import_file
  BEGIN SELECT RAISE(ABORT, 'import_file is append-only'); END;
CREATE TRIGGER import_file_no_delete BEFORE DELETE ON import_file
  BEGIN SELECT RAISE(ABORT, 'import_file is append-only'); END;
CREATE TRIGGER import_file_state_no_update BEFORE UPDATE ON import_file_state
  BEGIN SELECT RAISE(ABORT, 'import_file_state is append-only'); END;
CREATE TRIGGER import_file_state_no_delete BEFORE DELETE ON import_file_state
  BEGIN SELECT RAISE(ABORT, 'import_file_state is append-only'); END;
CREATE TRIGGER raw_record_no_update BEFORE UPDATE ON raw_record
  BEGIN SELECT RAISE(ABORT, 'raw_record is append-only'); END;
CREATE TRIGGER raw_record_no_delete BEFORE DELETE ON raw_record
  BEGIN SELECT RAISE(ABORT, 'raw_record is append-only'); END;
CREATE TRIGGER txn_no_update BEFORE UPDATE ON txn
  BEGIN SELECT RAISE(ABORT, 'txn is append-only'); END;
CREATE TRIGGER txn_no_delete BEFORE DELETE ON txn
  BEGIN SELECT RAISE(ABORT, 'txn is append-only'); END;
CREATE TRIGGER txn_source_no_update BEFORE UPDATE ON txn_source
  BEGIN SELECT RAISE(ABORT, 'txn_source is append-only'); END;
CREATE TRIGGER txn_source_no_delete BEFORE DELETE ON txn_source
  BEGIN SELECT RAISE(ABORT, 'txn_source is append-only'); END;
CREATE TRIGGER txn_override_no_update BEFORE UPDATE ON txn_override
  BEGIN SELECT RAISE(ABORT, 'txn_override is append-only'); END;
CREATE TRIGGER txn_override_no_delete BEFORE DELETE ON txn_override
  BEGIN SELECT RAISE(ABORT, 'txn_override is append-only'); END;

-- SETTINGS (edited in place; every edit logged in change_log) ----------------

-- Mirrors core.yaml at startup. Rows are deactivated, never deleted.
CREATE TABLE account (
  id         TEXT PRIMARY KEY,                -- part of every transaction key: never rename
  name       TEXT NOT NULL,
  type       TEXT NOT NULL CHECK (type IN ('checking','savings','credit_card')),
  format_id  TEXT NOT NULL,
  active     INTEGER NOT NULL DEFAULT 1,
  sort_order INTEGER NOT NULL DEFAULT 0
) STRICT;

-- Never deleted: one no longer wanted is archived. One of kind excluded is a reason to exclude (03 §2.3).
CREATE TABLE category (
  id         INTEGER PRIMARY KEY,
  name       TEXT NOT NULL UNIQUE,
  grp        TEXT NOT NULL DEFAULT '',
  kind       TEXT NOT NULL CHECK (kind IN ('expense','transfer','excluded')),
  archived   INTEGER NOT NULL DEFAULT 0,
  sort_order INTEGER NOT NULL DEFAULT 0
) STRICT;

CREATE TABLE rule (
  id              INTEGER PRIMARY KEY,
  position        INTEGER NOT NULL,            -- 1 = tested first
  enabled         INTEGER NOT NULL DEFAULT 1,
  conditions_json TEXT NOT NULL,
  category_id     INTEGER REFERENCES category(id),
  merchant_name   TEXT,
  note            TEXT,
  created_at      TEXT NOT NULL
) STRICT;

-- A category's budget from start_month until a later row.
CREATE TABLE budget (
  category_id  INTEGER NOT NULL REFERENCES category(id),
  start_month  TEXT NOT NULL,
  amount_cents INTEGER,                        -- NULL ends the budget
  keeps        TEXT NOT NULL CHECK (keeps IN ('month','always','year')),  -- of what a month leaves (03 §4.2)
  PRIMARY KEY (category_id, start_month)
) STRICT;

-- The plan's total (03 §4.2): what may be spent in a month, from start_month until a later row.
CREATE TABLE plan_total (
  start_month  TEXT PRIMARY KEY,
  amount_cents INTEGER NOT NULL
) STRICT;

-- THE CACHE (recomputed, not logged) -----------------------------------------

-- What the classifier makes of each current transaction: a pure function of the transactions, the rules and
-- the decisions.
CREATE TABLE txn_class (
  txn_key     TEXT PRIMARY KEY,
  category_id INTEGER REFERENCES category(id),
  merchant    TEXT NOT NULL,
  source      TEXT NOT NULL CHECK (source IN ('manual','payment','rule','money_in','none')),
  rule_id     INTEGER,
  paid_account TEXT REFERENCES account(id),   -- the card a card payment pays (03 §5), on both of its sides
  -- the reason it is excluded for, beside its category; neither a card payment nor money in is excluded (03 §5.5)
  excluded_id INTEGER REFERENCES category(id)
              CHECK (excluded_id IS NULL OR source NOT IN ('payment','money_in')),
  CHECK ((source = 'payment') = (paid_account IS NOT NULL)),
  CHECK (source NOT IN ('payment','money_in') OR category_id IS NULL)
) STRICT;

-- THE VIEWS ("current" is always a view over the log) ------------------------

CREATE VIEW import_file_current AS
  SELECT f.*, s.id AS state_id, s.change_id, s.status, s.account_id, s.format_id, s.parser_version,
         s.min_date, s.max_date, s.min_posted_date, s.max_posted_date, s.report_json
    FROM import_file f JOIN import_file_state s ON s.file_id = f.id
   WHERE s.id = (SELECT MAX(id) FROM import_file_state WHERE file_id = f.id);

-- The ledger now: versions nothing has replaced, that are not removals.
-- A transaction that comes back after a removal is an 'add' whose prev_id is the removal.
CREATE VIEW txn_current AS
  SELECT t.* FROM txn t
   WHERE t.op <> 'remove'
     AND NOT EXISTS (SELECT 1 FROM txn n WHERE n.prev_id = t.id);

CREATE VIEW txn_override_current AS
  SELECT o.* FROM txn_override o
   WHERE NOT EXISTS (SELECT 1 FROM txn_override n WHERE n.prev_id = o.id);

-- Copies that count, and the transaction's total.
CREATE VIEW txn_total AS
  SELECT t.key AS txn_key,
         MAX(t.count - COALESCE(o.hidden_count, 0), 0)                  AS copies,
         t.amount_cents * MAX(t.count - COALESCE(o.hidden_count, 0), 0) AS total_cents
    FROM txn_current t LEFT JOIN txn_override_current o ON o.txn_key = t.key;

-- Every report reads this. A transaction of no amount, or with every copy hidden, has no row. An excluded
-- transaction is counted under its reason, whatever its category, so it is in no category's spending.
--
-- A row is a part of its transaction, and counts on its own date. A transaction that is not spread is one
-- part, the whole of it on its date. One spread over N months is N parts: part k, from 0, is dated k months
-- after the transaction, on its day of the month or on the month's last day where it has no such day; each is
-- the total divided by N with the fraction of a cent dropped, and the last takes what that leaves, so the parts
-- add up to the total and none has the other sign.
--
-- The spread transactions are found from their decisions, which are few, so that a sum over a few dates reads
-- only the transactions of those dates and not the whole ledger.
CREATE VIEW allocation AS
  WITH RECURSIVE nth(part) AS (SELECT 0 UNION ALL SELECT part + 1 FROM nth WHERE part < 119),
  whole AS (
    SELECT tt.txn_key, COALESCE(c.excluded_id, c.category_id) AS category_id, tt.total_cents, t.date
      FROM txn_total tt JOIN txn_class c ON c.txn_key = tt.txn_key JOIN txn_current t ON t.key = tt.txn_key
     WHERE tt.copies > 0
       AND c.source NOT IN ('payment','money_in')   -- neither is in any report (03 §5.2, §5.5)
       AND tt.total_cents <> 0),
  spread AS (SELECT txn_key, spread_months AS parts FROM txn_override_current WHERE spread_months IS NOT NULL)
  SELECT txn_key, category_id, total_cents AS amount_cents, date, 0 AS part, 1 AS parts
    FROM whole WHERE txn_key NOT IN (SELECT txn_key FROM spread)
  UNION ALL
  SELECT w.txn_key, w.category_id,
         CASE WHEN n.part < s.parts - 1 THEN w.total_cents / s.parts
              ELSE w.total_cents - (w.total_cents / s.parts) * (s.parts - 1) END,
         MIN(date(w.date, 'start of month', '+' || n.part || ' months', '+' || (substr(w.date, 9, 2) - 1) || ' days'),
             date(w.date, 'start of month', '+' || (n.part + 1) || ' months', '-1 day')),
         n.part, s.parts
    FROM spread s CROSS JOIN whole w ON w.txn_key = s.txn_key CROSS JOIN nth n ON n.part < s.parts;
```

## 4. Backups and export

- **Snapshot**: `VACUUM INTO` a temporary file in `backups/`, which is then opened read-only, checked (`PRAGMA integrity_check`, schema version, and the row counts of `change_log` and `txn` against the live database), synced and renamed to `budget-<yyyymmdd-hhmm>-<reason>.sqlite3` (local time; a second one in the same minute ends `-2`). Folder 0700, files 0600. Reasons: `nightly`, `migration`, `manual`, and `reparse` and `apply` from their packages. A file in `backups/` whose name has any other reason is not a snapshot: it is not counted, not compared with and never deleted. A snapshot cannot be taken inside a write transaction: it is taken before the write begins.
- **When**: nightly at `backup.hour`, and a minute after start when a nightly one is due and was missed; before every migration (the core refuses to start if that snapshot fails, and the database is untouched), reparse and apply.
- **Only when something changed (decided by the user, 2026-12-08; WP-21D).** The nightly run takes a snapshot only if the database has changed since the newest snapshot, of any reason: the two differ in the schema version, the number of rows in `change_log`, the id of its newest row or the number of rows in `txn` (every write appends to `change_log`, a migration changes the version). What the snapshot holds is read from its file. A database that has not changed is not snapshotted again, so the folder never fills with identical copies; the run then writes no export and deletes nothing. At start a run is due when the oldest change that the newest snapshot does not hold (the first `change_log` row beyond the snapshot's newest) was made before the last nightly hour: that hour should have saved it, and passed without the core running or failed. Changes made after that hour do not cancel the missed night; when every unsaved change was made since the hour, they wait for the next one. A migration that adds no row is not an unsaved change, though the next nightly run does take a snapshot after it. The log inside the database is what gives the history; a snapshot is the protection against losing or damaging that one file.
- **Retention** (from `core.yaml`, default 14 daily, 24 monthly) runs after a successful nightly snapshot and decides about `nightly` snapshots only: the newest of each of the last `keep_daily` days that have one, the newest of each of the last `keep_monthly` months that have one, and the newest of all. A snapshot of any other reason is never deleted by the core (decided 2026-12-08: the one taken before a migration is the one most worth keeping). Files in `backups/` that are not named as snapshots are never touched.
- **Authored export**: one YAML file holding categories, rules, budgets and overrides, with categories referenced by name. Written beside each nightly snapshot and available from the UI as a download.
- **Apply**: the same YAML can be edited by hand and applied. The core validates it, shows what would change (rows added, changed, removed, and how many transactions would change category), and applies it only after confirmation. This is the bulk-edit path for the initial set of rules and budgets.
- **History**: the log lives only in the database, so the snapshots are what preserve it.
- **The authored file** (WP-21B): `version: 1`; `categories` (name, group, kind, sort order, archived), `rules` in order (conditions as 03 §2.1, category by name, merchant name, note, enabled), `plan` (the totals, `{from, total}`, oldest first), `budgets` (category by name, start month, money string or null to end, `keeps`), `decisions` by transaction key. Written beside each nightly snapshot with the same stem and deleted with it.
- **Applying a file**: for categories, rules, the plan's totals and budgets the file is the whole authored state, so each of those sections must be there (an empty one is written `plan: []`); for decisions it adds. A total the file leaves out is removed; in the `apply` row's counts and in the log the totals are counted with the budget rows, a total's own row being a `budget` row without a category. A category is the saved one of its name (ignoring case); a new name with the group, kind and order of exactly one saved category the file leaves out is a rename; a saved category the file leaves out is archived. Rules become the file's list in its order, keeping the id of a rule that is equal or has the same conditions. A budget the file leaves out is ended from the current month, so past months keep their numbers. A decision whose transaction is not a current posted one is passed over and listed. The plan is shown first and writes nothing; applying takes a snapshot (reason `apply`), keeps the file's bytes in `applied/<sha256>.yaml`, and makes every change in one transaction under one `apply` row whose detail names the file and holds the counts. A file that changes nothing takes no snapshot and writes no row.
- **Disaster recovery**: `archive/` plus the newest authored export is enough to recreate everything: restore the archive, start the core, apply the export. The backup folder and the archive are plain files, so Time Machine or any copy tool covers them.

## 5. Why the database owns rules and budgets instead of YAML files

The UI must be able to create a rule or change a budget in one keystroke, and two writers to one hand-edited file end badly. So the database is the single owner, and YAML is an export and apply format. `core.yaml` holds only what the UI never changes.
