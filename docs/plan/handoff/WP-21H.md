# WP-21H handoff: RPC and view clean-up

Branch `wp/21h-rpc-view-cleanup`, from `main` at 1abe717. After every item `scripts/check core` passes, and
with it `ProtocolGoldenTest`, which compares every golden file byte for byte. Two things answer differently,
both outside what the app itself sends or shows today: the message of a refused `nav` (item 1), and an
excerpt's line numbers under a locale with its own digits (left by WP-21G).

Core test time, mean of three runs of `scripts/check core`: 31.4 s and 1,908 tests before, on `main`;
31.0 s and 1,915 tests after. The slowest classes are the same and take what they took:
`SamplesPipelineTest` 3.1 s before and 2.9 after, `ReparseServiceTest` 2.3, `ProtocolGoldenTest` 2.2,
`PagingTest` 1.9, `PeriodScreensTest` 1.7, `TxnScreensTest` 1.6, `RuleScreensTest` 1.4, `SamplesConfigTest`
1.3. The seven new tests: three golden cases and two relations in `ProtocolGoldenTest`, `LabelsTest`, and
one in `ExcerptTest`.

## Done

### 1. `nav` is read once (R2, VW4)

- `view.CallNav`, an enum of the one thing a call may say about nav, `replace`. The params records of
  `UiMethods` (`HomeParams`, `TxnsParams`), `BudgetMethods` (`BudgetParams`, `SpendingParams`, `RangeParams`)
  and `RuleMethods` (`DraftParams`) have a `CallNav nav` and no check of their own: Jackson binds it and
  refuses anything else.
- One way to answer a screen by it: `UiResult.shown(CallNav, Screen)`. `BudgetMethods.screen(nav, screen)` and
  the five `"replace".equals(nav)` are gone, and so is `UiResult.shown(boolean, Screen)`.
- One way for a screen to write a call that replaces: `Call.replacing(method, params)`, over
  `CallNav.said(params, nav)`, which also passes on what a call said (the rule form's submit, the search
  form's `screen`). The six places that put `"nav": "replace"` into a map by hand use it: `HomeScreen`,
  `BudgetScreen`, `SpendingScreen` (two), `TransactionsScreen`, `RulePreviewScreen`.
- **One difference, in a call the core never writes:** a `nav` that is not `replace` is still refused with
  -32602, and its message is now `Invalid params: nav` (or `: screen.nav`) where it was `Invalid params`,
  since the binding names the param as it does for every other typed one. Like every enum of the protocol it
  is read in any case, so `"REPLACE"` binds where the hand-written check refused it. No golden file has
  either.

### 2. A category that is not there (R2)

- The sentence is `classify.Category.noSuch(id)`, the one place every package that says it can reach.
- `store.Categories.required(sql, id)` is public and throws it; `Budgets` and `DecisionService` call that and
  their own copies are gone. `CategoryService.required(id)` is the same for `rpc`: `CategoryMethods`,
  `BudgetMethods` and `UiMethods` call it and no longer import the sentence.
- `RuleService` keeps `InvalidRule`, with `Category.noSuch` as its message.
- Deleted: `CategoryService.byId`, which only tests still reached; seven test lines that ended in
  `.byId(id).orElseThrow()` call `required(id)`, with the assertions they had.
- Not the same sentence and left alone: `SuggestService` refuses a category by its name, in a longer line.

### 3. The file status is its type (R3, VW5, AP3)

- `view` and `rpc` may not import `store` (09 §2), so the three enums moved to `budget.core.model`, which is
  where the design puts enums: `FileStatus`, `TxnOp` and `ChangeKind`. The first two moved as they were.
  `ChangeKind` named the `ChangeDetail` record of each kind, which is the store's; that table is now a switch
  without a default in `ChangeDetail` (`of(kind)`), read both ways as before. Every other change in `store`
  and in the tests is an import.
- `BrowseService.FileSummary`, `FileStateChange` and `Version` carry the enums; its three `word(...)` are gone.
- `Labels.fileStatus(FileStatus)`, `change(ChangeKind)` and `op(TxnOp)` switch over the enums with no default.
  `ImportScreen`, `TransactionScreen`, `ImportForms` and `UiMethods` compare constants.
- `Labels.change` had a label for four kinds and showed the database's word for the rest. The four are the
  kinds that give a file a state or a transaction a version; the other seven keep their word, in one case
  that names them, so that an older log's `rebuild` reads as it did. See the question below.
- New test: `LabelsTest`, every status, change kind and op has a label that is not empty and is its own. A
  constant with no case no longer compiles, so the test is for what the compiler lets through.

### 4. A refusal names its field (R4): left, as the brief says to

`BudgetService` refuses nothing itself. What `BudgetMethods.set` and `setTotal` catch is thrown below it: by
`store.Budgets.budgetable` (no such category, not an expense category, archived), by `budget.Until.total`
(no total to go back to) and by `store.PlanTotals.remove` (no total starts in the month). So a refusal that
says which input it is about needs those three to say it, in `store` and `budget`: a `DomainException` with
the input it is about (category, month, last month), thrown there and read in `BudgetMethods`, which would
keep only the choice of where a refused category shows when the form has no category field. Tagging it in
`BudgetService` instead would move the guess one class down, not remove it. That is more than
`BudgetService` and `BudgetMethods`, so the three catches and their comments stay as they are.

### 5. One and many (VW2)

- `Formatters.oneOrMany(n, one, many)` is the one place that asks whether there is one of something.
  `Formatters.counted(n, one, many)` is the number with its noun over it, and `Formatters.transactions(n)`
  the commonest of those.
- Gone: `BudgetScreen.transactions`, the two private `files(n)` (one is left, `ImportsScreen.files`, which
  `ImportForms` and `AccountsScreen` use), and every inline `n == 1 ? … : …` that chose a noun or a verb:
  in `ConfigForms`, `ImportForms`, `AccountsScreen`, `BudgetScreen`, `CategoriesScreen`, `ConfigPlanScreen`,
  `ImportsScreen`, `PatternsScreen`, `RulePreviewScreen`, `RulesScreen`, `SpreadScreen`, `TransactionScreen`,
  `TransactionsScreen` and `WhatIf`.
- `RuleWords.transactions`, which said `No transactions` of none, is `RuleWords.transactionsOrNone` and is
  called only where there may be none (`RuleScreen`, `RuleForms.changed`); the callers that had already
  dealt with none call `Formatters.transactions`.
- Left as they are, because they choose between two forms rather than between one and many: a transaction
  of one copy against one of several in `TxnForms.hide`, `TxnForms.hidden` and `TransactionScreen`
  (`Hide`/`Hide copies`, `Hidden.`), and `ImportForms.reparse` (`the file reads`/`all N files read`).
- Every text is what it was: the golden files pass unchanged, and the sentences no golden case reaches
  (one file, one decision passed over, one match kept) were compared by reading.

### 6. The rows of an effect (VW3)

`view.screens.EffectRows` has the list (`list(byName, rows, more)`), a row (`row(...)`), the cell of a field
that is and would be, and the count that is muted at none. `ConfigPlanScreen` and `RulePreviewScreen` each
keep only what differs: how the two `Effect` records of `app` name a category. The two records themselves are
`app`'s and were left.

### 7. `Nothing changed.` (VW4)

Declared once, as `Message.UNCHANGED`, since it is what a message says. The five constants of `BudgetForms`,
`CategoryForms`, `ConfigForms`, `RuleForms` and `TxnForms` are gone, and the two sentences of `ImportForms`
that end with it use it.

### 8. Every method has a golden case, and every key one meaning (RT6, VW6)

- `MethodRegistry.names()`, and `ProtocolGoldenTest.everyRegisteredMethodHasAGoldenCase`. It found the same
  three as the review and no newer method: `config.export`, `rule.toggle`, `txn.merchant`.
- Three new cases, six new files under `protocol/golden`: `config.export` (the export of the small home),
  `refused.toggle-no-rule` (a rule that is not there), `txn.merchant.unchanged` (the name it has). None
  writes anything. They are the last cases of `ScreenCases.cases`, because a case's request id is its place
  in that list: one added anywhere else renumbers every request file after it.
- `ProtocolGoldenTest.aKeyHasOneMeaningOnEveryScreenButForThoseListed`, over every golden screen of the
  app. The exceptions are data, `KEYS_OF_SEVERAL`. **There are eleven, not the one or two the brief
  expected**: `+ P a c e o s t w x y`. See the question below.
- The table in `Labels`' javadoc is gone. It listed the keys by hand, said that only `y` means two things, and
  knew nothing of `/ C P S W a w x`. The javadoc now points at the test.
- The client's snapshots did not change: none of the three cases answers a screen or a form.

### Left by WP-21G

- `csv.CsvWriter`: the byte order mark that was typed inside a string is `BYTE_ORDER_MARK = "\uFEFF"`. The
  tests of `csv` and `IngestTypesTest` type the mark in their strings too, in eleven lines; the brief names
  the writer, and they were left.

- `ingest.Excerpt`: a line number is `Integer.toString(n)`, padded with spaces. New test in `ExcerptTest`,
  under `ar-SA-u-nu-arab`, which failed before the change with the locale's own digits and puts the default
  locale back.

- `ConfigPlanner` no longer imports `ConfigDocument.RuleEntry`. No file this package touched has another
  unused import. Two files it did not touch have one each, `java.time.LocalDate` in `app.Retention` and in
  `tools.scrub.Census`, and were left.

## Findings that no longer hold, or were not this package's

- VW4 named `TxnFilterForm` among the places that write `"nav": "replace"`. That form is gone; the search
  form that came after it passes on what its screen said, through `CallNav.said`.
- R4's guess read `cents < 0 || fixed != null ? AMOUNT : CATEGORY`. The negative amount is refused by the
  form before the service is asked, so the guess that is left is `fixed != null` (item 4).
- Nothing in the eight items was only about rebuild, splits, the income kind or `config.propose`. The
  `rebuild` kind of change is still read from an older log (item 3, question 1).
- R5 (the constructor of `UiMethods`) is on the review's row for this package and not in the brief. Not done.

## Next

Nothing. Acceptance, run after the last commit that changed code and again after this note:

- `scripts/check`: pki 50, core 1915, server 108, tools 174, tui 285, all ok.
- `scripts/dev/update-golden`: golden files unchanged. Against `main`, six files added under
  `protocol/golden` and none changed.
- `scripts/dev/update-snapshots`: snapshots unchanged, and none added or changed against `main`.
- `scripts/e2e`: 18 steps, ok.
- `git status --short`: empty.

## Open questions

1. `Labels.change` shows `rebuild` in lower case for a version or a file state that an older log's rebuild
   wrote, as it always did. Nothing writes that kind any more. Should it read `Rebuild`, or should the kind
   go once no database that matters holds one? Left as it was: it is a change to what a screen shows.
2. Eleven keys have more than one action id over the golden screens (item 8). Some are one meaning under
   two ids (`x` exclude and include, `o` archive and toggle, `e` edit, set and merchant, `+` new and rule,
   `y` by year and by month). Others are two meanings: `P` patterns and the other side of a payment, `a`
   months ahead and sort by amount, `c` categories and categorize, `s` spending, assign and spread, `t`
   transactions and total, `w` withdraw and what if, `y` again as the yes of the two previews. No screen has
   two actions on one key, which the view refuses. Should any of them change? Not done: it changes what a
   screen shows.
3. The rest of finding R2 is not a numbered item of the brief and was left: `done(said)` is in
   `CategoryMethods`, `RuleMethods` and `TxnMethods` (the review's `UiResult.said(text)`), and
   `text(typed)` in `BudgetMethods`, `CategoryMethods` and, since, `SearchValues`. Each is three lines.
