# WP-21K handoff

Branch `wp/21k-failures-in-full`. Complete, with the lead's second pass.

## Done
- **1. An unexpected failure is logged whole.** `budget.core.model.Trace` and `TraceTest` are gone. The
  throwable goes to the logger as the throwable in `JsonRpcDispatcher` (`<method> failed`), `RebuildService`
  (`rebuild stopped at change <id> (<kind>)`, or `rebuild stopped`), `BackupService` (the export that is not
  written), `RpcServer` (`rpc method=<name> failed`) and `BackupScheduler` (both lines). A rebuild that a
  refusal stops logs the refusal's kind and its own words in the line. `Main.failed` prints a refused start
  as its sentence, followed by the stack trace of its cause when it has one, and an unexpected failure as its
  whole stack trace.
  Tests: `JsonRpcDispatcherTest`, `RebuildServiceTest`, `BackupServiceTest`, `RpcServerTest`,
  `BackupSchedulerTest`, `MainTest`. Test support: `budget.core.LogCapture.thrown()`.

- **2. A stopped operation says why in full**, at WARNING. The lines are listed below. The sentences the
  user is shown are unchanged, except the start refusal for a home that cannot be closed to other accounts,
  which now names what could not be changed.
  Tests: `IngestServiceTest` (a failed check; each refusal), `ReparseServiceTest` (the three stops),
  `RebuildServiceTest` (a refusal with a cause, a refusal in words), `ConfigApplyServiceTest` (not kept; not
  applied), `BackupServiceTest` (a snapshot that fails, an export that is not written, a newest snapshot that
  cannot be read), `BackupSchedulerTest`, `CoreTest`. The tests that pin routine lines are as they were
  (`CoreTest.logsOfAnUploadCarryNoNameDescriptionAmountOrFileContent`, the INFO lines of `BackupServiceTest`,
  `ConfigApplyServiceTest`, `CoreBackupTest`).

- **Second pass (lead's review).** A reparse that is applied logs a file it leaves failed, when the status or
  the checks differ from what is stored, in the words an import uses: `budget.core.app.FailedChecks.warning`
  is the one formatter, used by `IngestService` and `ReparseService`. A preview logs nothing, and a file that
  fails as it did before logs nothing (`ReparseServiceTest.aFileThatFailsWithNoRecords...`; test support
  `FixedCiti.failing(holds, lineNo)`). The refused apply reads `not applied, problems <n>:`.
  `LogCapture.routine()` gives the lines that are not warnings, and `BackupServiceTest` uses it.

## Every failure line in `core` and `server`, and what it carries
"+ thrown" means the throwable is given to the logger: message, causes, suppressed and frames are written.

- `JsonRpcDispatcher`: `<method> failed` + thrown, for whatever it answers "Internal error".
- `RpcServer`: `rpc method=<method> failed` + thrown, when the exchange itself fails.
- `IngestService`:
  - `file <id> failed its checks, format <id>, account <id>:` then, for each check that did not pass, a line
    `<check id> (<severity>[, line <n>]): <message>` and, when the check names a line, that line of the file
    as the file has it under it (06 §5: "the offending value included"; the check messages themselves name no
    value and are shown to the user, so they are not changed).
  - `import of <offered name> refused, sha256 <first 16>, format <id or none>, account <id or null>: <the
    refusal's words>`: an account that does not exist, is not active or reads another format.
  - `file <id> not given account <id>: <the refusal's words>`.
  - `<n> formats claim one file, which is read as none: <format ids>`.
  - Its "cannot happen" check is answered "Internal error" and logged by the dispatcher; the exception now
    says the account, the file, and the ledger change that was expected and the one that was made.
- `ReparseService`, a reparse that is applied: `file <id> failed its checks, format <id>, account <id>:` and
  the lines under it, exactly as `IngestService` writes them, for a file it leaves failed with a status or
  checks that differ from what is stored.
- `ReparseService` (a reparse or its preview that stops):
  - `file <id> could not be read from <archive path>` + thrown.
  - `file <id> at <archive path> is not the file that was imported, which had <n> bytes and sha256 <hash>`.
  - `file <id> had <n> records and reads as none, format <id>, parser version <n>`.
  - Its two "cannot happen" checks say what was expected and what was done, as the import's does.
- `RebuildService`:
  - `rebuild stopped at change <id> (<kind>)` + thrown, for anything that is not a refusal and for a refusal
    that has a cause (an archived or applied file that cannot be read: `Unreplayable` now carries the
    `IOException`).
  - `rebuild stopped at change <id> (<kind>): <class>: <the refusal's words>` for a `DomainException` or
    `Unreplayable` without a cause.
  - `rebuild stopped` in the same two forms, for what stops it outside the replay.
  - `rebuild stopped: the database changed while its snapshot was being taken: the snapshot has <tally>, the
    database <tally>` (it logged nothing; no test reaches it, as none did before).
- `ConfigApplyService`:
  - `file <first 16 of sha256> not kept and not applied` + thrown.
  - `file <first 16> not applied, problems <n>:` then a line `<path>: <message>` for each
    problem (it logged nothing; the user is shown the first). Logged by `apply` and by the apply of a rebuild,
    not by `plan`, whose refusal is the answer to a form.
- `BackupService`:
  - `snapshot failed, reason <reason>, in <folder>` + thrown. The status and `BackupFailed` keep the short
    words of `why`.
  - `export <name> not written, and no old snapshot deleted` + thrown.
  - `old snapshots could not be deleted` + thrown.
  - `cannot tell whether the database has changed since the newest snapshot in <folder>, so it counts as
    changed` + thrown, and `snapshot <name> cannot be read, so it counts as holding nothing` + thrown. Both
    were silent: WP-21D left it to the snapshot that is then taken, which succeeds and says nothing.
- `OwnerOnly`: `directory fsync not supported for <folder>` + thrown, at DEBUG.
- `BackupScheduler`: `the nightly backup failed` + thrown; `cannot tell whether a night was missed` + thrown.
- `Core`: `the server certificate ends <time>, <n> days from now: ...` and `a snapshot is still being taken
  after <n> seconds` are warnings with nothing thrown. A refused start is a `StartupException` with its
  cause; the one for a home that cannot be closed to other accounts now holds the `IOException`'s own text
  (the file or folder) where it held the class name.
- `Main`: a refused start as `budget-core: <sentence>` and the stack trace of its cause if it has one; an
  unexpected failure as `budget-core: ` and its whole stack trace.

Not logged, as before: a refusal of a user's edit (a `DomainException` answered with its message, a form
error), a withdrawal that is refused, a plan that is refused, a request that cannot be parsed.

## Next
Nothing.

## Decisions
- **The dispatcher logs the method name the request gave.** WP-21D logged `?` for a name that is not
  registered, to keep a client's text out of the log. An unexpected failure can only come from a registered
  method (an unknown one is answered "Method not found" before anything is called), and the rule it served
  is gone.
- **A refusal that stops a rebuild is logged without a stack trace** (`<where>: <class>: <its words>`): no
  code failed. One that has a cause is logged as the throwable, like anything else.

- **Which refusals are stopped operations.** The brief names the import, the reparse, the rebuild, the apply,
  the snapshot and the start. So `ImportRefused` from `ingest` and `assign` is logged, and `ConfigRefused` from
  `apply` and from the apply of a rebuild; `withdraw`'s refusal and `plan`'s are not (an edit and a form).
- **The offending value of a failed check** is the line of the file the check names, read from the bytes as
  UTF-8 and split at line feeds, as the CSV reader counts lines. A check about the whole file has none.
- **Lines with something thrown are built by concatenation**, because `System.Logger` takes either
  parameters or a throwable; the others keep `{0}` parameters, with numbers given as text.
- `budget.core.LogCapture.thrown()` gives the throwables in order; `lines()` stays the messages alone, so
  the tests that compare whole lists of routine lines are unchanged. The server's `LogCapture` already
  appended the throwable's text to the line.

- **A rebuild logs again what it makes again.** An import that failed its checks the first time fails them
  again in the replay and is logged again, by the same code.

- **The check messages stay as they are (lead, second pass).** They are stored in the import report and
  shown to the user and name no value; the log carries the line of the file under the check.
- **A reparse that leaves a file failing its checks logs them (lead, second pass)**, as above. For that the
  reading of a file keeps its bytes until the plan is settled, so the bytes of every file are in memory
  during a reparse, beside the parse of every file, which already was.

## Open questions
None.

## Test time
The classes this package touched, from `scripts/check` on the last code commit. Before: `WP-21E.md` (core)
and `WP-21D.md` (server).

| Class | Before | After |
| --- | --- | --- |
| `app.RebuildServiceTest` | 5.14 | 5.18 |
| `app.ReparseServiceTest` | 2.36 | 2.42 |
| `app.BackupServiceTest` | 1.13 | 1.09 |
| `app.ConfigApplyServiceTest` | not recorded | 0.74 |
| `app.IngestServiceTest` | not recorded | 0.39 |
| `rpc.JsonRpcDispatcherTest` | not recorded | 0.02 |
| server `CoreTest` | 1.2 | 1.17 |
| server `BackupSchedulerTest` | 0.7 | 0.64 |
| server `RpcServerTest` | 0.5 | 0.50 |
| server `MainTest` | not recorded | 0.00 |

Core has 1512 tests (1514 less the two of `TraceTest`), server 107 (one more, in `MainTest`).

## Acceptance
Run on the code of the second pass before its commit, and again after it; the results are the same as for
the first pass. `ReparseServiceTest` takes 2.47 s with the second pass.
1. `scripts/check`: exit 0; pki 50, core 1512, server 107, tools 174, tui 205 tests, ok.
2. `scripts/dev/update-golden`: "golden files unchanged". `scripts/dev/update-snapshots`: "snapshots unchanged".
3. `scripts/e2e`: exit 0, 9 steps ok.
4. `git status --short` is empty.
