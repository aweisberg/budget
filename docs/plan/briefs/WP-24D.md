# WP-24D: A refund is its own exclusion: no `Refunded` reason

Branch: `wp/24d-no-refunded-reason`.

## Goal

The user, 2026-12-08: "There is no need to exclude refunds since they refund is the exclusion. It's fine if it moves stuff between months. They are rare enough."

A refund already offsets its purchase by counting against spending in the month of its own date (03 §5.5). The seeded exclusion reason `Refunded` invited the opposite: excluding the purchase, or the refund, and so counting the refund twice or not at all. It goes. `Reimbursed` stays as the one seeded reason, and the user can still add reasons.

## Read

- `CLAUDE.md`
- `docs/design/03-domain.md` §1 (categories and their kinds), §5.5 (what counts; the bullet "A refund needs no excluding" is the specification)
- Code: `budget.core.classify.DefaultCategories`, `budget.core.view.forms.TxnForms` (the exclude form), `budget.core.app.SampleRules` and the fixtures that use `Refunded`
- `docs/plan/handoff/WP-24C.md`, `WP-17A.md`

## Deliver

1. **`DefaultCategories` seeds `Reimbursed` alone** under `Excluded`. No migration: a database that already has `Refunded` keeps it, as any category the user made, and it can be archived on the categories screen.
2. **The exclude form** says, in place of the line WP-24C added: `A refunded purchase needs no excluding: its refund already counts against spending.` Nothing else about refunds is added anywhere, and nothing matches a refund to its purchase or moves it to the purchase's month.
3. **Fixtures and tests.** Where a fixture or a test used `Refunded` only because it was seeded, use `Reimbursed`, or drop the use where it showed nothing else. Where a test needs two exclusion reasons (the exclude form's choice, the order of reasons), the fixture adds a second one of its own with an invented name, in one place. `SampleRules`' rule that excluded the points redemption as `Refunded`: a redemption is a credit on a card, so left alone it is a refund and reduces spending; remove the rule, or point it at `Reimbursed` if a test needs a transaction excluded by a rule. Say which.
4. **The proposal file's heading** lists the categories of a fresh database, so it loses `Refunded` with no code change; check that it does.

## Tests

- The default categories: one excluded category, `Reimbursed`.
- The exclude form's lines.
- On the samples, the card credit that the old sample rule excluded as `Refunded` is of kind refund when no rule names it, and the month's spending is lower by it (through the screens, in an existing class).
- Golden cases and snapshots regenerated; say how many changed and why each group did.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `grep -rn "Refunded" core/src/main tui/budget_tui` prints nothing.
5. `git status --short` is empty afterwards.

## Out of scope

Pairing a refund with its purchase. Splits. The remaining exclusion machinery, which stays as it is for `Reimbursed` and the user's own reasons.

## Notes

- No size targets. No new dependencies. Report the slowest test classes you touched.
- Not `real-data`: do not open anything under `~/budget-data` or `~/budget-secrets`.
