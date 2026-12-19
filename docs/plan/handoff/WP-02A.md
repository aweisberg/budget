# WP-02A handoff

## Done
- `budget.tools.scrub`: `Scrubber` (public entry: `scrub(files, key)` keyed and leak-checked; `identity(files)`), `Layout` + `Role` (four layouts by exact first line), `Parser` (structure and per-role cell checks), `Cells`, `Runs`, `InputRuns`, `AllowList` + `tools/src/main/resources/scrub/allow-list.txt`, `Mapping` with `KeyedMapping` and `IdentityMapping`, `Recompute`, `LeakCheck`, `RowSelection`, `ExportFile`, `ScrubException`.
- Tests (invented data, inline strings): `IdentityRunTest`, `KeyedRunTest`, `StopConditionTest`, `KeyedMappingTest`, `RowSelectionTest`, `AllowListTest`.
- Acceptance run 2026-12-07: `scripts/check` exits 0 with five summary lines; `scripts/check tools` 116 tests ok (50 new); tree clean.
- Size: about 1,330 lines main, 920 lines tests.

## Next
- Nothing. Ready for review.

## Decisions
- Every run first recomputes each file with the identity mapping over all rows and compares with the input; any difference stops the run at that line and column. Keyed runs do this too.
- Amount and balance cells must read back identically in the format's style (BofA grouped, others plain), else the run stops. So BofA `-0.00` or a zero-debit month printed differently would stop: 02B will see.
- BofA: the whole preamble shape is checked exactly (four summary lines, empty line, header at line 7, beginning-balance row at line 8). The beginning-balance row's date and description date must equal the summary's beginning date. Data rows need an amount and a balance.
- Robinhood: posted rows need amount and balance; a row that is not posted with a balance stops (strict reading of "empty unless Posted"). Points on a zero amount (non-zero points) stop. Empty points stay empty.
- Selection receives the original data rows (BofA: after the beginning-balance row, which is always kept) and must return a subsequence by identity; otherwise the run stops. If the input had no final newline, the output's last record has none either.
- Keyed mapping: key at least 32 bytes. Words alternate consonant/vowel from HMAC draws. Besides the brief's collision rule, generated words also avoid (ignoring case) allow-list words and every layout's header/preamble/enumeration words, so a merchant never turns into `Check` or `Payment`. Amounts are kept one-to-one (always possible: same digit count). Amounts over 18 digits stop.
- Amount leak rule checks the mapped value's whole-dollar digits (the only digit run it prints). Recomputed balances and points are not regenerated; in the rare case one equals an input digit run of 5+ the self check stops the run and a new key is needed.
- Leak-check exemptions compare ignoring case (allow-list, runs of X, the file's own layout words).
- Letter runs are `Character.isLetter`, digit runs `Character.isDigit` (any script); combining marks count as "everything else" and are kept, per the brief's definition.
- `AllowList.standard()` reads the classpath resource; the scrubber itself does no file I/O.
- Allow-list: words of the description shapes in 01 §2–§5 as written in the shapes and in the brief's list, including `payment`, `to` (Zelle), wire words (`TYPE`, `DATE`, `TIME`, `ET`, `RELATED`, `REF`, `BNF`, `Wire`, `Transfer`, `Fee`), the returned-item line, `Thankyou Points Redeemed TY OR`, the Apple payment line and `DAILY CASH ADJUSTMENT`. Left out (strict reading): Apple's mixed-case `Merchant` forms (`Ach Deposit ...`, `Daily Cash Adjustment`), Robinhood's `Payment` merchant and `Gold Annual Subscription`, and Apple `Category` values. These get invented words.
- Messages: file, line, column name, field counts; BofA summary columns are named `Description`, `#2`, `Summary Amt.`.

## Open questions
- Should the allow-list also carry Robinhood's own `Payment` merchant, `GOLD ANNUAL SUBSCRIPTIO`/`Gold Annual Subscription`, Apple's mixed-case payment and cash-adjustment merchants, and Apple `Category` values? They are not personal, but the brief's "description shapes" did not clearly include them.
