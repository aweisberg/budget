# WP-21K: Failures are logged in full

Branch: `wp/21k-failures-in-full`. Not `real-data`: do not open `~/budget-data` or `~/budget-secrets`.

## Goal

User, 2026-12-08: "Failures 100% should log all the information they can and not be concerned with leaking data." This reverses the lead's decision in WP-21D to log an unexpected failure as class names and stack frames without messages. The logs are in the owner-only home on the user's own Mac; a failure that cannot be debugged from its log is the worse outcome.

The rule now (06 §5): **a routine log line carries ids, counts and durations; a failure is logged with everything that explains it.**

## Read

- `CLAUDE.md` (the logging convention is reworded), `docs/design/06-security.md` §5
- `docs/plan/handoff/WP-21D.md`, the list "Every throwable or exception message that reaches a log line in `core` and `server`"
- `core/src/main/java/budget/core/model/Trace.java` and every use of it; `IngestService`, `ReparseService`, `RebuildService`, `ConfigApplyService`, `BackupService`, `JsonRpcDispatcher`; `server` `RpcServer`, `BackupScheduler`, `Core`, `Main`

## Deliver

1. **An unexpected failure is logged whole**: the throwable goes to the logger as the throwable (`LOG.log(level, message, thrown)`), so its message, its causes with theirs, suppressed exceptions and all frames are written. `Trace` goes, with its test. Where it happened stays in the line (the RPC method, the change id and kind of a rebuild event). `Main` prints the whole stack trace of an unexpected failure at start.
2. **A stopped operation says why in the log, in full**, at WARNING, also when the user is shown a shorter sentence:
   - an import whose file fails its checks or is refused: the file id, the format, and each failed check with its id and its message (the message quotes the cell: that is wanted now);
   - a reparse or a rebuild that stops: the refusal's own words as well as its kind (today only the class name of a `DomainException` or `Unreplayable` is logged), and the whole throwable for anything else;
   - an apply that is not kept or not applied, a snapshot or export that fails, a start that is refused: the whole reason, the throwable included where there is one (`BackupService.why` and `ConfigApplyService.keep` shorten an `IOException` today; log the throwable and keep the short form only for the status and the message shown).
3. **A refusal of a user's edit is not a failure** (a name that is taken, a form error): it is answered and not logged, as now.
4. Routine INFO lines do not change: ids, counts, sizes, durations, no descriptions and no amounts.
5. What the client is shown does not change (an unexpected failure is still answered "Internal error"; the protocol is untouched).
6. Go through every `LOG.log` in `core` and `server` once more and list in the handoff note each failure line and what it now carries.

## Tests

- The tests WP-21D wrote to prove a message is *absent* from a failure line now prove it is *present*: the dispatcher, the rebuild replay, `RpcServer`, `BackupScheduler`. Use `budget.core.LogCapture` (give it the thrown of a record if it lacks that) and the server's `LogCapture`.
- An import that fails a check logs the check's id and message; a routine import still logs no description and no amount (the existing tests for that stay).

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-golden` and `scripts/dev/update-snapshots` report no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.

## Notes

- Comments that explain why a message is kept out of a log (for example in `BackupService.exportedBeside`) go with the code they explained.
- Test support from WP-21E is on `main` (`docs/plan/handoff/WP-21E.md`): use it; do not copy a helper.
- Report the slowest test classes you touched in the handoff note.
- No schema, protocol or key change. No size targets. No new dependencies.
