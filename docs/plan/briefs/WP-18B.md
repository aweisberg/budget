# WP-18B: Rules and categories screens

Branch: `wp/18b-rules-categories-screens`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`. The committed files under `samples/` are scrubbed and may be read freely.

## Goal

The user can teach the app: make a rule from a transaction and see what it would change before saving it, manage the rules list, and manage categories, all from the terminal. Statement text is dirty and variable, so the rule form and its preview are the main tool for getting consistent names and categories; make them pleasant.

## Read

- `docs/design/05-protocol.md`, all of it, including "Decided during the build"
- `docs/design/03-domain.md` §1, §2 (the precedence table and 2.1)
- `docs/plan/handoff/WP-17.md`, `WP-17A.md`, `WP-18A.md` (services, action keys, the golden fixture)
- `core/src/main/java/budget/core/{view,rpc,app,classify}/`, `core/src/test/java/budget/core/rpc/`

## State of the repo

WP-18A is merged: the transaction screens show categories and totals, and a transaction can be categorised, excluded, renamed, annotated and hidden. `RuleService`, `CategoryService` and `Categorizer.classifyAll` (classification under rules that are not saved) exist with no screen. Categories have four kinds: `expense`, `income`, `transfer`, `excluded`.

## Deliver

### 0. One decision, one version

Carried over from WP-18A: excluding a transaction with a note is two edits of `DecisionService` (category, then note), so two override versions, two log rows and two database transactions. Give `DecisionService` one edit that sets several fields at once (one version, one `change_log` row naming the fields, one transaction), use it for the exclude form, and keep the single-field edits as they are. Test: an exclusion with a note is one version and one log row; a refusal of either part changes nothing.

### 1. Rule from a transaction

- A row action on the transactions list and an action on the transaction screen: "Rule from this". It opens `rule.form` pre-filled as 03 §2.1 says: `merchant equals <merchantHint>` for a source that gives a clean merchant (Robinhood, Apple), otherwise `description contains <description without the Citi suffix, trailing digits and codes>`; the category pre-filled with the transaction's current one when it has one; the merchant name pre-filled with the name as shown when that differs from the source text.
- The form holds: up to four conditions (each a field, an operator and a value; field choices `description`, `merchant`, `account`, `amount`, and `attr:<name>` for the attributes that occur in the data), a category (optional; any active category, grouped), a merchant name (optional), a note. Amounts are entered as money and stored as signed cents; the form says that charges are negative. If the protocol's seven field types cannot express a variable number of conditions well, use a fixed number of optional condition rows; say what you chose.
- **Preview before saving** (`rule.preview`): submitting the form first answers with a preview screen or form state showing how many current transactions the rule matches, how many of those would change category, how many would change merchant name, and a sample of up to 20 of them (date, source text, category now → after, name now → after), newest first; and whether an older rule or a manual decision keeps some matches from changing (counts). From the preview: save, or go back and edit with the values kept. A rule matching nothing can still be saved, with a warning.
- `rule.save` adds the rule at position 1 (or updates the one being edited) and answers with a message naming how many transactions changed, returning to where the user started.
- Every `InvalidRule` message reaches the user as a field error on the right field, never `-32603`.

### 2. Rules screen (`screen.rules`)

A list in position order: position, conditions as one readable line (`description contains "WILLOW KETTLE" and amount between -50.00 and -0.01`), what it sets (category, merchant name), how many current transactions it decides (category) and names (merchant), enabled or not (disabled rows `muted`), note. Row actions: edit (`rule.form` with the rule's values, through the same preview), move up, move down, move to top, enable or disable (`rule.toggle`), delete (`rule.delete`, with a confirmation that says how many transactions it decides now). Opening a row shows the rule with the transactions it currently decides (link to the transactions list filtered to them if a filter by rule is cheap; otherwise a list on the rule's screen). Screen action: new rule (empty form). Reachable from home.

### 3. Categories screen (`screen.categories`)

A list grouped by `grp` (`group` rows), each category with its kind, how many current transactions are in it, and archived or not (archived `muted`, shown last in its group or behind a toggle). Row actions: edit (`category.form`: name, group, kind, sort order), archive or bring back (`category.archive`), open (the transactions list filtered to the category). Screen action: new category. The form explains the four kinds in one line each; changing a kind says that it changes what counts as spending. Refusals (duplicate name ignoring case, blank name) are field errors. Reachable from home.

### 4. Protocol table

The methods are those of 05 §9: `rule.form`, `rule.preview`, `rule.save`, `rule.delete`, `rule.move`, `rule.toggle`, `category.form`, `category.save`, `category.archive`, `screen.rules`, `screen.categories`. Keep one key per meaning across screens and list the full key table in the handoff note.

## Tests

- Golden files for every screen, form and preview above (three sizes where the layout content could differ), on the WP-17 sample rules fixture; plus each refusal as a field error.
- Rule from a transaction: the pre-fill for a source with a clean merchant and for one without (Citi suffix and trailing codes removed); the preview's counts equal what saving then changes; a preview writes nothing (row counts of every table unchanged); edit keeps position; save from a transaction lands at position 1.
- Rules screen: move up, down, to top keep positions dense and change classifications; toggle; delete with its count; each logs a change.
- Categories screen: add, rename, change group and kind, archive and bring back; an archived category leaves choice lists but stays on transactions that have it; counts match the transactions list filtered to the category.
- Every `Screen.source` regenerates its screen; every action and submit `Call` binds; action keys are unique per screen and no reserved key is used.
- Client snapshots regenerated (`scripts/dev/update-snapshots`); look at the rule form, the preview and the two lists at 50, 80 and 140 columns and say in the handoff note how they read.
- The architecture test still passes.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.

## Out of scope

Budgets, reports, splits, bulk categorise, YAML export and apply of rules, any change to the client's code (if a screen cannot be drawn well with the existing blocks and form fields, note it for the lead with the snapshot that shows it).

## Notes

- Where 05 or 03 does not say what a screen holds, the lists above decide; where neither does, choose, note it in the handoff, and let a golden file show it.
- Log lines carry ids and counts only.
- There are no size targets: aim for clean design and implementation.
