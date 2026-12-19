# 03 Domain: categories, rules, budgets

## 1. Categories

| Field | Meaning |
| --- | --- |
| `name` | Unique, shown everywhere |
| `grp` | Free-text group used for subtotals, for example `Home`, `Food` |
| `kind` | `expense`, `transfer` or `excluded` |
| `archived` | Hidden from choice lists; history keeps it |
| `sort_order` | Display order within the group |

- `transfer` categories (moves to savings or a brokerage) are left out of spending and budgets. There is no `income` kind (WP-27; user, 2026-12-09: "all I care about is tracking spending. Not income, not investments"): money that comes in needs no category (§5.5).
- `excluded` categories are **reasons for taking an expense out of your numbers**: `Reimbursed`, and any the user adds. (`Refunded` was seeded until WP-24D; see §5.5.) (User requirement, 2026-12-08: "When an expense is excluded the category of exclusion should be specified." Modelled by the lead as a category kind.) Their amounts are left out of spending and budgets exactly like transfers, but they are not transfers and never take part in transfer pairing (§5). A transaction is excluded by a manual decision (the "Exclude" action asks for the reason) or by a rule. **The exclusion is beside the category (WP-36;** user, 2026-12-10: "What I really want is for it be struck out or something but still viewable and readable so I can do things like unexclude it."**).** An excluded transaction keeps the category its decision or the rules give it, stays in that category's lists struck through, with the kind `Excluded: <reason>`, and is in no list's `Total` and no category's spending. Until WP-36 the reason took the category's place.
- Code asks a kind whether it counts (`expense`: yes; `transfer`, `excluded`: no; §5.5) and never compares against `transfer` to mean "not counted".
- A first run seeds a default list (WP-27): `Living` (Housing, Property Taxes, Insurance, Utilities, Groceries, Health, Home Care, Home Services, Car, Subscriptions, Taxes), `Lifestyle` (Dining Out, Entertainment, Travel, Shopping, Clothing, Electronics and Software, Gifts and Donations, Miscellaneous), `Transfers` (Account Transfers) and `Excluded` (Reimbursed). Only an empty category table is seeded; a database that has categories keeps them. Everything is editable from the UI or by YAML export and apply.
- `Uncategorized` is not a category row; it is the absence of one, shown as its own line.

## 2. How a transaction gets its category and merchant name

Category and merchant name are resolved separately, each in this order:

| | Category | Merchant name |
| --- | --- | --- |
| 1. Manual | The current `txn_override` version's category | The override's merchant |
| 2. Card payment | A card payment (§5) has no category and is counted by the view rule (§5.2) | as below |
| 3. Rule | The first enabled rule, by `position`, whose conditions all match **and that sets a category** | The first enabled matching rule **that sets a merchant name** |
| 4. Otherwise | Uncategorised | `MerchantNormalizer.normalize(merchantHint)`, or of the description for a source with no hint |

So a rule that only names a merchant never keeps a later rule from categorising it, and the reverse. (Decided by the lead, 2026-12-07: statement text is dirty, and naming and categorising are separate jobs.) Each manual edit is a new override version ([04-storage.md](04-storage.md) §3).

`txn_class.source` describes the category only (`manual`, `payment`, `rule`, `none`). `rule_id` is the rule that sets the category, which under `manual` is the rule the decision overrides; when no matching rule sets a category it is the rule that named the merchant.

Decided during the build (WP-17):
- A rule or decision that already names an archived category keeps assigning it, also to later imports; only new uses are refused.
- Clearing a manual category hands the transaction back to the rules. "Uncategorised whatever the rules say" cannot be expressed.
- A decision outlives a removal: if a withdrawal brings the transaction back, the decision applies again. A pending transaction takes no decision.
- A `merchant` condition tests the source's hint only; where a source gives none it does not match.
- An edit that changes nothing writes no version and no log row.
- The seed list is in `DefaultCategories`. A database that has categories but none of kind `excluded` is given the default excluded ones at startup, once.

The result is stored in the derived table `txn_class (txn_key, category_id, merchant, source, rule_id)`. `Categorizer` recomputes it for affected transactions after an import and for all transactions after any change to rules, categories or overrides. At this size a full recompute takes well under a second, so there is no cleverness.

### 2.1 Rules

```json
{ "all": [
    {"field": "description", "op": "contains", "value": "WILLOW KETTLE"},
    {"field": "account",     "op": "equals",   "value": "citi-card"}
] }
```

| Field | Value tested | Operators |
| --- | --- | --- |
| `description` | Statement text, verbatim | `contains`, `equals`, `starts_with`, `ends_with`, `regex` |
| `merchant` | The source's `merchantHint`, not the normalised name | same |
| `account` | Account ID | `equals` |

- Text operators ignore case. `regex` uses `java.util.regex` with `find`, and a rule with an invalid pattern is rejected when saved.
- Rules test source text, never normaliser output, so improving the normaliser cannot silently change categories.
- A rule sets a category, a merchant name, or both.
- A new rule is inserted at position 1. The usual reason to add a rule is to correct a broader one, so the newest should win. Rules can be moved.
- There is no condition on the amount or on a source attribute (removed in WP-31, 2026-12-10). User: "Amount ranges and attributes only make sense if you have examples of rules that would benefit"; none of the rules written for the user's data needed one. A form or an applied file that names one is refused: "There is no field “amount”: a condition tests description, merchant or account."

Creating a rule from a transaction: the form is pre-filled with one condition, `description contains <key>`, whatever the account, where the key is the transaction's merchant key (§7); with the name the transaction shows where a rule or a decision gave it one, otherwise the key's name; and with the category it has now. (Before WP-31 it was `merchant equals` or `description starts_with <stem>` by source, which gave one merchant several rules and several names.)

A rule is saved only from its preview, which shows how many current transactions it matches, how many would change category and name, how many keep a manual decision or an earlier rule, and a sample. The form holds up to four conditions.

### 2.2 Merchant normaliser
Display only, deliberately modest, and free to evolve:
- collapse runs of spaces;
- drop the Citi ` null XXXXXXXXXXXX1234` suffix;
- drop a leading payment processor's tag: one of a single list (`SQ`, `TST`, `PY`, `SP`, `IN`, `FH`, `SPO`, `TMS`, `GDP`, `CTLP`, `PPY`, `DNH`, `WL`, `SC`) with the `*` after it, a space or none on either side of the star; `SP` also as a word of its own. Any other name before a star stays;
- drop a trailing phone number, a trailing store number (`#1234`), and a trailing two-letter state;
- for BofA ACH text keep the part before ` DES:`;
- turn ALL-CAPS into Title Case, except that a word keeps its capitals when it has no vowel (`LLC`, `PMT`; `Y` counts as a vowel, so `Lyft` and `Gym` are names) or is one of a short list of acronyms (`USA`, `ATM`, `IRS`, `UPS`, `AAA`).

It cannot remove towns reliably and does not try; a good name comes from a rule. (User, 2026-12-10: "IRS -> Irs, how is that an it's an acronym!")

Robinhood's `Merchant` column is already clean and passes through, except that a merchant written all in capitals gets Title Case like any other text (134 of 3,285 in the samples). A "state" is one of the fifty states or DC, not any two capitals.

### 2.3 Exclusion (WP-36)

- **One rule:** a category of kind `excluded` is a reason wherever it is given, by a rule or by a manual decision, and never a transaction's category (`classify/Reasons`).
- **By a decision:** `Exclude` sets the reason and leaves the category; `Include again` clears the reason and leaves the category; `Categorize` leaves a reason that a decision gave.
- **By a rule:** a rule whose category is a reason excludes, wherever it stands among the rules, and the category comes from the first matching rule of another kind. (Before WP-36 such a rule did nothing when a rule above it gave a category.)
- **Precedence:** a decision that gives a category or a reason decides what the transaction counts as: the rules are then not asked whether to exclude, and it is no side of a card payment. So a category given by hand includes again what only a rule excludes, which is how `Include again` works on such a transaction.
- **Neither a card payment nor money in is excluded.** An excluded credit with no category is uncategorised, not money in.
- **What counts it:** every report reads the view `allocation`, which has an excluded transaction under its reason, so no report asks about exclusion itself. Rule previews and the effects of an applied file compare what a transaction counts under.
- **Lists:** a category's list holds the excluded transactions in it, and a reason's list those excluded for it, each in the row `Excluded (not counted)` and not in `Total`. The uncategorized list holds an excluded transaction that has no category; every count of what waits for a category leaves it out.
- **A reason given as the category is read as the reason.** A decision's stored version may name a reason as its category: that is what it holds once the kind of a category that decisions gave is changed to `excluded`. It is read as that reason with no category of its own, and no stored version is rewritten; the next edit writes the reason where it belongs. The authored file has `excluded: <reason>` beside `category:`, and reads a reason written as the category the same way.

## 3. Allocations

Reports never read a transaction's category directly. They read the view `allocation (txn_key, category_id, amount_cents, date, part, parts)`. A row counts on its own `date`.

- A transaction's **total** is `amount × copies`, where copies is `count` minus any hidden copies ([02-ingest-ledger.md](02-ingest-ledger.md) §3).
- The whole total goes to the transaction's category: a transaction counts whole, in one category, on its own date, unless it is spread over months (§3.1).

There are no splits (removed in WP-30, 2026-12-10). No screen ever made one, each would have meant reading a receipt and typing amounts, and they sat in the path of every spending sum. A charge that covers two budgets goes whole into the one that fits best.

### 3.1 A purchase spread over months (WP-38)

User, 2026-12-10: "take a purchase and say amortize that purchase cost over many months or IOW I want you to add paying for that for a fixed amount over several years/months so I can track big purchases where my budget now needs to account for it going forward. This is for cases where I didn't already save enough in advance."

- **The decision.** A manual decision may say over how many months its transaction counts: `txn_override.spread_months`, 2 to 120, null when it is not spread. Nothing of the transaction changes, and ending the spread (the field emptied) puts every figure back.
- **Parts.** A transaction spread over `N` months is `N` rows of the view, parts 0 to `N − 1`. Part `k` is dated `k` months after the transaction, on its day of the month or on the month's last day where it has no such day. Each part is the total divided by `N` with the fraction of a cent dropped, and the last takes what that leaves, so the parts add up to the total and none has the other sign. The view is the only definition of a part: no Java computes one.
- **Every figure follows.** Spending by month, by year and between two dates, a category's spent and left, rollover and discretionary all sum the view by a row's date, so a part counts in the month it is dated in, in the purchase's category.
- **Only a spend** (§5.5) with an amount can be spread, and not a pending one. A purchase that was spread and later stops being a spend (it is excluded, or a rule makes it a transfer) keeps its parts, under that reason or category, until the spread is ended; its form then takes only the end. The authored file carries `spread: <months>` on a decision and accepts it on any transaction, so that an export applies as it was written.
- **Lists.** A list over a period shows, in place of a spread transaction, a row for each of its parts dated in the period: on the part's date, for the part's amount, saying `part k of N` beside its kind and `k of N` beside its date, and opening the purchase. So the rows still add up to the totals. A search tests a part's amount and date. A list's count is of rows. How far the ledger reaches (`[`, `]`, `All dates`, the current month) is by transactions' own dates: parts dated after the last transaction show in looking ahead and in `screen.spread`, and in a list whose period is typed by hand.
- **Looking ahead (§4.2).** The parts dated in a month ahead whose category has no budget in force that month come off what is ahead in that month and after, and so off `likely`. The usual spending is the mean without such parts, so a part is not counted as known and again as usual. A part whose category has a budget is part of what that budget is taken to spend; where that budget is otherwise spent in full, the months ahead are too high by the part, and the budget's screen shows the overspending when the month comes.
- **What if (§4.4).** A mark is on the purchase. A month is without the part dated in it, and a list without the parts it holds.
- **`screen.spread`** lists the spends that are spread and have a part in the current month or later, the one that ends last first: this month's part, the months left after it, the total, the last month, the category and when it was bought, with a total of this month's parts.
- **Cost.** When no decision spreads anything, lists read the transactions whole and never name the view.

## 4. Budgets

A budget row is `(category, start_month, amount, rollover)`. It applies from `start_month` until a later row for the same category replaces it, so changing a budget never rewrites past months. A row with a null amount ends the budget.

For expense category `c` and month `M`:

```
spent(c, M)     = −Σ allocation.amount_cents for c over transactions dated in M        (refunds reduce it)
target(c, M)    = amount of the latest budget row with start_month ≤ M, or none
carry_in(c, M)  = remaining(c, M−1)  if rollover(c, M) and c had a target in M−1
                = 0                  otherwise
available(c, M) = target(c, M) + carry_in(c, M)
remaining(c, M) = available(c, M) − spent(c, M)
```

- A month is a calendar month, taken from the transaction's date.
- `carry_in` can be negative: overspending reduces next month. (Decided 2026-12-07.)
- Pending transactions count as spent.
- A transaction with a count contributes its total.
- Rollover is computed forward from the category's first budgeted month each time; nothing is stored, so correcting an old transaction corrects every later month.

Worked example, target $400 with rollover from January:

| Month | Target | Carry in | Available | Spent | Remaining |
| --- | --- | --- | --- | --- | --- |
| Jan | 400 | 0 | 400 | 350 | 50 |
| Feb | 400 | 50 | 450 | 480 | −30 |
| Mar | 400 | −30 | 370 | 300 | 70 |

Decided during the build (WP-19):
- An amount lands where its category's kind says, whatever its sign: a credit in an expense category reduces that category's `spent`.
- Uncategorised amounts are spending, so an uncategorised credit on a card reduces uncategorised spending: it is a refund. On any other account it is money in and counts for nothing (§5.5; until 2026-12-08 it reduced uncategorised spending there too, which made pay hide spending).
- `spending = spent in budgeted categories + unbudgeted + uncategorised`. Summary `spent` and `remaining` are of the budgeted categories only. There is no income figure and no net (§5.5).
- `transfer` and `excluded` categories are in none of these. The budget screen and the spending report show what each kind comes to in the period as one muted line, `Transfers (not counted)` and `Excluded (not counted)`, left out when it is zero (WP-27). Opening a line lists the whole period, where its transactions are in their kind's colour under a total of the same name. There is no line for money in, no running total and no "still owed".
- Only an `expense` category takes a budget. An archived category keeps a budget in force until it is ended. Budget rows of a category whose kind is changed away from `expense` are kept and ignored.

`BudgetCalculator` is a pure class: it takes budget rows and monthly spent totals and returns these numbers. Totals shown per month: budgeted, spent, remaining, uncategorised spending and unbudgeted spending.

### 4.1 By year

User, 2026-12-08: "the monthly spending aggregation is great, keep it up, but I will also want an annual version." Lead's design:

- **Spending by year.** `screen.spending {by: "year", years, year}`: the same rows as by month (groups, categories, uncategorised, the total, and a line each for transfers and excluded amounts), with one column per calendar year, newest last, then `Total` and `Per month` (the total over the months the columns cover, divided by their number). 2, 4 or 8 years by client size. A year the data covers only in part says which months in its heading (`2022 Jun–Dec`, `2025 Jan–May`). `[` and `]` move a year. `y` switches between by month and by year, keeping the newest period.
- **Transactions of a year.** `screen.transactions` takes `year` in place of `month`: the same list, filters, sort and totals over the calendar year, by the view rule of §5.2. `[` and `]` move a year; `y` switches between the month and its year. A row of the by-year report opens the transactions of its category in the newest year shown.
- A year's figure is the sum of its months' figures, by construction: both read `allocation` by transaction date.
- Budgets stay monthly. A year of budget against spending is not built.
- **As built (WP-20A).** One type, a period that is a month or a year, runs through the report, the list and their params; there is no query by year, a year is its months summed. `Per month` divides by the months from the first with a transaction to the last, on any account, to the nearest cent. `y` from a month shows its year; from a year it shows the year's last month, or the last month with a transaction when the year holds it. A year before the first with a transaction is no column. A year's list shows dates without the year, as a month's does.

### 4.2 The plan: a total, and discretionary

User, 2026-12-09: the budget is a total for the year that changes month to month, less the budgets of what it costs to live; "the discretionary budget is everything left over", "that is the amount I need to determine every month AND it has to roll over to the next month as unspent AND I need to be able to project what I am likely to be able to spend at times in the future". Some budgets keep what they do not spend ("money that when not spent does NOT go back into the general budget"), others give it back, some at the end of the year. "Underspending is as bad as overspending." Lead's design; all amounts below are invented.

**The total.** A `plan_total` row is `(start_month, amount)`: what may be spent in a month, in force from `start_month` until a later row. The plan begins in the month of its first row, `P`. The user changes the total in any month by adding a row; past months keep theirs.

**What a budget does with what is left.** A budget row's `rollover` becomes `keeps`, with three values (stored as the word, in the column `keeps`):

| `keeps` | What the month leaves, or overspends |
| --- | --- |
| `month` (0) | goes back to discretionary at the end of the month |
| `always` (1) | stays in the budget for good (a maintenance fund) |
| `year` (2) | stays in the budget until December, then goes back to discretionary (a yearly allowance, a bill that comes twice a year) |

**Discretionary** is not a category and takes no budget: it is the total less the budgets, and everything spent outside a budgeted category is spent from it. For a month `M ≥ P`, over all accounts:

```
spending(M)     = everything that counts in M (§5.5): the spending report's total
budgeted(M)     = Σ target(c, M) over the categories with a target in M
kept(c, M)      = remaining(c, M)  if c has a target in M+1 and its keeps there is always,
                                    or is year and M+1 is not January
                = 0                otherwise
carry_in(c, M)  = kept(c, M−1) for M > P, and 0 for M = P        (in place of §4's carry_in)

d_target(M)     = total(M) − budgeted(M)
d_carry_in(M)   = Σ over P ≤ m < M of (total(m) − spending(m))  −  Σ over c of kept(c, M−1)
d_available(M)  = d_target(M) + d_carry_in(M)
d_spent(M)      = spending(M) − Σ spent(c, M) over the categories with a target in M
d_remaining(M)  = d_available(M) − d_spent(M)
```

- Nothing is lost and nothing is counted twice: `Σ remaining(c, M) + d_remaining(M) = Σ over P ≤ m ≤ M of (total(m) − spending(m))`. A test holds this for every month of the samples.
- Nothing is carried into `P`: no budget and not discretionary starts with unspent money from before the plan. (This is carried-over budget, not an account balance; the app tracks none.) To bring in money already set aside, give that budget, or the total, a larger amount in its first month.
- Nothing is stored: every figure is worked out forward from `P` on each call, so a corrected transaction or a changed budget corrects every later month.
- `d_target` can be negative (the budgets exceed the total); it is shown as it is.
- Without a `plan_total` row there is no discretionary and §4 holds as it was, `month` carrying nothing and the other two carrying; a `year` budget then carries into January too, there being no discretionary for what it had left to go back to. A month before `P` is shown the same way, without a total or discretionary.
- A total is set from a month with `plan.set`, for a month or for a year (a twelfth, to the nearest cent), and the same form removes the row that starts in a month: the row before it then runs on, and removing the first row moves `P` or ends the plan. A total cannot be less than zero.
- On screen (WP-28) the figures of a budget and of discretionary are `Budget`, `Rolled over`, `Available`, `Spent` and `Left`; the names in these formulas (`target`, `carry_in`, `remaining`) are the protocol's field names. `Discretionary` is a row after the budgets with the categories that have no budget, and what has no category, under it as what it was spent on. The default group of categories is `Lifestyle` so that no screen has two rows of that name.

Worked example. Total 6,000 a month. Groceries 800 (`month`), Home Care 500 (`always`), Health 300 (`year`): budgeted 1,600, `d_target` 4,400.

| | Groceries | Home Care | Health | Discretionary |
| --- | --- | --- | --- | --- |
| Jan available | 800 | 500 | 300 | 4,400 |
| Jan spent | 700 | 0 | 100 | 4,000 |
| Jan remaining | 100 | 500 | 200 | 400 |
| Feb carried in | 0 | 500 | 200 | 500 (400, and the 100 groceries left) |
| Feb available | 800 | 1,000 | 500 | 4,900 |

In January of the next year Health carries nothing in and what it had left is in discretionary's carry.

**Looking ahead.** `C` is the current month as the dashboard has it (05 §9): the clock's month, or the newest month with a transaction when that is earlier, so a month whose export has not arrived is never read as a month in which nothing was spent. For a month `F` after `C`:

```
adds(m)   = d_target(m)                                   what the month adds to discretionary
ahead(F)  = d_remaining(C) + Σ over C < m ≤ F of adds(m)   if nothing more is spent from discretionary
            + Σ min(0, remaining(c, C)) over the budgets that keep nothing at the end of C
            + Σ remaining(c, C) over the budgets whose keeps is year, once F is the next January or later
usual     = mean of d_spent(m) over the last six whole months of the plan before C (fewer if the plan is younger; none if it has no whole month)
likely(F) = ahead(F) − usual × (months from C+1 to F)      if discretionary is spent as it has been
```

`screen.ahead` lists the next twelve months with `adds`, `ahead` and `likely`. It reads the totals and budgets in force in those months, so a total or a budget entered for a later month is reflected. The budgets are taken as spent exactly from the month after `C`, so a `month` budget gives nothing back and a `year` budget gives back in January what it holds now (user: "if our healthcare costs are lower then expected then the next year that is money that rolls into discretionary spending"). It answers "can we afford this in June": `ahead` is the most there can be, `likely` what there will be at the usual rate. Without a whole month of plan there is no `likely` column. A budget that is already overspent in `C` and keeps nothing at its end has cost discretionary that much whatever happens next, so it counts against `ahead`; a surplus of such a budget does not count, the month not being over. A budget that ends, or changes what it keeps, in a month ahead is not looked at: what it holds comes back when that month is real. On screen the columns are `Total`, `Budgeted`, `Adds`, `At most` (`ahead`) and `Likely`; the dashboard says the third month's `At most` and `Likely` in one line.

**Entering amounts.** A total or a budget is entered per month or per year; a yearly amount is stored as a twelfth of it, to the nearest cent.

**Stored and logged.** Table `plan_total (start_month TEXT PRIMARY KEY, amount_cents INTEGER NOT NULL)`, edited in place. Its edits are `budget` rows of the change log whose row has `category_id` null (`change_log.kind` has a `CHECK` that a new kind would need the table rebuilt for). In the authored file: `plan:` a list of `{from, total}`, and each budget's `keeps: month | year | always` in place of `rollover`.

**A change over a range of months (WP-34).** User, 2026-12-10: "each month should inherit the budget for the previous month... They change infrequently. I would also ultimately need to be able to apply a budget (which is always month granularity) to a range of months". A budget and the total already hold from their month until a later row. Both forms take an optional `Until month`: the change then holds from its month to that one, and the month after is as it was before the change (the earlier amount and `keeps`, or no budget). It is stored as the rows it comes to, one at the first month and one after the last, written and logged as one change; rows that started inside the range are replaced. A range of the total that would leave a month of the plan without one is refused.

As built (WP-34): the rule is `budget.core.budget.Until`. A row that already starts in the month after the range stays as it is. An end over a range brings the budget back after it. `Until` with `Remove the total` is refused, and so is a range of the total where no total was in force in the month after: a month of the plan always has a total. Both forms say that an amount holds for its month and every month after until it is changed.

**A change without an Until month holds for every month after (WP-35).** User, 2026-12-10: "I would set the budget in November and for it to roll foward to December and December doesn't list the correc value ... it needs to correctly update all those upcoming ones." Until WP-35 a row that started in a later month outlived a change made from an earlier one. From WP-35 a change of a budget, of the total, or the end of a budget made without an Until month removes the rows that start after its month, as one logged change, and says what it replaced. With an Until month the rule above is unchanged. An applied file states rows and is not affected.

As built (WP-35): the rule is `Until.budget(rows, change)` and `Until.total(plan, change)`. A done change says what it replaced ("It replaces the changes from June 2023 and August 2023."), and one typed for a year says both amounts ("$1,200.00 a year, $100.00 a month"). A budget ended from a month before it began is removed whole, and a total set from before the plan began replaces every later total. Both forms say: "The amount holds from From month on and replaces any change that started later."

### 4.3 Over any period

User, 2026-12-09: "The only relevant information is amount spent over a given time period (day, week, month, year, 3 month, 6 month, YTD, or any arbitrary date range)", and "how much I have spent, what category that spending was part of, and what I have UNSPENT over a given time period". Lead's design.

A **range** is two dates, both included. The named ones are each taken at the clock's date, in the form that `p` opens on the spending screens and on the transactions list:

| Range | Dates |
| --- | --- |
| day | one date |
| week | Monday to Sunday |
| month | the calendar month |
| 3 months, 6 months | the calendar month and the two, or five, before it |
| year to date | 1 January to today |
| year | the calendar year |
| custom | any two dates |

**Moving.** `[` and `]` move a range by its own length, read from its dates: whole months move by as many months and stay whole months; anything else moves by its days. A year to date that does not end with a month therefore moves back by its days and not to last year's year to date (WP-29; accepted as the simpler rule).

**Spending over a range** is one table: the groups and categories, what has no category, and the total, each with what was spent between the two dates (§5.5 says what counts; a transaction is in the range by its date). Transfers and excluded amounts are the two muted lines of the other reports.

**Against the budget.** When the range is whole months (it starts on the first of a month and ends on the last day of one, or today or later in the current month), each row also has what was budgeted and what is unspent:

```
budgeted(c)  = Σ target(c, m) over the months of the range
unspent(c)   = budgeted(c) − spent(c)
```

and with a plan, a `Discretionary` row (`Σ d_target(m)`, `Σ d_spent(m)`, and their difference) and the total row (`Σ total(m)`, the spending, and their difference). The carries of §4 and §4.2 do not enter: over a period the question is plan against actual. A range that is not whole months shows spending only. On screen the columns are `Budget`, `Spent` and `Left`, the budget screen's words. As built (WP-29): a category has `Budget` and `Left` when a month of the range gives it a target, and then has a row also when it spent nothing; `budgeted(c)` sums the months that have a target while `spent(c)` is over the whole range, so a budget that starts inside the range is compared with all of its spending; a group row carries `Spent` only; without a total in every month there is no `Discretionary` row and the total row carries `Spent` only.

**Transactions of a range.** `screen.transactions` takes the two dates in place of a month or a year: the same list, filters, sort and totals. A row of the table opens its category's transactions in the range.

A month's and a year's figures are those of §4 and §4.1: the same sums over `allocation` by transaction date.

**On every screen (WP-33).** User, 2026-12-10: "Time range should generally be pretty negotiable... Pretty much every view should let you pick your time range." Every screen that is of a period (the dashboard, the budget, the spending screens, the transactions list with or without an account) has the same three actions, first in its footer: `p` opens the period form, `[` and `]` move. The dashboard of one month is the month's budget in brief; of several whole months, the range against the budget, without carry-over; of anything else, spending by category. What a screen opens, opens in its period. The budget screen itself is of a month, the only place with what was rolled over: another period chosen there shows the spending screen of that period, and `b` there comes back.

As built (WP-33): the moves are labelled `Earlier` and `Later`, the subtitle saying the period, so an 80-column footer keeps room for a screen's own actions. Only the dashboard of the current month looks ahead. An account opened from the dashboard shows the dashboard's period also when it has nothing there. In the client a choice field lists as many options as the form leaves lines for, at least five.

### 4.4 What if (WP-32)

User, 2026-12-10: "marking transactions as a hypothetical 'what If I hadn't spent that' which is basically things I spent money on, but aspire not to do in the future. The idea is in a month that I am over budget I can select things that I could have avoided spending on, and then figure out from there if that would bring me back under budget." And: "Doesn't need to be persisted I would just do it on a monthly basis."

- **A mark** is on a transaction that counts as spending (§5.5). The user sets and clears it on the transactions list and on the transaction's screen (`w`); `W` on the list clears every mark of the period shown.
- **Marks are kept nowhere.** They are in the core's memory: not in the database, the log, a snapshot or the authored file. They are gone when the core restarts, and every client of a core sees the same ones.
- **A mark changes no figure.** Spending, what is left, what rolls over and looking ahead are as they were. What it adds is beside them: on the list, how many are marked, their sum and the spending without them; on the budget of a month with marks, for each row that holds marked spending and for the total, what is left and what would be left without them.
- It is about one month: nothing of it carries into the next, and the spending tables and by-year views do not show it.
- As built (WP-32): only a spend can be marked, pending ones included, since the user's words are "things I spent money on"; a refund, a card payment, a transfer, an excluded or hidden transaction and money in are refused with the reason. A marked row has `⊘` after its merchant and says `what if` beside its kind. The budget of a month with marks has, last among its headline numbers, `Left without N what-ifs` (the total's), because the rows that say where it comes from are below the budgets. A mark on a transaction that later stops being a spend shows nowhere while that lasts.

## 5. Card payments and credits

User, 2026-12-08: "On credit cards you should identify exactly what is a payment and what is a credit. A payment should not be counted against money not spent, but any kind of credit (cash back, refund) should be counted against money spent. We know which accounts are credit card accounts." And: "The all accounts and checking only views already exist they just need to both work correctly. As should all single account views." The rest of this section is the lead's design for that (2026-12-08).

Money leaves through checking, and a card statement says what it was spent on. So the same spending is recorded twice: once as the payment out of checking, once as the purchases on the card. Every total counts it once.

### 5.1 What a card payment is

- **The card side is told by the format**, from what is stored (description, attributes); no parser version changes. Robinhood and Apple: the `type` attribute is `Payment`. Citi has no type: a description of a payment form ([01-data-sources.md](01-data-sources.md) §3; today `AUTOPAY <digits>RAUTOPAY AUTO-PMT`). Each `SourceFormat` answers this for its own rows. The sign does not matter: a reversed payment is a payment.
- **The bank side is found by pairing.** For a card-side payment of amount `a`, its other side is a transaction of amount `−a` on a tracked account that is not a credit card, dated no more than three calendar months before or after it. (User, 2026-12-08: "generally unless there is a late payment there really can't be more than two months. So 3 months apart is a good limit"; asked whether to widen the first build's five days: "Of course widen it!") Pairs are taken closest first: of all the pairs of a card side and a candidate inside the window, the one fewest days apart is taken first; ties by the card side's date, then its key, then the candidate's date, then its key; a pair is taken while both sides have a copy left. So a wide window never breaks up a pair that is days apart, and a card side whose bank side is not in the files takes nobody else's unless one is left over. A transaction with n copies that count can take n partners. Pending and removed transactions are neither side. A bank transaction with several copies is a payment once any copy is taken, and pays the card that took it first.
- A transaction with a manual category is decided by hand and is no payment.
- **Neither side is a category.** Like `Uncategorized`, "Card payment" is not a category row. A payment has `txn_class.category_id` null, `source = 'payment'` and `paid_account` set to the card's account (on both sides). It is shown as `Card payment` in the category column, with the card's name on the bank side.
- **Order** (§2): a manual category wins; then payment; then rules; then none. A rule cannot make a payment count, and a manual decision can. A transaction with a manual category is neither side of a pair, so deciding one side by hand frees the other, which then falls to the rules.
- **A bank debit with no card side is not a payment.** It is an ordinary transaction: uncategorised, or whatever a rule says. That is right, because nothing else speaks for that spending (the card has no export, or its export does not reach that far). A rule that gives such debits an expense category (say `Card spending without a statement`) is what the patterns screen will suggest; paired payments never reach that rule.
- **A payment is never uncategorised.** Every count, filter and total of "uncategorised" leaves payments out.
- The transaction screen of a payment names the card it pays and its other side, which `P` opens; a card side with none says so.
- Pairing is over all payments, so the payment classification of every transaction is recomputed after any import, withdrawal, assignment, reparse or decision. It is derived: stored only in the cache `txn_class`.

### 5.2 Where a payment counts: the view rule

A view is a set of accounts: all of them, or the one a list is narrowed to.

> **The bank side of a card payment counts as spending exactly when the card it pays is not in the view. The card side never counts.**

| View | What its total holds |
| --- | --- |
| All accounts | Purchases less credits on every card, plus what the other accounts pay directly. No payment on either side |
| Checking only | Everything checking paid out, card payments included: the whole spend, undetailed |
| One card | That card's purchases less its credits. Its payments are listed and not counted |

- The budget screen, the spending reports and the dashboard are over all accounts, so they hold no payment: `allocation` leaves out `source = 'payment'`.
- The transactions list is the view that narrows to an account. Its totals follow the rule: a payment that counts is in `Total`; the card sides that do not count are in a row of their own, `Card payments (not counted)`, beside the transfer and excluded rows.
- **That row is what the cards of the view were paid: the sum of their own sides** (lead, 2026-12-17, WP-54). A bank side that does not count, because its card is in the view, is listed in the payment's colour and is in no total: it is the same money as the card's side. Until WP-54 the row summed both sides, so over all accounts it read `$0.00` in a month in which cards were paid (user, 2026-12-16: "I can see the transaction, just not the summation as a card payment for the entire month"). Each side is in the month of its own date (user, 2026-12-08: "There is nothing to align payments on a month boundary so yes they can definitely span two months"), so a pair that crosses a month's end is in the row of the month of its card side, and the other month lists the bank side alone.
- A list narrowed to the card payments has one `Total`, like a list narrowed to a category: the card sides where the view holds cards, the bank sides where it is a bank account alone. Where it lists a bank side that is in no total, and under a search for that kind, a line under the list says that each payment is listed on both of its sides and summed once.

### 5.3 Credits

Every other positive row on a card is a credit: a refund, a reward, cash back, an adjustment. It reduces spending, of its category when it has one and of uncategorised spending when not (§4). Nothing new: stated here because payments used to be told from credits only by a rule.

### 5.4 Other transfers

Moves between checking and an account the app does not track (savings, a brokerage) are `transfer` categories given by rules, as before (§1). They are not paired with anything.

The integrity screen lists card-side payments with no bank side inside the dates the paying account's files cover: an export is missing or late.

### 5.5 What counts: spending, and the kind of every transaction

User, 2026-12-08: "the number we are trying to arrive at which is how much am I spending. To track that transfers and deposits and income and payments are pretty much not relevant. The only thing that is slightly relevant is refunds, because refunds offset an earlier spend record. It's absolutely critical that you get that part right." And: "you can add up all the spends and all the refunds and get to the bottom line and just ignore all other line items that add money rather then remove money." The running balance is not a figure of this app. The rule below is the lead's; the user called it correct the same day.

> **Spending is spends less refunds. Money that comes in counts for nothing unless it is a refund.**

- **Money in.** An uncategorised credit (amount above zero) on an account that is not a credit card is *money in*: pay, a transfer in, interest, a tax refund. It counts in no figure and needs no categorising. It is stored as a payment is: `txn_class.source = 'money_in'`, category null. Order (§2): a manual category wins; then payment; then rules; then money in; then none.
- **Nothing computes income**, and no category kind names it (§1).
- **A refund** is a credit that counts: on a card, every credit that is no payment (§5.3), uncategorised or in an expense category; on another account, only a credit given an expense category, by hand or by a rule. A refund is in the month of its own date and reduces its category, or uncategorised spending.
- **Money in is never uncategorised**: every count, filter, total and pattern of "uncategorised" leaves it out, as it leaves payments out.
- **What is left to identify** is money out that is not spending: transfers out (a rule each, §5.4) and card payments (found by the core, §5.1). User: "Much smaller set of things to identify. Transfers and payments which should have pretty consistent formats in my data set."

Every transaction has one kind, decided in one place from what is stored:

| Kind | When | Counts as spending | Style |
| --- | --- | --- | --- |
| Card payment | `source = 'payment'` | The bank side, where the view rule says so (§5.2) | `payment` |
| Transfer | Its category is of kind `transfer` | No | `transfer` |
| Excluded | It has a reason, a category of kind `excluded`, beside its category (§2.3) | No | `excluded`; in a list every cell of its row is `struck` |
| Money in | `source = 'money_in'` | No | `money_in` |
| Refund | None of the above, and the amount is above zero | Yes, it reduces it | `good` |
| Spend | None of the above | Yes | none |

- **Every kind is shown, in its colour** (user: "I want all transaction types to be displayed (and hey color coded too!)", "color coded so that if the format coming from the bank changes it will be obvious because it will be missing the color code"). The transactions list has a `Kind` column, and the kind's and the amount's cells take the kind's style. A spend is plain, so a transfer or a payment that the bank began to word differently shows as a plain spend among the coloured ones. `Uncategorized` is plain in that list: colour there means kind.
- The list's `Total` is spending. `Money in (not counted)` is a total row beside the card payments, transfers and excluded rows. The budget screen and the spending report say nothing of money in (WP-27).
- **Money in as a list** (WP-24C). `screen.transactions {money_in: true}` lists the money in that nothing gives a category, beside `uncategorized` and `payments`: the three ways a transaction has no category. It is reached from the list's filter form. A filter by kind is not built.
- **A payment that comes back** to checking (the bank side of a reversed payment, a credit) follows §5.2 as any bank side does: in checking's own view it reduces spending, and over all accounts neither side counts.
- **Where the kind shows.** `Kind` is a `meta` field after `Amount`: always there from 120 columns, and from about 90 beside short names. Narrower, the amount's colour says the kind and the category column says it in words (`Money in`, `Card payment`, the transfer's or the reason's name).
- **A refund needs no excluding** (user, 2026-12-08: "There is no need to exclude refunds since they refund is the exclusion. It's fine if it moves stuff between months. They are rare enough."). A refund counts against spending in the month of its own date, which may not be its purchase's month; nothing pairs the two or moves either. No `Refunded` exclusion reason is seeded (WP-24D): excluding a refunded purchase would count its refund twice, and the exclude form says a refunded purchase needs no excluding. A database made before WP-24D keeps its `Refunded` category until the user archives it.
- A card reward or cash back is a credit on a card, so it reduces spending (user, 2026-12-08: "any kind of credit (cash back, refund) should be counted against money spent").
- **What the source says beside the amount is stored and not shown** (WP-27; user, 2026-12-09: "It's fine to preserve the incoming data, but I don't even want to see the points column displayed in the app", "Just like running balances this information is not relevant"). A transaction's attributes (points, a running balance, the bank's own category) stay in the log and a rule can test them; no screen lists them.

## 6. Hiding

`txn_override.hidden_count` removes that many copies of a transaction from every list and total; hiding all of them hides the transaction. It is a manual tool for a charge you want out of your numbers; charges that a newer download no longer lists are resolved automatically by the ledger ([02-ingest-ledger.md](02-ingest-ledger.md) §4). Nothing is ever deleted from the ledger by hand. Hiding and un-hiding are themselves new override versions, so the history shows who hid what and when it was undone.

## 7. Patterns

User, 2026-12-08: "For the checking account there are regular transfers to/from brokerages and direct deposits from work, refunds from the IRS etc. A relatively small number of patterns. Those should all be found and correctly categorized." And: "The names wouldn't go in the repo they would go in the database." User, 2026-12-10, of the first version, which grouped per account by the start of the description and proposed a file of rules: one merchant came out as five rules with five names. The rest is the lead's design, as rebuilt in WP-31.

A pattern is the uncategorised transactions, of every account, that have one merchant key. Finding them is the core's work; saying what each one is (which company is the brokerage) is the user's, once per pattern, and the answer is a rule in the database.

- **The merchant key** (`MerchantKey`). Its name is the first words of the description as the normaliser cleans it (§2.2, so without a processor's tag): as many as it takes to hold four letters, since a shorter text is part of too many other descriptions. Digits and punctuation are no letters. A `*` ends it as a space does once there are four letters before it. It neither begins nor ends with punctuation, and a text with fewer than four letters in all is its own name. The key is those words as the description itself has them, with its own spacing, in lower case, so `description contains <key>` always matches the transaction it was made from. `WILLOW KETTLE #12 LARKSPUR OH`, `SQ *WILLOW KETTLE` and `Willow Kettle Northtown` all have the key `willow`.
- **Grouping.** Every transaction that is uncategorised (so not a card payment, §5, and not money in, §5.5) is in the pattern of its key, whatever its account. A transaction without text is in a pattern without a key.
- **What a pattern shows:** its key, how many transactions, the total, the accounts, the first and last date. The pattern that spent most is first.
- **The suggested rule** is one condition, `description contains <key>`, naming the merchant with the key's name. It can catch transactions of other patterns whose description has the key further on; the rule's preview shows them before anything is saved. (Counted, not hidden: on the samples 84 of 627 suggested rules do, on the user's exports 110 of 629.)
- **Suggested category, from structure only.** The core holds no names of the user's employer, bank or broker. It suggests a category where the statement's own structure says what the row is: the US Treasury's tax payment (`IRS … USATAXPYMT`) is `Taxes`; a `DES` type or text that is a transfer word (`TRANSFER`, `XFER`, `ACH TRNSFR`) is `Account Transfers`. The word lists are public bank vocabulary, kept in one place. A pattern is suggested a category only when every transaction of it has that structure, since the one rule catches them all.
- **`screen.patterns`** (key `P` on the dashboard and the transactions list): Enter opens the rule form filled in with the pattern's condition, name and suggested category; from there it is the preview and save of any rule. A pattern whose rule gives a category leaves the list. The goal state is an empty list.
- **Taxes** are spending (category `Taxes`). Withholding is not tracked.
- **No bulk proposal.** `config.propose`, the proposal file and `scripts/propose-real` are gone (WP-31): the rules of a new instance are written by reading the transactions (the lead did so for the user's, from a masked view; the AI categoriser planned as the last package does it in the product), and a new merchant afterwards is one line on this screen.

### 7.1 Claude (WP-41 to WP-44; replaces WP-39's `budget suggest`)

User, 2026-12-10: "a feature ... that uses AI to automatically review and categorize expenses and maybe update the rules ... (always trying to simplify and minimize the complexity of the rules)." And: "it will need the set of rules as well in order to make a holistic decision as to what changes to make to the rules."

User, 2026-12-11: "I don't want to have to do the AI based categorization manually on import. If something is uncategorized it should automatically use AI to categorize and then propose the rule changes for the import. ... I also should just be presented this as a dialog box that shows the changes so I don't need to leave the client or muck with files." "Claude needs to run from the core not the mac you import from." "what we should do is separate out reviewing old rules from handling incoming uncategorized things." "wrong category is worse than none and being able to ask and get feedback is the best way to arrive at the correct result."

The core asks Claude (06 §6: how, and what leaves the machine). There are two separate jobs, one automatic and one on demand, and nothing either comes to is applied until the user accepts it.

- **Asking is a job.** An answer takes from seconds to minutes. One job at a time, held in the core's memory with what it came to: `asking` (since when, about how many transactions), `ready` (a proposal) or `failed` (why, in full in the log). It can be cancelled, which stops the program. A job and a proposal that was not applied are lost when the core restarts; nothing of either is in the database.
- **Not set up** (no `assistant` in `core.yaml`, 09 §4): everything else works, nothing is asked, and where a job would have started the screen says that Claude is not set up.
- **What is sent, both jobs:** the categories that can be given (name, group, kind; not archived, not a reason for exclusion); every rule in order, numbered, with its conditions, category and merchant name and how many current transactions it decides; and transactions, numbered, each with its date, amount, account name, description and merchant text. The texts go through the mask (06 §6: numbers only). Never: transaction keys, budgets, the plan, notes.
- **Only the categories there are.** What Claude thinks is missing it says in its notes. When it cannot tell what a merchant is it asks, or leaves the transaction alone: a wrong category hides inside a budget, an uncategorised transaction stays in front of the user.
- **Numbers are resolved when the answer arrives:** a rule number to that rule, a transaction number to its key. What the user does meanwhile cannot make a line mean another rule.

**On import (WP-42).** An import (02 §7; several files are one import) that leaves posted transactions the uncategorized list would show (§5.5) starts a job about them, at most 100 unless another number is chosen (WP-52, below), the newest (lead, WP-43: measured with the real program, 400 with no rules did not answer within 300 seconds and about 100 took a minute; it is also as many as a person can be asked about at once); the report says how many more wait. If a proposal already waits, the job is also about what that proposal was asked about and is still uncategorised, and what it comes to takes the earlier proposal's place. While a job is asking another import starts none and its report says so.

The answer: rules, each a new rule before a numbered one or at the end, or one that takes the place of a numbered rule, with a reason; transactions to categorise once, each with a reason; notes. A line the core cannot honour (a rule number that is not there, a category that is not offered, a rule the rule form would refuse or could not open (more than four conditions), a condition that holds the mask's mark, a line that both replaces a rule and names one to go before, a second line that replaces the same rule or categorises the same transaction) is kept and shown as refused with why. It does not refuse the rest.

**The proposal** is one screen, "Suggested by Claude", pushed in front of the user when the job is ready and reachable from the dashboard while it waits:

- **Rules:** what it sets, its condition, added or in place of which rule, how many of the transactions asked about it decides, how many other transactions would get another category or name (a warning when any), and the reason. Accepted unless the user says otherwise.
- **Categorised once:** date, amount, text, category, reason. Accepted unless the user says otherwise.
- **A line opens what it is about:** a rule line the rule form filled in, from which it is previewed and saved as any rule; a once line its transaction. A line whose rule is saved or whose transaction has a category, however that came about, is done and says so.
- **Apply** writes the accepted lines that are not done as ordinary rule edits and decisions, logged as those are; a rule made this way says in its note that Claude suggested it. Dismiss drops the proposal. Both are confirmed first. **As built (WP-42):** applying writes the lines in order, each as its own edit, and stops at the first that cannot be written: that line stays with why, those before it are written, those after it wait for the next apply. A new rule goes before the rule its line named where that rule is now, and last when it named none or that rule is gone; a line whose replaced rule is gone cannot be applied. The confirmation says how many of the rules to be written also change transactions Claude was not asked about, since a narrow screen does not show that column. A rule put in place of another keeps that rule's note when it has one.

**Questions (WP-43).** Where a category would be a guess, the answer asks: a question in words about one or more of the transactions asked about. A question the core cannot take (no words, no transaction, a number not asked about, a transaction a once line or an earlier question is about) is kept and shown as refused. The questions follow the lines on the proposal, each with how it stands and the newest five of its transactions, then a count of the rest. A question is done when its transactions have a category, however that came about.

**Answering in plain sight (WP-45; user, 2026-12-14: "it has questions, but I don't see a way to interact with them?").** The screen's action `answer` (`N`, Answer a question) opens the form of the first open question without an answer and, once each has one, of the first open question; it leads the actions while a question lacks an answer, so one key and the form go through all of them. A row under a question shows the category its transaction has now and carries `{question, txn}`; `categorize` (`c`) on it, or on a line that categorises once, gives that one transaction a category with the form a list of transactions has. A rule line that is saved says `Saved`, a once line whose transaction has a category `Has a category` and shows that category, a question `Answered`; nothing says "Done". The screen's first text says what became of the transactions asked about, each counted once under the first that holds, as they are classified now: those the suggested rules would decide or a rule decides, those categorised once or otherwise, those a question is about, and those with no suggestion, which stay without a category and can be asked about again from the patterns screen. The four add up to the number asked about.

- **Answered with a category, once:** the question goes and an accepted once line for each of its transactions that is still uncategorised takes its place, with the question as its reason.
- **Answered with a category, as a rule:** the rule form, filled in as a rule made from the question's first transaction starts (§7) with that category; saved as any rule, after which the question is done.
- **Answered in words:** the answer waits under the question and can be taken back. A category and words together are refused.
- **Ask again** (offered while an answer waits) starts a job about the open questions that have an answer in words, with the transactions they still have. A question without an answer is not sent and stays as it is. What comes back joins the proposal: its lines follow the lines there, which stay as they are, accepted or not (a line for a rule or a transaction an earlier line took is refused as a second line); the questions that were sent give way to the ones that came back; its notes follow the notes. While it asks, no question can be answered; dismissing the proposal stops it.
- **Applying** with a question still open writes the lines and keeps the proposal with its open questions; with nothing to write and a question open, only dismissing is offered.
- **Not kept:** answers and questions are in memory with the proposal. Declines and answers are not remembered across proposals (user, 2026-12-11: later, with a table).
- **Numbers are the core's own.** The user never sees the numbers of rules and transactions, and the prompt says so: reasons, notes and questions name a transaction by its text, date or amount.

**Looking further (WP-43).** An answer may, before it decides, ask to see more: at most five looks, each a text to find and how many months back (1 to 120). An answer that looks says nothing else. For each look the core finds the posted transactions of those months whose description or merchant text holds the text, as the search finds text, leaves out the ones asked about, and adds the newest 50 with how many there are in all: each masked as every other, with its date, amount, account, what decides it (rule n, by hand, nothing, card payment, money in) and its category. They have no numbers; nothing is suggested for them one by one. Then the program is run again, from the rules as they stand then, three rounds at most; the last prompt says that no more can be looked for, and its schema has no `look`. The text is Claude's own words and is matched against the real text, so one that holds `#` finds nothing and is said to. The time limit is for each run; cancelling stops whichever runs. The screens that show the job say how many earlier transactions it asked for. This is all the searching Claude can do; it has no tools.

**Review of all rules (WP-44), on demand.** From the rules screen, with how far to look back (3, 6 or 12 months, or everything; 12 unless chosen): the rules, and the period's transactions each with what decides it (rule n, by hand, nothing). The answer is suggestions, each rules to remove, rules to add and a reason. Its screen shows each with how many transactions would get another category and another merchant name; none is accepted unless the user accepts it, and applying is as for a proposal. Declined suggestions are not remembered (user, 2026-12-11: later, with a table).

**Where a job is started by hand (WP-55).** `Ask Claude` is offered on the patterns screen, on the dashboard after `Uncategorized` and on a transactions list narrowed to the uncategorised: one action with one call, while Claude is set up, something is uncategorised and no job is asking. `Review with Claude` is offered on the rules screen and on the dashboard after `Rules`, wherever Claude is set up. While transactions of the period shown have no category the dashboard says in one line under its tiles where they get one (user, 2026-12-17: "I don't see any element in the interface to send transactions to AI for categorization?").

As built (WP-44):
- **What is sent:** every rule with how many of the period's transactions it decides and how many it names, counted over the whole period; and the period's posted transactions, the newest 3,000, each with what decides it and, where another rule gives its name, that rule. The prompt says how many older ones were left out. A review may look further, as an import's job may.
- **A suggestion** is rules to remove and rules to add, each new rule before a rule it names or last, and a reason. Its new rules are added first, then its removals are made, so a rule put before a rule that goes takes its place. One the core cannot honour is kept as refused, with why.
- **What it would change** is counted by the planner that applying a file uses (04 §4), over every transaction and not only the period's. The accepted suggestions are counted and applied together, as one set of ordinary rule edits in one transaction, all or none; a new rule's note says that Claude suggested it and why.
- **No longer fits:** a suggestion that names a rule which is gone or says something else than when Claude was asked cannot be accepted. A rule that only moved still fits.
- **Where it is said:** the review's job, its failure and a review that waits are said on the rules screen; the dashboard says what the job is doing. A review is in memory, as a proposal is; a new one takes the place of one that waits, and applying drops the suggestions that were not accepted.

**Asked by hand (WP-44).** From the patterns screen: the import's job without an import, about what is uncategorised in every account, and "what would be sent", which shows the text exactly and sends nothing. As built: it asks about the newest, as many as were chosen (WP-52), as an import's job does, and its answer takes the place of a proposal that waits; the form says so, and how many open questions go with it. What would be sent is shown whether or not Claude is set up.

**Model and effort, chosen where Claude is asked (WP-44).** User, 2026-12-11: "It should also be configurable the model and effort in the UI when the AI is invoked." Every form that starts a job has two choices, Model (`opus`, `sonnet`, `haiku`, `fable`, and the one `core.yaml` names if it is another) and Effort (`low`, `medium`, `high`, `xhigh`, `max`): the import form, for the job the import starts; the review's form; the form that asks by hand; and Ask again, which is a form for this reason. Each is filled in with what was chosen last, and at first with the values of `core.yaml` (09 §4: `opus`, `high`). The choice is the core's, not a client's, is in memory, and goes back to `core.yaml`'s at a restart. An import sent without a form (`budget import FILE...`) uses the choice as it stands. The line that says what a job is doing names the two. As built: only a value that is offered is ever passed to the program; a form that sends another is answered with the error beside the field, and nothing is imported or asked.

**What Claude's note offers (lead, WP-44 review).** On every screen that says something of Claude, the actions of the moment (stop a job, clear a failure, open what waits) are sent before the screen's own, and the actions that start a job directly after the screen's first: a client with little room shows the first.

**Time limit and how many, chosen with them (WP-52).** User, 2026-12-15: "Make the timeout for claude to categorize things and the number of things categorized every time also configurable". The choice the core holds has two more values, set the same way and kept as long. *Time limit*: the seconds one run of the program may take, from 1 to 3600, at first `core.yaml`'s `timeout_seconds` (600); it is on every form that starts a job. *Transactions at most*: how many transactions one job that categorises is about, the newest, from 1 to 1000, at first `core.yaml`'s `max_transactions` (100); it is on the import form and the form that asks by hand. Ask again is about what its proposal was asked about, and the review of the rules has its own measure, so neither has the second. A value outside its range is answered with the error beside the field, and nothing is imported or asked. More transactions take longer to answer (the measurement above), so the two are raised together. As built: the form that asks by hand says how many transactions have no category and leaves the number it asks about to its field; a job keeps what was chosen when it began, for every run of it; the failure of a run that was stopped names its limit. Measured by the lead with the real program on the samples, `opus` at `high`: 250 transactions with no rules were answered in 135 seconds.

**Limits.** One job at a time. Nothing waits across a restart. An import passed over because a job was asking is not asked about by itself afterwards (asking by hand, WP-44), and of a first import only the newest are asked about, as many as were chosen (100 at first). An import's job that takes a waiting proposal's place drops that proposal's questions and any answer not yet sent. An account name that holds a digit reads `#` in a rule's condition, while a transaction gives the name whole.

**Names with digits (lead, WP-42 review).** A rule's category is sent whole, as the list of categories gives it: masked, it would name no category Claude was given. A rule's merchant name is sent masked. A line that replaces a rule and gives that rule's name as it was shown keeps the name as it really is; any other merchant name that holds `#` refuses the line, so the mark is never saved into a name.
