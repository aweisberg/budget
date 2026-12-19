# WP-24A handoff

Branch `wp/24a-patterns`. Done, twice: the first pass, and the lead's second pass of five changes. The four
acceptance commands pass after the last commit.

## Second pass (the lead's five changes)
1. **The stem's condition is `description starts_with <stem>`** (`SuggestedCondition`). A rule compares the
   description as the file gave it, unstripped, so a description with white space before its first word does
   not start with its stem: for that one, and only that one, the condition is `contains`
   (`aDescriptionWithWhiteSpaceBeforeItsFirstWordIsTestedByContains`). No sample description begins with
   white space: all 1962 sample rows tested by a stem get `starts_with`, which the sample test asserts. The
   ACH type stays `contains DES:<type>`. `SuggestedMerchant` names the stem for either operator. The rule
   form made from a transaction now starts with `starts_with`; the six `rule.form.*` goldens and snapshots
   changed with it. 03 §2.1 and §7 still say `contains`: the lead changes them after the merge.
2. **A specific rule before a general one.** New pure class `budget.core.classify.ProposedRules`: which
   rules are proposed and in what order. A rule that also catches transactions of another proposed rule's
   pattern comes after that rule; the caught rule is pulled up to stand just before it, and everything else
   keeps the present order (accounts, then most transactions first). Two rules that catch each other's keep
   their order. Each proposed rule carries `above` (what it catches of patterns of rules above it) and
   `beyond` (everything uncategorised it catches outside its own patterns). The comment of a rule with
   `above` gains `also catches <n> transactions of <m> patterns above` (singular forms for 1).
   `RuleService.proposals()` answers `Proposals(rules, alone)`. Tests: `ProposedRulesTest` (invented rows:
   sharing, saved conditions, a chain of three, a pair that catch each other's), `ConfigYamlTest` (the
   writer), `PatternScreensTest` (the invented second card has a cafe and its branch in another town: the
   branch's rule is pulled up, and after applying the branch's transactions carry the branch's name),
   `SamplesPatternsTest.appliedAsItIsEachProposedRuleDecidesTheTransactionsOfItsOwnPatterns`.
3. **No rule for a pattern of one transaction** unless its structure suggests a category. After the last
   rule that has a pattern of an account comes one comment line, `<account>: <n> uncategorized transactions
   are the only one of their pattern and are proposed no rule; categorize them in the client.` (`1 ...
   transaction is the only one of its pattern and is proposed no rule; categorize it ...`). An account with
   such transactions and no proposed rule has its line after the last rule; a file with no proposed rule
   has `rules: []` (or the saved rules) and then the lines. The patterns screen lists every pattern, as before.
4. **The heading says which database the file is for**: made from one database and for that one; applied to
   another it replaces that one's rules, categories and budgets with these, and the plan shows that first.
   It also says the order matters and why some transactions have no rule.
5. **`propose-real` prints more counts**: `rules proposed: N`; per account `proposed no rule: patterns of
   one N` and `rules that catch more than their patterns: N, transactions more M, of patterns above K`
   (a rule is counted in the account of its first pattern; "more" is uncategorised transactions outside
   its own patterns, in any account); for checking `patterns of two or more transactions without a
   suggestion: N`.

### Decisions of the second pass
- **Patterns that share a rule across accounts.** A rule is proposed when any of its patterns has two
  transactions or a suggestion; then every pattern with its conditions is under it, also another account's
  pattern of one, which is then not counted as left out. Two accounts that each have the conditions once,
  with no suggestion, are both left out.
- **Pulled up, not pushed down.** The lead's rule fixes only that the general rule comes after. I move the
  caught rule up to just before the rule that catches it, so a rule of a later account can stand among an
  earlier account's rules (a card whose source gives a clean merchant, `merchant equals NAME`, before
  another card's `description starts_with NAME` that also catches its rows). An account's "proposed no
  rule" line follows the last rule that has a pattern of that account, wherever that is.
- A ring of three or more rules cannot be ordered: the first of them comes after all but the one that led
  back to it. None in the samples.
- `above` and `beyond` count uncategorised transactions only (the members of patterns). What a proposed rule
  does to transactions that have a category already is not counted in the file.
- All five changes are one commit: 1 changes what 2 and 3 are tested on, and the tests they share
  (`SamplesPatternsTest`, `PatternScreensTest`) could not be committed passing in between.

### What the samples show after the second pass (counts only)
- **Wider after 1** (a pattern's rule against the other uncategorised transactions of its account):
  checking 0 patterns wider by 0 transactions (before: 1 by 1); the Citi card 20 by 88 (before: 25 by 276);
  the Robinhood and Apple cards 0. What is left is a stem that a longer stem starts with.
- **The file of the samples without rules**: 307 rules proposed for 818 patterns; 500 patterns of one are
  proposed no rule (checking 12, Citi 207, Robinhood 238, Apple 43). 40 rules carry the `also catches` line,
  for 571 transactions of patterns above; most of those are a Citi rule `starts_with NAME` over the rows of
  a clean-merchant card whose own rule `merchant equals NAME` stands above it. Across accounts 51 Citi rules
  catch 600 uncategorised transactions outside their patterns; within the other accounts none.
- **The property, applied as it is**: every transaction of a proposed pattern is decided (merchant name, or
  category where the rule sets one) by its own rule, except 3 transactions of one rule in a ring of two:
  a stem `NAME` (from a line where a reference follows the next word without a space) and a stem
  `NAME WORD`; each catches the other's rows, their order is kept as the lead said, and the first names all
  six. Besides, proposed rules name 26 transactions that are proposed no rule (a general rule catches a
  pattern of one: wanted, I think) and 6 card payments. The test asserts the ring is the only exception and
  pins 3, 0, 26, 6.
- The ruled samples (10 rules, a budget, a decision): 773 patterns, 288 under a proposed rule, 485 left
  out, 1 rule with a category; the file adds rules only, nothing saved changes, the next file proposes none.

### Slowest test classes touched (second pass)
- core: `SamplesPatternsTest` 1.7 s (1.5 before: one more test, 0.9 s, which applies the file to a copy of
  the imported samples and resolves every transaction), `ProtocolGoldenTest` 1.6 s, `RuleScreensTest` 1.3 s, `RuleServiceTest` 0.2 s, `PatternScreensTest`
  0.2 s, `ConfigYamlTest` 0.06 s, `SuggestedConditionTest` 0.03 s, `ProposedRulesTest` and `PatternsTest`
  under 0.01 s. The slowest of the module are untouched: `RebuildServiceTest` 6.0 s, `SamplesPipelineTest`
  2.8 s, `ReparseServiceTest` 2.5 s.

### Open after the second pass
- The ring of two above: the stem takes a reference glued to a word as part of the name on one line and not
  on the next. Keeping the present order makes the second rule dead for its own rows. Putting the longer
  stem first would not help (it then catches all of the shorter's). A stemming question, not an ordering one.
- The `also catches` line is on 40 of 307 sample rules, mostly for the same merchant on two cards, where
  either rule gives the same name. If that is noise, the line could be kept for patterns of the same account.

# First pass

## Done
- **The suggestion gains the ACH type.** `SuggestedCondition.of` answers a list: the stem (or the clean
  merchant), and for an ACH row `description contains DES:<type>`, the type being what the description has
  between `DES:` and ` ID:` (`achType`). `RuleService.Starting.conditions` and the rule form made from a
  transaction carry both. 244 sample rows have a type. Tests: `SuggestedConditionTest`, `RuleServiceTest`.
  No golden held a form made from an ACH row; one comes with the patterns screen.
- **Patterns (03 §7).** `budget.core.classify.Patterns.of(members, cleanMerchant)`, pure: the uncategorised
  transactions of one account grouped by `SuggestedCondition.of`, text ignoring case, most transactions first
  then by text; a `Pattern` has its conditions, members, count, months, first, last, total and direction.
  `StructuralCategory.of(pattern)` holds the word lists and names a default category or none.
  `RuleService.patterns(accountId)` gives each pattern with the category of that name when the database has
  it unarchived; `RuleService.starting` (the rule form made from a transaction) gains that category, so the
  form is the same from the transaction and from its pattern. `RuleService.proposals(sql)` is for the file.
  Tests: `PatternsTest`, `StructuralCategoryTest` (word by word, invented), `SamplesPatternsTest`.
- **`screen.patterns {account}`** (`PatternsScreen`, `RuleMethods`): the list of 03 §7, most transactions
  first; columns pattern, count, total, suggested, months, first, last, money in or out. A row's `ref` is
  the earliest transaction of its pattern, so Enter is the existing `rule.form` made from a transaction,
  which now starts with the pattern's conditions and suggested category; preview and save are unchanged.
  `a` opens `patterns.account.form`, whose submit replaces the screen, as the transactions list's filter
  does. Status: `15 uncategorized transactions, 8 patterns`.
- **The key is `P`**, on the dashboard and on the transactions list (which passes its account). It was free
  on both; `p` is Spending on the dashboard.
- **`config.propose`** (`ConfigMethods`, `ConfigExportService.propose`, `ConfigYaml.propose`): a download
  `budget-proposed-rules-<minute>.yaml`, the export and the proposals read in one transaction. Reached with
  `E` on the patterns screen ("Propose rules for all"); the design names no place, so this is mine to be
  corrected. The heading says what the proposed rules are, what to do with them, and that the comments are
  only in the file.
- Test support: `ScreensFixture.patterned` (invented checking rows in eight patterns, of which four have a
  suggestion, and two Citi cards that share a cafe) and `ScreensFixture.checking(entries)`, which writes a
  checking export with its sums. Tests: `PatternScreensTest`, `ConfigYamlTest` (the writer),
  `SamplesPatternsTest` (the file applied to the ruled samples: 773 patterns, 765 rules added, nothing saved
  changes, and the next file proposes nothing). Goldens `screen.patterns.{compact,regular,wide}`, `.card`,
  `.none`, `.samples`, `patterns.account.form`, `rule.form.pattern`, `config.propose`,
  `refused.patterns-no-account`; the dashboard's and the transactions list's goldens gain the action.
- Fixed here: the commit before this one (`67d1b9a`) answered an internal error for `rule.form` from a
  transaction without a suggestion (a `Long` unboxed in a conditional). I had committed it without running
  the whole module; `scripts/check core` now runs before each commit.
- **`scripts/propose-real`**: runs `ProposeRealTest` (tools, tagged `real`), which imports the exports into
  a JUnit temporary home as the real-data suite does, seeds the default categories, checks that the file
  plans on that home adding rules and changing nothing else, and writes it to `setup/proposed-rules.yaml`
  beside the exports folder with `OwnerOnly` (folder `rwx------`, file `rw-------`). It prints, per
  account, the uncategorised transactions, the patterns, the transactions in patterns of one, and for each
  suggested default category its patterns and transactions; nothing else. Shared with `check-real`:
  `scripts/lib/real.sh` (the folder, the Maven run, the summary), `RealRun` (accounts, files, `item`,
  `refusals`; taken out of `RealDataTest`), `RealFile`, and `RealHome`, which is now over `Services.over`
  instead of wiring the ingest by hand. `scripts/check-real` prints what it printed before the change, line
  for line.
- Run once on the user's exports: exit 0. Its counts are in my reply to the lead, not in the repo. Dry run
  over a scratch copy of the samples: the counts of `SamplesPatternsTest`.

## Acceptance (after the second pass)
- `scripts/check`: exit 0; pki 50, core 1613, server 107, tools 174, tui 208.
- `scripts/dev/update-golden`, `scripts/dev/update-snapshots`: unchanged.
- `scripts/e2e`: exit 0.
- `scripts/propose-real`: exit 0, counts only; `git status --short` empty afterwards; nothing under
  `~/budget-data` outside `setup/` changed. Its counts are in my reply to the lead, not in the repo.
- `scripts/check-real`: rerun, since `RealHome` gained a method; prints what it printed before.

## Slowest test classes touched (first pass)
- core: `ProtocolGoldenTest` 1.5 s (1.4 before; one more fixture), `SamplesPatternsTest` 1.5 s (new; 1.0 s of
  it is the file applied to a copy of the ruled samples, which recomputes every transaction under 780
  rules), `RuleScreensTest` 1.3 s (unchanged), `PatternScreensTest` 0.2 s (new), `RuleServiceTest` 0.2 s.
  The slowest of the module are untouched: `RebuildServiceTest` 6.1 s, `SamplesPipelineTest` 2.8 s,
  `ReparseServiceTest` 2.5 s.
- tools: nothing in `scripts/check` changed; `ProposeRealTest` and `RealDataTest` run only from their scripts.

## Decisions
- An ACH row that names no type (`DES: ID:`) is tested by its stem alone.
- The suggestion is made from the text the pattern's conditions test (the stem and the type), which every
  member has, with the pattern's direction and months: taxes (stem's word `IRS` and a tax type) first, then
  pay (a payroll type, credits only, in two or more months: "recurring"), interest (credits only), a transfer.
  Words match as whole words, ignoring case.
- A transfer word beside `FEE` suggests nothing: the samples have a wire transfer fee, which is not a
  transfer. `FEE_WORDS` is in the same class as the other lists.
- Transactions with no text to test are one pattern without conditions (none in the samples). The screen
  lists it as "No text to test"; the file proposes nothing for it.
- A proposed rule names the merchant as the rule form would (`SuggestedMerchant`), or sets the suggested
  category and no name.
- Patterns of two accounts with the same conditions are one proposed rule under a comment line for each.
- A pattern whose conditions a saved rule already has is proposed nothing: the planner pairs rules by their
  conditions, and that rule is in the file to be given its category. So a proposal applied as it is and
  proposed again adds nothing.
- `propose-real` writes beside the exports folder (`$BUDGET_REAL_DATA/../setup`), which is
  `~/budget-data/setup` by default, so a run over another folder never writes into the user's.
- The real run's file is made from a fresh home: default categories, no rules, no budgets. Applied to a
  database that has rules, categories of its own or budgets, it would delete, archive or end them, as any
  whole-list file does; the plan screen says so before anything is applied. For such a database the file to
  use is the one `E` on the patterns screen downloads. The lead may want this said in the file or the brief.
- Creating `setup/` changed the modification time of `~/budget-data` itself; nothing else outside `setup/`
  changed (compared by a listing of times, sizes and modes that was not printed).
- `CLAUDE.md` lists the commands; `scripts/propose-real` is not added there, as that file is the lead's.
- An account's name goes into a comment with its control characters replaced by spaces, so that it cannot
  end the comment's line.

## What the samples show (counts only)
- Uncategorised transactions, patterns, patterns of one transaction: checking 173, 30, 13; the Citi card
  1022, 338, 207; the Robinhood card 1208, 370, 241; the Apple card 360, 80, 44. Checking groups as a person
  would: its largest pattern is 36 credits in 17 months, then four of 17 debits each; its patterns of one are
  one-off ACH rows, a wire, a returned item and a person-to-person payment.
- The samples are scrubbed, so only `TRANSFER` survives of the structural words: 2 checking patterns are
  suggested `Account Transfers`.
- **What splits on the cards** (the brief's note; I did not add a second grouping). On the Citi card 207 of
  338 patterns are of one transaction, and 64 of those begin with the same word as another pattern (12 with
  the same two words). Two shapes. A processor's prefix before `*` heads many patterns that are different
  merchants: rightly apart. One merchant written with and without its town, or in two towns, is two or more
  patterns, because the stem of a card without a clean merchant keeps the place: `NAME` 19, `NAME TOWN ST`
  1, 2 and 1; `PREFIX *NAME` 10 beside `PREFIX *NAME TOWN ST` 2. A person would call those one. The same
  bare `NAME` is where a rule catches more than its pattern (the open question below). The clean-merchant
  cards split less: of their patterns of one, 34 of 241 and 21 of 44 begin with the word of another.

## Open questions of the first pass (answered by the lead; see the second pass)
- **The brief's property does not hold, and cannot with `contains`.** "The rule made from a pattern matches
  exactly the pattern's transactions among the account's uncategorised ones" fails for 1 checking pattern
  (1 extra transaction) and 25 Citi patterns (276 extra); never for the clean-merchant cards, whose condition
  is `merchant equals`. Two shapes: a stem that a longer stem starts with (a pattern `NAME` of 28 also
  catches the 13 of `NAME TOWN`), and a short stem found inside other text (one two-letter stem catches 147).
  Every pattern's rule does catch all of its own transactions, and every uncategorised transaction is in
  exactly one pattern; `SamplesPatternsTest` asserts those and pins the counts above. I did not invent a
  second grouping. Choices I see: leave it (the preview shows what a rule catches, and saving it empties
  the other patterns too); show on the list what the rule would catch beside the pattern's own count; or
  start the stem's condition with `starts_with`, which removes the second shape but not the first.
