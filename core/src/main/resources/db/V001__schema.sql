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
