# WP-18B handoff

Branch `wp/18b-rules-categories-screens`. Complete: every acceptance command passes.

## Done
- **§0 One decision, one version.** `DecisionService.set(txnKey, List<Setting>)` sets several fields as one edit:
  one `txn_override` version, one `change_log` row, one transaction; a refusal of any field changes nothing.
  `Setting` is sealed (`Category`, `Merchant`, `Note`, `HiddenCount`); the four single-field edits are now
  one-element calls of it and behave as before. `txn.exclude` uses it for the reason and the note. The golden
  fixture's exclusion of the 23rd is made the same way, so `screen.transaction.excluded` shows one decision row.
- **Groundwork.** `Condition.text/compare` build a condition from an operator as JSON spells it;
  `SuggestedCondition` is the starting condition of a rule made from a transaction; `SourceFormat.cleanMerchant()`
  is true for Apple and Robinhood; `Categorizer.resolveAll` gives what the rules and the decision make of every
  transaction; every `RuleService` edit returns an `Outcome` (the rule and how many transactions changed) and
  `preview` says what an edit that is not made would do; `BrowseService` has `ruleStanding`, `ruleUses`,
  `categoryCounts`, `newestIn`, `attributeNames`.
- **§1 A rule from a transaction.** "Rule from this" on the transactions list (row) and the transaction screen
  opens `rule.form` pre-filled. The form's submit is `rule.preview`, which answers the preview screen; its
  actions are Save rule (`rule.save`) and Edit (`rule.form` with what was typed). Whatever a rule refuses is an
  error on the field that is wrong.
- **§2 Rules.** `screen.rules` with move up, down and to top (`rule.move`), enable or disable (`rule.toggle`),
  delete with a confirmation that says what the rule decides (`rule.delete`), new and edit. Opening a row is
  `screen.rule`: the rule and the transactions it decides now.
- **§3 Categories.** `screen.categories` grouped, with kind, count and archived ones last and muted;
  `category.form`, `category.save`, `category.archive`; opening a row lists the category's transactions.
- **§4 Keys**, home actions `l` Rules and `g` Categories, the table below and in `Labels`.
- **Tests.** `RuleServiceTest`, `SuggestedConditionTest`, `DecisionServiceTest`, `RuleScreensTest`,
  `SuggestedMerchantTest`, `CategoryScreensTest`; 66 golden cases added in `ScreenCases` (`rules`, `categories`), none of which changes
  anything; client snapshots regenerated. The golden fixture gained a disabled rule ("Too broad", last) and an
  archived category ("Film Club").

## Acceptance
1. `scripts/check`: five `ok` lines.
2. `scripts/dev/update-golden`: "golden files unchanged". `scripts/dev/update-snapshots`: "snapshots unchanged".
3. `scripts/e2e`: "7 steps, ok".
4. `git status --short`: empty.

## Keys (one meaning each)

| Key | Meaning | Where |
| --- | --- | --- |
| enter | open the row | home, transactions, transaction, imports, rules, rule, preview, categories |
| u | import a file | home, imports |
| t | all transactions | home |
| i | imports | home |
| z | uncategorized transactions | home |
| l | rules | home |
| g | categories | home |
| [ ] | previous and next month | transactions |
| f | filter | transactions |
| d a m | sort by date, amount, merchant | transactions |
| v | merchant names or statement text | transactions |
| c | categorize | transactions (row), transaction |
| x | exclude, or include again | transactions (row), transaction |
| n | note | transactions (row), transaction |
| + | add: a rule from the transaction, a new rule, a new category | transactions (row), transaction, rules, categories |
| e | edit: the merchant name, the rule, the category | transaction, rules (row), rule, preview, categories (row) |
| h | hide copies | transaction |
| y | save the rule that is previewed | preview |
| < > ^ | move the rule up, down, to the top | rules (row) |
| o | enable or disable the rule | rules (row), rule |
| - | delete the rule | rules (row) |
| b | archive the category, or bring it back | categories (row) |
| s | assign an account | import report |
| w | withdraw | import report |

The `Screen` constructor refuses a reserved key and a key used twice, so every golden screen is a test of it.

## Decisions
- **Decision log detail.** An edit that changes one field is logged as before, `{"txn_key", "field"}`; one that
  changes several is `{"txn_key", "fields": [...]}`, in the order given. Only fields that actually change are
  named, so an exclusion whose note is already there is logged as a plain category edit.
- **What is counted.** Every count (the preview, the message after a save, move, toggle or delete, what a rule
  decides and names, a category's transactions) is over transactions that show, those with a copy that is not
  hidden. A transaction "changes" when its category or its merchant name does.
- **The preview is a screen.** `rule.preview {ref?, values, nav?}` answers `push` with a screen whose `source`
  is the same call, or `replace` when `nav` says so (the core writes that into the Edit path), or `none` with
  the form and its errors. `rule.save {ref?, values}` is called only by the preview's Save action and answers
  `pop`, so the user lands where the form was opened, with a message such as "Saved as rule 1. 10 transactions
  changed." A save that is refused (a category archived since) answers the form over the preview.
- **A draft travels as `values`**, the form's fields by name, with the `ref` it started from: `{rule}` edits
  that rule, `{txn}` is a new rule made from that transaction, none is a new rule.
- **The form has four condition rows** (`field1`, `op1`, `value1` to `value4`), because a protocol form has no
  way to add a row. A rule with more conditions (possible only through a later YAML apply) is listed, moved,
  disabled and deleted as usual, and `rule.form` refuses it with a domain error that says why.
- **Amounts in the form** are typed as money, signed: `-50.00`, or `-50`; a range as `-50.00 and -0.01`. The
  value field is `text`, not `money`, because the same field holds text for the other conditions.
- **An account condition is checked against the accounts**: an unknown id is an error on the value, which lists
  the ids. A rule by itself would accept it and never match.
- **Operator errors are worded for the form** ("For amount choose less than, more than or between."), since
  the form shows operators as words. `Field.requireOperator` keeps its own wording for YAML.
- **`between` out of order** now says "from -50.00 to -0.01" in `Condition` (was a JSON-flavoured message).
- **The pre-filled merchant name** (second pass, `SuggestedMerchant` beside `SuggestedCondition`): a name the
  user gave by hand or a rule gives; otherwise, where the rule starts with `description contains <stem>`, the
  normaliser's output for the stem without a `*` that ends it; otherwise empty. A stem's name is left out when the source gives a clean
  merchant and the transaction already shows that name. `RuleService.starting(txnKey)` returns the condition
  and the name together. The form says that a merchant name is optional and that, left empty, each transaction
  keeps the name it shows now.
- **The starting condition** (`SuggestedCondition.stem`, third pass, the lead's rule): after the ACH detail
  and the Citi suffix are cut, the stem ends before the first word after the first that is a code (it holds a
  digit or starts with `#`); a word that joins a name and a code with `*` ends it after the `*`; a two-letter
  state that ends what is left is dropped. The first word is never dropped. The stem starts the description,
  which a test checks over every description in the committed samples. The form's intro says that a shorter
  text matches more, and the preview shows it.
- **`screen.rule {ref: {rule}}`** is a new method, not in 05 §9: one rule with the transactions it decides now,
  newest first, capped like the transactions list. It has Edit and Enable or disable; delete and the moves are
  only on the list, since they would leave this screen without its rule.
- **Rules list fields**: `#` (value), When (title), Sets (subtitle), Decides, Names (meta), State (status),
  Note (meta), in that priority. A dash stands where a rule does not set that field.
- **Preview list fields**: statement text (title), the category as `now → after` (subtitle), date (status),
  amount of one copy (value), the merchant name as `now → after` (meta). For a rule that sets no category the
  name is the subtitle and the category the meta, so a narrow client keeps the change the rule is made for.
  The amount is an addition to the brief's sample: an amount condition cannot be judged without it.
- **The preview's status line** says how many transactions saving changes, which is the number the save then
  reports. The stats count category and name changes among the matches; a line says how many transactions an
  edit lets go of.
- **Archiving has no confirmation**: it is undone with the same key.
- **A group typed in another case is the group that is there** ("home" joins "Home"), so one group does not
  become two. An empty order puts the category last in its group.
- **Opening a category** calls `screen.transactions` with `ref: {category}`. A view narrowed to a category and
  given no month starts at the newest month that holds the category. Uncategorized is as WP-18A left it.
- **A taken name** is checked in `CategoryMethods` so that it is a field error; the store still refuses it.

## Review at 50, 80 and 140 columns
- **Rules list.** 140: all seven columns, every condition readable; only the two longest are cut. 50: two-line
  records, the conditions with the position, then what the rule sets with Enabled or Disabled; reads well.
  80: `#`, When, Sets, Decides, Names; **When is cut to 26 characters**, which hides the value of most
  description conditions, while Sets is padded to 30. The cause is the client's column fitting (the title is
  given 20 before the other fields join, each up to 30). The conditions are whole on the rule's own screen, in
  the delete confirmation and from about 100 columns. See the open question.
- **Categories list.** 140 and 80: name, count, kind, state under group headings; the name column is mostly
  empty at 140. 50: two lines per category (name and count, kind and Archived), so 25 categories take 50 lines.
- **Rule form.** The box is 64 wide at 80 and 140 and 48 at 50. Twelve condition fields and three more make it
  taller than a 24-line terminal: the frame scrolls with the focus. Errors sit under their field and wrap. At
  50 the hints of the field choices are cut ("the source's mer…"); the labels are whole.
- **Preview.** 140: all five columns, `Uncategorized → Groceries` and the name change whole. 80: statement
  text (cut under 30), amount, category change, date; the name change is left out and the count of name
  changes stands above. 50: statement text and amount, then the category change and date; reads well.

## Open questions
- **The rules list at 80 columns** goes to a client package (decided by the lead).
- **05 §9** does not list `screen.rule`, nor say that `rule.preview` answers a screen and `rule.save` a `pop`;
  all three are accepted by the lead and want writing into the design.
- **An account in a condition** is typed as its id. A form cannot change a field's type with another field's
  value, so there is no choice list for it; the error lists the ids.
