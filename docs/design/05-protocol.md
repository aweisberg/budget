# 05 Protocol

The contract between the core and every UI. A terminal and a phone both implement it, so it describes **what a thing is** (a list of records, a headline number, a destructive action) and never how it is laid out.

## 1. Who decides what

| The core decides | The client decides |
| --- | --- |
| What is on a screen, in what order, sorted and filtered how | How many fields of a record fit, and where they go |
| Every piece of text: money, dates, labels, messages | Which native control draws each kind of block and form field |
| Which fields matter most (a priority on each) | Where actions live: footer keys, toolbar, swipe, menu |
| Which actions exist and what they call | Scrolling, selection, navigation chrome |
| Validation and every workflow step | |

The client never computes, sorts, filters or formats a value. It may leave out the least important fields when space is short, because only the client knows its real space (font, window, rotation, text size).

## 2. Transport

- JSON-RPC 2.0, one request per `POST /rpc` over HTTPS, `Content-Type: application/json`, UTF-8.
- The HTTP status is 200 for every JSON-RPC answer, including errors. Other statuses are transport failures: 403 peer address not allowed, 404 wrong path, 413 body over 32 MB.
- No sessions, cookies or server-side UI state. Every request stands alone.

Error codes: the standard `-32700`, `-32600`, `-32601`, `-32602`, `-32603`, plus `-32000` domain error (the message is fit to show the user) and `-32001` unsupported protocol version.

## 3. Handshake and client context

`system.hello {}` → `{"core_version": "1.0.0", "protocol": [1], "server_time": "…Z"}`. The client checks that its protocol number is in the list. Changes that only add fields or block types do not change the number.

Every UI call carries the same `client` object inside `params`:

```json
"client": {"protocol": 1, "kind": "tui", "size": "regular"}
```

- `size` is `compact` (a phone in portrait), `regular` (a phone in landscape, a narrow window) or `wide`; the terminal client always says `wide` (07 §3), and the web client says the one its width is (10 §5). The core uses it only to decide **how much content** to send, for example 3, 6 or 12 months in the spending report. It never lays anything out.

## 4. The one result shape

Every method except `system.hello` returns a `UiResult`.

```
UiResult {
  nav:       "push" | "replace" | "pop" | "reload" | "none"
  screen?:   Screen       with push or replace
  form?:     Form         show this form over the current screen
  message?:  {level: "info"|"warn"|"error", text}
  download?: {name, media_type, data_b64}     the client saves it
}
```

| `nav` | What the client does |
| --- | --- |
| `push` | Put `screen` on top of the stack |
| `replace` | Swap the top of the stack for `screen` (sorting, filtering, next month) |
| `pop` | Drop the top screen, then reload the one below |
| `reload` | Call the top screen's `source` again and swap the result in, keeping the cursor on the same row `id` if it still exists |
| `none` | Leave the stack alone (a form, a message, a download) |

## 5. Screen

```
Screen {
  source:   Call          the call that regenerates this exact screen, filters and sort included
  title:    string
  subtitle?: string
  blocks:   [Block]       in order of importance, most important first
  actions:  [Action]
  status?:  string        one short line
  refresh?: {after: seconds, call: Call}      WP-42: while the core works on something the screen shows
}
Call { method: string, params: object }
```

`refresh`: once `after` seconds have passed with this screen on top of the stack and no form open, the client makes `call` (adding `client`, as for every call) and applies the result as any other. A result of `none` leaves the screen and arms `refresh` again; a screen that arrives carries its own `refresh` or none. A client does nothing else on a timer.

All view state lives in `source.params`, which the core wrote. Changing the sort is an action whose call returns a `replace` with a new `source`. The client never builds or edits params beyond the three merges in §8.

### 5.1 Cells

```
Cell  = string | {text: string, style?: Style, meter?: number}
Style = "normal" | "muted" | "strong" | "accent" | "good" | "warn" | "bad"
      | "payment" | "transfer" | "money_in" | "excluded"      the kind of a transaction (03 §5.5); a client draws a style it does not know as "normal"
      | "struck"                                              struck through: listed and counted for nothing (WP-36)
```
Text is final and already formatted. `meter` is a proportion (1.0 is full, more is over) for the client to draw as a bar, a ring, or nothing; `text` always carries the same information in words, such as `73%`.

### 5.2 Baseline blocks: every client draws these

**`list`**: records with fields. The workhorse.

```
List {
  type: "list"
  fields: [ {name, title, role, priority: int, align: "left"|"right", elastic?: true,
             sort?: {hint: string, call: Call}, sorted?: "ascending"|"descending"} ]
  rows:   [ {id?, kind: "data"|"group"|"total", cells: [Cell], ref?: object} ]     one cell per field
  select: "none" | "row" | "multi"
  empty_text?: string
}
role: "title" | "subtitle" | "value" | "status" | "meta"
```
- Exactly one field has role `title`. At most one each has `subtitle`, `value` and `status`. The rest are `meta`.
- `priority` 1 is the most important. A client shows fields in priority order as far as its space allows and drops the rest.
- `elastic` (WP-53; user, 2026-12-16: "Only merchant name and description should be allowed to not be fully displayed") marks a column of free text of any length: a merchant's name, a description, a note. A client may cut such a column when room is short and shows the whole text some other way; a column without it is shown whole or not at all.
- `sort` and `sorted` (WP-55; user, 2026-12-17: "can't we get a traditional sorting interface which is you select a column and click on it to specify sort order so we can sort on columns like category as well?"). `sort` is the call that puts the list in the order of that column, with a `hint` under the rule of an action's (§5.4): the column's first direction, or the other way round when the list is in that order already. `sorted` is on the one field the list is sorted by and says which way its values run down the list as shown. The core sorts, in the database, since the list is paged (§12); a client with a header makes it a button that takes the call and marks the sorted one, and builds no call. Only the transactions list carries them: all seven of its columns, with one action `Sort` (`txn.sort.form {screen, values: {column, reversed}}`) for a client without a header to click. First directions: date newest first, amount largest charge first, kind in the order the kinds are listed (03 §5.5), the rest A to Z ignoring case, a category before what has none. Rows equal in the column are newest first either way. Params: `sort` is the column's name and `reversed: true` the other way round.
- A wide client draws columns. A narrow one draws each record as a cell: `title` and `value` on the first line, `subtitle` and `status` on the second, and leaves `meta` to the detail screen.
- `group` rows are section headings, `total` rows are sums. Neither can be selected.
- `ref` is an opaque object naming what the row is, for example `{"txn": "t4f2k…"}`.
- No list is cut short: a long list is sent a page at a time (§12).

**`detail`**: labelled values in groups, for one record.
```
Detail { type: "detail", groups: [ {title?, items: [ {label, value: Cell} ]} ] }
```

**`stats`**: a few headline numbers, such as budgeted, spent and remaining.
```
Stats { type: "stats", items: [ {label, hint, value: Cell, note?: string} ] }   hint: what the figure counts, one sentence as an action's (§5.4; WP-55)
```
A terminal draws them as one line of label and value pairs; a phone as tiles.

**`text`**: lines of prose or a notice.
```
Text { type: "text", lines: [Cell] }
```

### 5.3 No optional blocks

Every client draws the four blocks above, and the core sends nothing else. A chart block that only a client asking for it was sent, with a fallback for the rest, was built and removed (WP-27B): no client drew it. A client that meets a block type it does not know says so in a line where the block would be.

### 5.4 Actions

```
Action {
  id:    string
  label: string
  hint:  string            one sentence, at most 90 characters: what the action does (WP-54)
  role:  "primary" | "normal" | "destructive" | "previous" | "next"
  key:   string            a hint for keyboard clients: one character, or "enter"
  scope: "screen" | "row" | "selection"
  call:  Call
}
```

`hint` (WP-54; user, 2026-12-16: "I need tool tips for everything. Like what imports and apply a file are aren't clear.") is required on every action. The core writes it beside the label, for someone who has not used the action: what happens when it is taken and, where that is not plain, what it leaves alone. It is not the label again: a test over the screens on file fails a hint with fewer than three words of its own, one that is not a single sentence, and an action whose hint differs between screens without being listed. A client shows it where the action is offered (a tooltip, a line under the label, the help) and invents none.
- `role` lets each client place the action properly. A terminal lists keys in a footer. A phone makes `primary` the toolbar button, row actions swipe or menu items, `destructive` red with a confirmation, and `previous` and `next` (previous month, next month) a swipe or chevrons.
- Keys the terminal client keeps for itself and the core never assigns: arrows, `j`, `k`, `g`, `G`, `J`, `K` (07 §3), PageUp, PageDown, Home, End, `q`, Esc, `?`, space, Tab, `r`. A core test fails if a screen uses a reserved key or the same key twice.

## 6. Form

```
Form {
  title:  string
  text?:  [Cell]           explanation or preview lines
  fields: [ {name, label, type, value?, options?, required: bool, error?: string} ]
  submit: Call
  submit_label: string
  destructive?: bool
}
type:    "text" | "choice" | "toggle" | "money" | "month" | "date" | "file" | "files"
options: [ {value, label, hint?} ]        for choice, already in the order to show
```

- Field types say what is being asked, so each client uses its own control: a phone shows a number pad for `money` and a month picker for `month`; a terminal shows a text field with a format hint. Values travel as strings (`"12.50"`, `"2026-03"`, `"2026-03-09"`), `toggle` as a boolean, and the core validates all of them.
- The core sends a form in answer to a call, so defaults and choices fit the row it was opened from. For example the category list for a transaction is ordered with the likeliest first.
- `file` asks the client for a local file by whatever means the platform has (a path in a terminal, the file picker or share sheet on a phone). The value sent is `{"name": basename, "data_b64": …}`.
- `files` (WP-41) asks for one file or more by the same means and sends a list of those values. In a terminal: paths separated by spaces, with quotes for a path that holds one, `~` and `*` understood, and a folder meaning the files in it.
- A form with no fields is a confirmation.
- If validation fails the core answers with the same form again, with `error` set on the offending fields and the user's values kept.

## 7. What each form factor does with one screen

The transactions screen is one `list` with fields: merchant (`title`, 1), amount (`value`, 2), category (`subtitle`, 3), date (`status`, 4), account (`meta`, 5), description (`meta`, 6).

| Client | Result |
| --- | --- |
| Terminal, 140 columns | Six columns |
| Terminal, 80 columns | Merchant, amount, category, date; the other two on the detail screen |
| Phone, portrait | Two-line cells: merchant and amount, then category and date. Swipe a row to categorise. |

The core sent the same screen each time.

## 8. The three merges

These are the only ways a client changes a call:
1. Every UI call: add `client`.
2. A `row` action: add `ref` (the row's). A `selection` action: add `refs` (list).
3. A form submit: add `values` (field name → value).

### Decided during the build (2026-12-07)

- **One key per screen.** An action key is used once on a screen, whatever the scope.
- **Row actions need a `ref`.** A `row` action applies only to a row that has a `ref`; on a row without one the client does nothing.
- **`push` or `replace`.** A `screen.*` call answers `push` unless its params carry `"nav": "replace"`. The core writes that into the calls of sort and month actions and of a search made from the list itself; a screen's `source` never carries it.
- **Form, then change.** A method that needs a form or a confirmation first (`import.assign`, `import.withdraw`) answers with the form when the call has no `values`; the form's submit is the same method, and the merge of `values` (an empty object for a confirmation) makes it act.
- **Lists have no title.** A screen with several lists puts a one-line `text` block before each as its heading.
- The transactions list ends with `total` rows: `Total` for what counts, then `Transfers (not counted)` and `Excluded (not counted)` only when the list holds any (WP-18A). `statement_text: true` shows the source's own merchant text in the merchant column; `hidden: true` also shows transactions whose every copy is hidden.
- `txn.exclude` asks for a reason, a category of kind `excluded`; `{include: true}` undoes a manual exclusion. Both leave the category as it is (03 §2.3). Where a rule excludes the transaction, both answer the categorise form, since a manual category is what overrides a rule. In the transactions list every cell of an excluded transaction's row has the style `struck`, and its kind reads `Excluded: <reason>`. The list's `x` is labelled `Exclude` on every row, since an action's label is the screen's; the transaction screen's reads `Include again` on an excluded one.
- A change that changes nothing answers `reload` with "Nothing changed." and writes nothing.

## 9. Methods in the first release

The client never hard-codes these except `system.hello`, `ui.home` and `import.upload` (for the `budget import` command). Naming: `screen.*` returns a screen, `*.form` returns a form, the rest change something and usually return `reload`.

| Area | Methods |
| --- | --- |
| Entry | `system.hello`, `ui.home {from, to}` (without a period, the current month), `home.range.form` |
| Screens | `screen.budget {month}`, `screen.transactions {from, to, account, category, uncategorized, payments, money_in, hidden, q, sort, reversed, statement_text, search, kind, amount_from, amount_to}`, `screen.transaction {ref}`, `screen.spending {months, month}`, `{by: "year", years, year}` or `{from, to}`, `spending.range.form`, `txn.range.form`, `screen.categories`, `screen.rules`, `screen.imports`, `screen.import {ref}`, `screen.accounts`, `screen.integrity` |
| Transactions | `txn.categorize.form`, `txn.categorize`, `txn.note.form`, `txn.note`, `txn.exclude.form`, `txn.exclude {ref, include}`, `txn.merchant.form`, `txn.merchant`, `txn.hide.form`, `txn.hide`, `txn.spread.form {ref}`, `txn.spread {ref, values: {months}}`, `txn.search.form {screen, values}` |
| Rules | `screen.rule {ref}`, `rule.form`, `rule.preview` (answers the preview screen, or the form with its errors), `rule.save` (called from the preview; answers `pop`), `rule.delete`, `rule.move {to}`, `rule.toggle` |
| Categories | `category.form`, `category.save`, `category.archive` |
| Budgets | `budget.form`, `budget.set`, `budget.range.form {month}`, `plan.form`, `plan.set`, `screen.ahead` (no params; the twelve months after the current month), `screen.spread` (no params; the spread purchases with a part in the current month or later) |
| Imports | `import.form`, `import.upload`, `screen.imported {files}`, `import.assign`, `import.withdraw`, `import.reparse` |
| Config | `config.export`, `config.apply.form`, `config.apply` |
| Claude | `assist.poll`, `assist.cancel`, `screen.proposal`, `proposal.toggle {ref}`, `proposal.open {ref}`, `proposal.apply`, `proposal.dismiss`; WP-43: `proposal.answer.form {ref}`, `proposal.answer`, `proposal.ask`; WP-45: `proposal.categorize.form {ref}` (the ref of a row under a question carries `txn` beside `question`); WP-44: `review.form`, `review.ask`, `screen.review`, `review.toggle {ref}`, `review.open {ref}`, `review.apply`, `review.dismiss`, `assist.ask`, `assist.shown` |

`import.upload {values: {files: [{name, data_b64}, ...]}}` (WP-41) imports every file and returns `push`: for one file its report screen, for several `screen.imported`, one report over them (02 §7). The result carries a `warn` message unless every file sent is accepted now; a client that shows no screen goes by that. The values hold nothing else: no account is given with a file. It is the one call the command line makes directly. The report screen carries the lines of the file that its failed checks name as `detail` groups, one per check, each item's label the line number with its mark (02 §7).

## 10. What this approach cannot do, and what a client may add

- Every interaction is a round trip to the core. That is fine on the home network and means nothing works away from it, which matches the requirement that the core is unreachable from outside.
- Things that belong to a platform stay in that client: a home-screen widget, notifications, the share sheet, Face ID. They are integration code, not budget logic, and they get their content from the same calls.
- A client is free to be better than the baseline within a block's meaning (animation, pull to refresh, a search field that calls the filter action). It is not free to compute anything.

## 11. How the core produces this

- Each method is a Java class registered by name in `MethodRegistry`, with a typed params record and a `UiResult` return. `JsonRpcDispatcher` maps JSON in to a method call and the result out, and knows nothing about HTTP, so it is tested by calling it with strings.
- Each screen is one class in `budget.core.view.screens` that turns service results into a `Screen`. Formatting is in `budget.core.view.Formatters`.
- **Golden files** in `protocol/golden/` hold request and response pairs for every screen and form at each `size`, produced from the committed sample data. Java tests fail when the output changes; the Python client's rendering tests read the same files; an iOS client can use them as its conformance suite.

Decided during the build (WP-20, budgets and reports):
- **The current month** of the dashboard, and of `screen.budget` and `budget.form` called without a month, is the clock's month, or the newest month with a transaction when that is earlier (exports arrive after the month they cover).
- A period is `from` and `to` in every param and ref that names one: two dates as `2026-03-09`, both or neither (03 §4.3, WP-29). A row of a budget or a report is a category over a period: its `ref` is `{category, from, to}` or `{uncategorized: true, from, to}`, which `screen.transactions` reads. `budget.form` reads `{category}` from the row and the month on screen from its own `month` param.
- `screen.spending {from, to}` is the table of one period (03 §4.3): fields `category`, `spent`, and for whole months `target` and `remaining`. `spending.range.form {from, to, values}` and `txn.range.form {screen, values}` are the form that chooses the period, with values `{range, from, to}`: `range` is `day`, `week`, `month`, `three_months`, `six_months`, `year_to_date`, `year` or `custom`, and the two dates are read for `custom` only. The table of the period chosen replaces a table or a list, and is pushed after the columns. The key is `p`; `r` is the client's reload.
- `screen.spending {months, month}`: `month` is the newest month shown (default: the last with a transaction); 3, 6 or 12 months by client size, `months` up to 36. `[` and `]` move the report a month; a row opens its transactions of the newest month shown. Opening any other month's cell needs a cursor over cells in the client and is not built.
- `screen.spending {by: "year", years, year}` (03 §4.1, WP-20A): `year` is the newest year shown (default: the last with a transaction); 2, 4 or 8 years by client size, `years` up to 20. A year before the first with a transaction is no column. `months` and `month` are refused with `by`, `years` and `year` without it, and either pair with `from` and `to`: invalid params. The fields are `y2024` for a year as `m2024-03` for a month, then `total` and `per_month`. `y` (`by_year`, `by_month`) answers the other unit as `replace`; it is also the key that says yes on the two preview screens, and no screen has both.
- `budget.set` sets, changes or ends a budget from a month, with values `{category, amount, per, month, until, keeps, end}`: `until` is the last month the change holds for, empty when it holds until the next change (03 §4.2); `per` is `month` or `year`, `keeps` is `month`, `year` or `always` (03 §4.2); ending is a toggle offered once the category has had a budget. `plan.set {month, values: {amount, per, month, until, remove}}` sets the plan's total from a month or removes the row that starts there. A submit that changes nothing answers "Nothing changed." and logs nothing.
- A `group` row may carry a cell for every field (subtotals); the client draws them under their columns. A group row with at most one filled cell is a heading that spans the line.
- Keys: `b` budget, `p` spending, `A` accounts; archiving a category is `o`.

## 12. Paging

**No list is cut short (user, 2026-12-08: "There should be no limits on any results it should just page through and do additional RPC calls to fetch more").** A list that holds more rows than one answer carries is sent a page at a time:

```
List { ..., more?: Call }                      the call that answers the rows after these
UiResult { ..., rows?: {rows: [Row], more?: Call} }      with nav "none": the answer to a `more` call
```

- `more` is written by the core like `source`: the screen's own params and where to go on. A client calls it unchanged, apart from adding `client`.
- The answer's rows go after the list's last `data` or `group` row. Its `more`, when present, replaces the list's; when absent the list is complete.
- `total` rows are sent with the first page and are over everything the list holds, loaded or not. So is the screen's `status` ("1,214 transactions").
- While a list has `more`, a client says how many rows it holds (`200 loaded so far`). The list carries no count of its own: the screen's `status` or its stats say how many there are.
- A page is 200 rows (one constant in the core). The page a `more` call answers is of the data as it is at that call; a client reloads the screen after every change it makes, which starts again from the first page.
- The method that answers is the screen's own with `.more` after it: `screen.transactions.more`, `screen.rule.more`, `rule.preview.more`, `config.apply.more`. `after` in its params is how many rows precede the page, always a whole number of pages; anything else is refused as invalid params.
- Every client must follow `more`: it is part of the baseline, and the protocol version stays 1 (no client is deployed yet).
- Lists that page: the transactions list, a rule's transactions, a rule preview's matches and the transactions a file changes (all of them now, not the newest 20). The transactions list is read from the database a page at a time, in an order that cannot tie (the sort, then date, then the ledger's place). The other three are not stored: the rules are tested on every transaction at each call and the page is cut from the result (accepted by the lead, 2026-12-08: one household's data). The dashboard's short list of budgets stays a summary: it says how many there are and `Budget` shows them all.

Also decided 2026-12-08 (lead, for the user's requirements of that day; the rules are in [03-domain.md](03-domain.md)):
- Every screen of a period has the same three actions first after what it leads with (03 §4.3, WP-33; the dashboard leads with three, Import files, Budget and All transactions, which are what a phone's toolbar shows: 10 §5, WP-48): `range` (`p`, its period form: `home.range.form`, `budget.range.form`, `spending.range.form`, `txn.range.form`), `previous` (`[`, Earlier) and `next` (`]`, Later). `budget.range.form` answers `screen.budget` for a calendar month and `screen.spending {from, to}` for any other period, where `budget` (`b`) comes back. What `ui.home` opens carries its period.
- `screen.transactions` takes `from` and `to` (a month and a year among them), and `payments` and `money_in` beside `uncategorized`; `screen.spending` takes `by: "year"` (03 §4.1).
- **Claude (WP-42 to WP-44, 03 §7.1).** `suggest.material` and `suggest.file` are gone. `assist.poll` is the `refresh` call (§5) of every screen that shows a job: it answers `none` while the job is asking, `push` with `screen.proposal` once when it is ready (or `screen.review` for a review), and `reload` when it failed, was cancelled, or was shown already, so the screen says what happened and stops calling. `assist.cancel` stops a job that is asking. `screen.proposal` takes no params: it is the proposal that waits, each line a row whose `ref` is `{line}`; `proposal.toggle` accepts a line or not, `proposal.open` answers what the line is about (the rule form filled in, or the transaction's screen), `proposal.apply` and `proposal.dismiss` are confirmed by a form with no fields and answer `pop`. As built (WP-42): `proposal.apply` answers `reload` with a warning when a line could not be written; `proposal.dismiss` with no proposal waiting clears a job that failed, from the dashboard, and answers `reload`; `proposal.open` answers the saved rule's screen for a line that is done, and `none` with the refusal as a warning for a refused line that names no transaction. The rule form a line opens carries where the new rule goes in its `ref`: `{before: rule id}` or `{last: true}`, which `rule.preview` and `rule.save` honour; with neither a new rule is tested first, as before. A client that gets `none` without a message from a refresh call keeps the message it shows, and does not repeat a refresh call that failed until the screen is loaded again. As built (WP-43): a question's rows on `screen.proposal` have the `ref` `{question: id}`, an id that is the question's own while the core runs. `proposal.open` on one, and `proposal.answer.form {ref}`, answer the answer form; `proposal.answer {ref, values: {category, as: once|rule, answer}}` is its submit: a category once answers `reload`, a category as a rule answers the rule form filled in, words answer `reload` and wait. `proposal.toggle` refuses a question. `proposal.ask` (key `T`, offered while an answer waits and no job asks) answers a form with Model and Effort (WP-44) and, submitted, asks again and answers `reload`; `timeout_seconds` is on these forms too, and `max_transactions` on the import form and `assist.ask` (WP-52: text, a whole number in its range, else the error beside the field; `proposal.ask` and `review.ask` do not read `max_transactions`); the same values, `model` and `effort` and these two, are optional in the `values` of `import.upload`, `review.ask` and `assist.ask` and are refused when they are not among the choices; the proposal's screen then carries the job's line and the `refresh` call until the answer has joined. `proposal.apply` answers `reload` while a question stays open. `review.form` and `review.ask {values: {months}}` start the review of all rules; `screen.review`, `review.toggle`, `review.apply` and `review.dismiss` are as the proposal's, and `review.open` lists the transactions a suggestion would change. `assist.ask` starts the import's job by hand from the patterns screen; `assist.shown` answers what would be sent as a screen of text and sends nothing. As built (WP-44): `review.ask {values: {months, model, effort}}`, `months` being `3`, `6`, `12` or `all`; a row of `screen.review` has the `ref` `{suggestion: n}`; `review.open {ref}` answers the suggestion's own screen, whose list of the transactions that would change pages with `review.open.more` (§12), and for a suggestion that is refused or fits no more answers `none` with why as a warning; `review.toggle` is offered there too; `review.dismiss` with no review clears a review's job that failed, from the rules screen. `assist.ask` answers a form with Model and Effort until the submit adds `values`. `assist.shown` is not paged: it is text, about at most one job's transactions. `assist.poll` pushes a review that no client was given before a proposal. Keys: on the rules screen `V` starts a review and `L` opens the one that waits; on the patterns screen `T` asks and `I` shows what would be sent; on the review `o` accepts or not, `y` applies, `D` dismisses.
- **Spread (WP-38, 03 §3.1).** `txn.spread` follows the form-then-change pattern with one field, `months`; emptied, it ends the spread. A row of a list that is a part of a spread transaction has the id `<key>#<k>`, `k` from 1, and the transaction's own `ref`, so every row action acts on the purchase. The actions are `spread` (`s`, on a transaction's screen and on a row) and `spread_purchases` (`S`, on the budget screen and the dashboard).
- **Search (WP-37).** `txn.search.form {screen, values}` replaces `txn.filter.form`. `screen` is the params of the list the form is opened from, as the core writes them, or from the dashboard its period alone. Without `values` it answers the form: text, account, category or a reason to have none, kind (03 §5.5), amount from and to without a sign, the two dates, all dates, and whether hidden ones show. With `values` it answers the list of what they find, `screen.transactions` with `search: true`, in place of the list it was opened from or on top of the dashboard; or the form again as it was filled in, with what is wrong beside its field. `kind`, `amount_from` and `amount_to` (cents, no sign) are params of `screen.transactions` only with `search`. All dates is from the first transaction to the last of the account chosen, and the list then holds those two dates. A search pages, sorts, totals and moves through periods as any list; its subtitle starts `Search · ` and `clear_search` shows the period whole. Values that narrow by nothing are no search. `screen.transactions` no longer takes `values`.
- `screen.patterns`, with no parameters: the patterns of every account by merchant key, fields `pattern`, `count`, `total`, `accounts`, `first`, `last` (03 §7). `config.propose` and `patterns.account.form` are gone (WP-31). A rule's condition has the fields `description`, `merchant` and `account` only (03 §2.1).
