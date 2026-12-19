# WP-21L handoff

Branch `wp/21l-check-lines`. Complete, with the lead's second pass.

## Done
- **1. The excerpt.** `budget.core.ingest.Excerpt.of(bytes, lineNo)`, pure: the named line with three lines
  on either side (`Lines`, each line with its label `> 214` or `  213` and its text), or `PastEnd` for a line
  the file does not have. `text()` is the form of the brief, a line each. Tests: `ExcerptTest`.
- **3. The log.** `FailedChecks.warning` writes `Excerpt.text()` under each failed check that names a line,
  eight spaces in, in place of the one line. Tests: the exact line of an import
  (`IngestServiceTest.aFailedErrorCheck...`) and of a reparse (`ReparseServiceTest.aFileThatFails...`).
- **2. The import report.** `BrowseService.file` gives `FileDetail.lines`, a `CheckLines`: every failed check
  that names a line with its `Excerpt`, read from the archived file then, or `Archived.Lost` (`UNREADABLE`,
  `CHANGED`). `ImportScreen` puts a block for each such check after the file's details and before the
  `Checks` heading. The report an upload answers is the same screen, and `budget import` prints it.
  - `Archived.read` is the one place the archive is read back with the two WARNING lines of WP-21K (`file <id>
    could not be read from <path>` + thrown; `file <id> at <path> is not the file that was imported, which had
    <n> bytes and sha256 <hash>`). `ReparseService` uses it too, with its own refusals; its tests are unchanged.
  - Tests: `ScreensTest` (the lines and the upload's answer; an archive that is gone and one that is changed,
    with the log lines exact, and a file whose checks name no line is not read; a line past the end), golden
    cases `screen.import.lines.{compact,regular,wide}` and `screen.import.lines-lost` on a new fixture
    `ScreensFixture.mistyped` (two invented Citi files), appended at the end of `ScreenCases.cases`. The goldens
    `screen.import.failed` and `import.upload.duplicate` gained the two lines of their file. Snapshots of the
    new goldens, and `screen.import.lines.compact.scrolled` (50 columns, a page down), the one size where the
    excerpt does not fit the first screen; `test_main` for the text of `budget import`.
  - Test support extended: `ScreensFixture.mistyped`, `archived(fileId)`, `started` no longer private;
    `Shown.Screen.group(title)`.
- **Second pass (lead's review).**
  - The blocks of the lines, the line for a lost archive and the past-the-end text are above the list of
    checks. A group is headed as the log heads the check, `<id> (<severity>, line <n>): <message>`, from
    `Check.heading()`, which `FailedChecks` now uses too (`CheckTest`). At 80 and 140 columns a failed report
    opens with the whole excerpt in view.
  - `layout.wrap` keeps the spaces inside a line as the text has them; those at a break and around the whole
    text are dropped (`WrapTest`). Line 11 of `MISTYPED` has a run of three spaces, in the goldens and the
    snapshots. Checked by drawing every snapshot with the old `wrap` and the new: they differ only in that
    line, so no earlier snapshot changed.
  - The byte order mark in `Excerpt.java` and `ExcerptTest.java` is written as its escape.
  - Not asked for, and needed by the first point: the client now wraps a `detail` group's title
    (`views.detail_lines`), which it used to cut with an ellipsis. At 50 columns the heading lost the end of
    the check's message. No earlier snapshot has a title that long, so none changed (`test_views`).

## Decisions
- **The lines are a `detail` block, not `text`.** One group per check; each
  line an item whose label is the number with its mark (`  213`, `> 214`, padded by `Excerpt`) and whose
  value is the line, `strong` on the named one. Reason: the client's `text` block collapses every run of
  spaces and continues a broken line at the left edge, which loses the alignment and puts the continuation
  where a number is expected. No protocol or client drawing change was needed.
- **How the client draws a line wider than the terminal:** as any `detail` value. The label column (number
  and mark) is first and as wide as the widest label; the line is broken at spaces, or inside a word wider
  than the space, and its later lines are indented under the text, never under the numbers. Nothing is cut.
  `screen.import.lines.compact.txt` and `.regular.txt` show it at 50 and 80 columns.
- `budget import` prints a `detail` item as `label: value`, so the excerpt there reads `  213: <line>` and
  `> 214: <line>` under the title line. The log has the two-space form of the brief.
- A lost archive gives one line for the screen, not one per check: the file is read once, and the reason is
  the same for all of them. `The lines that the checks name cannot be shown: the archived file could not be
  read.` or `... is no longer the file that was imported.`, style `warn`.
- A line past the end (only a format's own miscount can cause it) is a `text` block: the heading, then `Line
  9 is past the end of the file, which has 4 lines.` The log has the same sentence under the check.
- Lines are split at `\n` as `CsvReader` counts them; the `\r` of a CRLF end and a byte order mark are not
  part of a line. A file that ends in a newline has no empty last line. Bytes that are not UTF-8 show as
  U+FFFD.
- The number column is as wide as the largest number shown, not the largest of the file.
- An empty line is its label alone, so no line of the text form ends in blanks.
- Warnings count: a failed check of severity `warn` on an accepted file shows its lines too.
- `FileDetail` is also what the assign and withdraw forms read, so withdrawing an accepted file whose
  warnings name a line reads its archived file once more than it needs.

## Open questions
None. Answered by the lead: the lines go above the checks; the client keeps a line's spaces; `FileDetail`
reading the archive for the forms stays; the lead adds the sentence to 02 §7 and 05 after the merge.

## Slowest test classes (whole suite, after)
- core: `RebuildServiceTest` 6.0 s, `SamplesPipelineTest` 2.8 s, `ReparseServiceTest` 2.5 s,
  `CategoryScreensTest` 1.6 s, `TxnScreensTest` 1.4 s, `CardPaymentScreensTest` 1.4 s, `ProtocolGoldenTest`
  1.4 s. All as before.
- Touched: `ReparseServiceTest` 2.5 s, `ProtocolGoldenTest` 1.4 s (one more small fixture), `ScreensTest` 0.4 s
  (three more tests, each over a new small home), `IngestServiceTest` 0.4 s, `ExcerptTest` and `CheckTest`
  under 0.01 s.
- server: `CoreTest` 1.2 s, `BackupSchedulerTest` 0.7 s, `CoreBackupTest` 0.7 s. Untouched.
