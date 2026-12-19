# WP-24B: A card payment and its bank side may be three months apart

Branch: `wp/24b-payment-window`. **`real-data`** for the acceptance run of `scripts/check-real` and `scripts/propose-real` only: they print counts and shapes. Do not open anything under `~/budget-data` yourself and never print row text. Do not open `~/budget-secrets`.

## Goal

The user, 2026-12-08: "There is nothing to align payments on a month boundary so yes they can definitely span two months, but generally unless there is a late payment there really can't be more than two months. So 3 months apart is a good limit." Asked whether the five-day pairing window should be widened to that: "Of course widen it!"

The two sides of a card payment pair when they are at most three calendar months apart, and the pairing is closest first, so that a wide window never breaks up a pair that is days apart.

## Read

- `CLAUDE.md`
- `docs/design/03-domain.md` §5.1 (as the lead rewrites it with this brief)
- Code: `budget.core.classify.CardPayments` and its test, `Categorizer.pairing`, `TransactionScreen` (the `Not found` line), `tools` `RealDataTest` item 7 and `missingForms`
- `docs/plan/handoff/WP-24.md`

## Deliver

### 1. The window
- A bank side is a candidate for a card side when its date is no earlier than three calendar months before the card side's date and no later than three calendar months after it. One constant says so; nothing else names five days.
- The transaction screen of a card side with no other side says `Not found: no other account shows this amount within three months`.

### 2. Closest first
- Today each card side, in date order, takes its nearest candidate. With a wide window an early card side whose own bank side is not in the files would take the bank side of the next payment of the same amount, and every later pair of that amount would shift by one.
- Instead: of all the (card side, candidate) pairs inside the window, take them closest in days first; ties by the card side's date, then its key, then the candidate's date, then its key; a pair is taken while both sides have a copy left. A side with n copies still takes n partners.
- Everything else of 03 §5.1 stands: who is eligible, that a card side is a payment even unpaired, that a bank transaction is a payment once any copy is taken and pays the card that took it first.

### 3. The real-data check
- `missingForms` asks whether a Citi credit the format calls no payment would pair with a debit of checking. Over three months that is true of many refunds by chance. It keeps a window of five days, passed in: the pairing takes its window as a parameter, and only this diagnostic passes another.
- Item 7 also prints, over all cards, how many pairs are 0 to 5 days apart, 6 to 31, and more than 31. Counts only.

## Tests

- `CardPaymentsTest`, invented: the two ends of the window (three months to the day pairs, a day more does not, in both directions, across a February); a late payment forty days apart pairs; equal payments in consecutive months each pair with their own bank side; an early card side with no bank side in the files stays unpaired and takes nobody's; two card sides and one candidate at equal distance (the tie order); copies.
- The existing tests that pin five days change with the constant, not by copying.
- The screens test for `Not found`.
- No new fixture home.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `scripts/check-real` exits 0; paste the line of item 7.
5. `scripts/propose-real` exits 0; paste its counts and say whether any differ from the WP-24A run.
6. `git status --short` is empty afterwards.

## Out of scope

Transfers to untracked accounts. The integrity screen. Any change to which transaction a format calls a payment.

## Notes

- If the real-data run pairs anything more than 31 days apart, report the count per card and stop there: the lead decides with the user whether such a pair is right.
- No size targets. No new dependencies. Report the slowest test classes you touched.
