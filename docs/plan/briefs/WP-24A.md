# WP-24A: Patterns and the proposal file

Branch: `wp/24a-patterns`. **`real-data`** for deliverable 4 only: it runs through `scripts/check-real` and a new script, which print counts and shapes. Do not open anything under `~/budget-data` yourself, never print row text, and never copy a real name into the repo, a test, a commit message, the handoff note or your reply. Do not open `~/budget-secrets`.

## Goal

The user, 2026-12-08: "For the checking account there are regular transfers to/from brokerages and direct deposits from work, refunds from the IRS etc. A relatively small number of patterns. Those should all be found and correctly categorized." And: "The names wouldn't go in the repo they would go in the database. I do want you to tackle how that should work and do the work of finding those in my existing transactions and telling me how to set it up in my instance."

The core finds the patterns in an account's uncategorised transactions; the user says once what each one is; the answer is a rule in their database. This package builds the finding, a screen that turns a pattern into a rule in one step, and a file of proposed rules made from the user's own data.

## Read

- `CLAUDE.md`
- `docs/design/03-domain.md` §2 (rules, the suggested condition of "rule from this transaction"), §5 (card payments: never uncategorised), §7 (new: the specification of this package)
- `docs/design/04-storage.md` §5 (the authored file: export, plan, apply)
- `docs/design/05-protocol.md` §8, §9 and `07-tui.md` (keys)
- Code: `budget.core.classify` (conditions, `MerchantNormalizer`), `RuleService` and the rule form's pre-fill from a transaction, `ConfigExportService`, `ConfigYaml`, `ConfigPlanner`, `ConfigApplyService`, `RuleScreens`, `tools` `RealDataTest` and `scripts/check-real`
- `docs/plan/handoff/WP-24.md` and `WP-21E.md` (test support)

## Deliver

### 1. Patterns (03 §7)
- A pure function from an account's uncategorised transactions to its patterns: the conditions a rule from each transaction would start with (the one place that suggestion is made: use it, do not make a second), and per pattern the count, the number of months, first and last date, total, and direction.
- That suggestion gains, for an ACH row, a second condition `description contains DES:<type>` (03 §7); the rule form made from a transaction shows it too, and its tests and goldens change with it.
- The structural suggestion of a category: one class holding the public word lists, tested word by word on invented text. No name of a company, bank, broker or employer anywhere in the repo.

### 2. `screen.patterns {account}`
- The list of §7, most transactions first, with an account switch like the transactions list's; reached from the dashboard and from the transactions list by a key (propose one that is free; say which).
- Enter opens the rule form filled in from the pattern. Saving goes through the existing preview. A pattern whose transactions are all categorised is gone on reload.
- The status line says how many uncategorised transactions and how many patterns are left.

### 3. `config.propose`
- A download of the authored export with one proposed rule per pattern of every account after the existing rules, as §7 says. The comment lines above each rule: account, count, months, first and last date, total.
- The file must plan and apply as it is on the database it was made from, changing no existing rule, category or budget: test exactly that on the samples.
- The comment lines survive only in the file (the YAML reader ignores comments); say so in the file's heading.

### 4. On the user's data (`real-data`)
- `scripts/propose-real`: imports the real exports into a temporary home outside the repo as `check-real` does (share that code), writes the proposal file to `~/budget-data/setup/proposed-rules.yaml` (folder owner-only, file owner-only), and prints only: per account, the number of uncategorised transactions, the number of patterns, how many patterns and transactions have a structural suggestion and for which category, and how many transactions are in patterns of one transaction. Then it removes the temporary home.
- Run it once and paste its printed counts into your reply. Do not open the file it wrote.

## Tests

- Patterns over the samples: every uncategorised sample transaction is in exactly one pattern; the rule made from a pattern matches exactly the pattern's transactions among the account's uncategorised ones (a property over every sample pattern).
- The screen at the three sizes, golden and snapshots.
- A pattern to a saved rule through the form and preview, and the list after.
- The proposal file: as deliverable 3.
- Samples home built once; existing support used.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `scripts/propose-real` exits 0 and prints counts only; `git status --short` is empty afterwards and nothing under `~/budget-data` other than `setup/` changed.

## Out of scope

Pairing of transfers with untracked accounts. Withholding. The integrity screen. Paging.

## Notes

- If the suggested condition of §2 groups badly on the samples (many patterns of one transaction that a person would call one), report the counts and what shape splits them; do not invent a second grouping without asking.
- No size targets. No new dependencies. Report the slowest test classes you touched.
