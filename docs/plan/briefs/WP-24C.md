# WP-24C: Spending is spends less refunds; every kind is shown in its colour

Branch: `wp/24c-spending-kinds`. `real-data` only for running `scripts/check-real` and `scripts/propose-real` at the end.

## Goal

The user, 2026-12-08:

- "the number we are trying to arrive at which is how much am I spending. To track that transfers and deposits and income and payments are pretty much not relevant. The only thing that is slightly relevant is refunds, because refunds offset an earlier spend record. It's absolutely critical that you get that part right."
- "you can add up all the spends and all the refunds and get to the bottom line and just ignore all other line items that add money rather then remove money."
- "I want all transaction types to be displayed (and hey color coded too!)" and "color coded so that if the format coming from the bank changes it will be obvious because it will be missing the color code."

Today an uncategorised deposit on checking reduces uncategorised spending, and income counts in the list's `Total`, so spending is wrong until pay and transfers in are categorised. After this package spending is right with nothing categorised but transfers out, and every transaction says what kind it is, in a colour of its own; a plain row is a spend.

## Read

- `CLAUDE.md`
- `docs/design/03-domain.md` §1, §2, §4, §5 (§5.5 is the specification of this package), §7
- `docs/design/05-protocol.md` §5.1 (styles), `docs/design/07-tui.md` §3 (styles)
- Code: `Classification`, `Categorizer`, `CardPayments`, `TxnClasses`, `Txns` (`SHOWN`, `sums`), `BrowseService` (`TxnQuery.counts`, `TxnTotals`), `V003__card_payments.sql` (how a `source` was added and the `allocation` view remade), `budget.core.budget` (`MonthView`, `SpendingReport`, `BudgetReports`), `TransactionsScreen`, `TransactionScreen`, `Labels`, the budget, spending and home screens, `Patterns`, `StructuralCategory`, `RuleService.patterns`/`proposals`; client: `term.py` (`STYLES`), `views.py` (`style_of`)
- `docs/plan/handoff/WP-24.md`, `WP-24A.md`

## Deliver

### 1. Money in (03 §5.5)
- An uncategorised credit (amount above zero) on an account that is not a credit card is **money in**: it counts in no figure. As a payment is: `txn_class.source = 'money_in'`, category null. Order: manual category, then payment, then rules, then money in, then none. `V004` widens the check as `V003` did and marks the rows that are money in; every recompute gives the same.
- Money in is never uncategorised: every count, filter, total and pattern of "uncategorised" leaves it out, as it leaves payments out.
- `income` categories no longer count: only `expense` does. An amount in an income category is money in too.
- So what counts as spending is exactly: every amount that is uncategorised or in an expense category and is not money in (a debit is a spend, a credit a refund), and the bank side of a card payment where the view rule says so (§5.2, unchanged).

### 2. One kind for every transaction
- `Kind`: `spend`, `refund`, `card payment`, `transfer`, `money in`, `excluded`, decided in one pure place from what is stored (the classification, the category's kind, the sign, the account's type). §5.5 has the table.
- The transactions list has a `Kind` column after `Amount`, and the transaction screen a `Kind` item. The kind's cell and the amount's cell take the kind's style: spend none, refund `good`, and four new styles `payment`, `transfer`, `money_in`, `excluded` (05 §5.1). A pending or hidden row stays muted as now. `Uncategorized` in the category column of this list is plain: colour here means kind. A row that is money in and has no category says `Money in` there.
- Total rows: `Total` is spending as above; `Money in (not counted)` joins the card payments, transfers and excluded rows, each label in its kind's style.

### 3. Budget, spending report, dashboard
- `Income` and `Net` leave the summaries and the report: nothing computes a net. The income categories and a line for uncategorised money in are listed apart as `Money in (not counted)`, the way transfers and excluded are.
- Everything else follows from §1 with no further change; say where it did not.

### 4. Patterns and the proposal
- Money in is in no pattern. Remove the structural suggestions that can no longer fire and their word lists; keep what a debit or a card's row can still be given (transfers out, a tax payment). The patterns screen and the file's comments need no new text.

### 5. The exclude form
- One line in the exclude form: a refund on the same card already offsets its purchase, so exclude both or neither.

### 6. Client
- The four new styles in the one table of looks: `payment` cyan, `transfer` magenta, `money_in` blue bold, `excluded` yellow; without colour support they are plain (the `Kind` word tells). A style the client does not know is drawn as `normal`.

## Tests

- **The rule from first principles.** On the samples without rules, for every month and every view (all accounts, each account alone): spending recomputed in the test from the current transactions by §5.5's own words (a card's rows that are no payment count; another account's debits count unless they pay a card in the view; nothing else) equals the list's `Total`, and over all accounts equals the month's spending on the budget screen and the report's column. The test's sum must not go through the code under test other than for which rows are payments.
- The kind table, case by case, as a pure test; and on the authored samples: a credit on checking given an expense category is a refund and reduces that category; given an income category it is money in; a rule's category beats the default; clearing a manual category returns it to money in.
- `V004`: a database made by `V003` with rows of each case migrates to what a recompute gives.
- Screens: golden cases and snapshots for a checking month (money in, a transfer, a payment, a spend, a refund) and a card month; the budget and spending screens without income and net.
- Client: the looks table; an unknown style is normal.
- Real data, counts only: `scripts/check-real` gains an item with, for each account, how many current transactions are of each kind on a home without rules; it fails if any checking credit counts as spending or any card credit that is no payment does not.
- Keep tests DRY and fast: the shared samples homes, the existing screens fixture and test client; report the slowest classes you touched.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `scripts/check-real` exits 0; paste the kinds item.
5. `scripts/propose-real` exits 0; paste its counts.
6. `git status --short` is empty afterwards.

## Out of scope

Splits (WP-25): a split transaction's kind is for that package. A filter by kind. The by-year views (WP-20A). Pairing transfers between tracked accounts.

## Notes

- Do not print row text or amounts from real data; counts only.
- If one definition of "counts" cannot be had without changing transaction keys or the protocol beyond the four styles and the `Kind` column, stop that part and ask.
- No size targets. No new dependencies.
