# WP-21L: A failed check shows the lines of the file

Branch: `wp/21l-check-lines`.

## Goal

The user, 2026-12-08, on a failed check that names a line but not what is on it: "Yes don't make it difficult, and include a few context lines around, include line numbers prefixing each line, and an indication of which line is the alleged problem line."

Today the import report in the client says `citi.date (line 214): date is not a valid MM/DD/YYYY` and the user has to open the log or the file to see the line. After this package the report shows the line with the lines around it, and the log shows the same excerpt.

## Read

- `CLAUDE.md`
- `docs/design/06-security.md` §5 (failures are logged in full), `docs/design/05-protocol.md` §5.2 (`text` and `detail` blocks), `docs/design/02-ingest-ledger.md` §2 (the import report, the archive)
- Code: `budget.core.app.FailedChecks` (the log's form, WP-21K), `IngestService`, `ReparseService`, `ImportService` or whatever answers `screen.import`, `budget.core.view.screens.ImportScreen`, `ArchiveStore.intact`, `budget.core.ingest.Check`; the client's drawing of `text` blocks
- `docs/plan/handoff/WP-21K.md`, `WP-21E.md`

## Deliver

### 1. The excerpt
- One pure function: the bytes of a file and a line number give the excerpt: the line, the three lines before it and the three after it (fewer at either end of the file), each prefixed by its line number right-aligned to the widest, the named line marked. Lines are the file's own, whole, split as the CSV reader counts them.
  ```
    212  Cleared,03/01/2024,CAFE,4.00,
    213  Cleared,03/02/2024,TEA,1.00,
  > 214  Cleared,13/45/2024,SCONE,1.00,
    215  Cleared,03/03/2024,BOOKS,30.00,
  ```
- A check about the whole file has no excerpt. A line number past the end of the file gives a line saying so, not a failure.

### 2. The import report (`screen.import`)
- Under each check that did not pass and names a line: its excerpt, read from the archived file when the screen is made (nothing new is stored, so every earlier import shows it too). An archived file that cannot be read or is no longer the file imported: one line saying which, in place of the excerpt, and a full WARNING in the log.
- The excerpt is not cut by the core. Say in the handoff note how the client draws a line wider than the terminal (it must stay readable: the number and the marker first).
- The same in the report an upload answers, and in the client's `budget import` text output.

### 3. The log
- `FailedChecks.warning` writes the same excerpt under each check, from the same function, in place of the single line it writes now.

## Tests

- The function: the middle of a file, its first and last line, a file of one line, a line past the end, a line number that changes width inside the excerpt (9 to 10, 99 to 100), a file without a final newline, CRLF line ends.
- The screen on a failed sample-like import (invented rows): golden cases at the three sizes and snapshots; an archive file gone.
- The log line of an import and of a reparse, exact.
- Existing support used; nothing copied.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.

## Out of scope

Changing a check's message or what a check tests. Storing the excerpt.

## Notes

- Invented rows only in tests and goldens.
- No size targets. No new dependencies. Report the slowest test classes you touched.
