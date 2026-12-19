# Budget app: rules for every agent

Personal budgeting app. Java 25 core service, Python terminal client, private PKI. Design in `docs/design/` (start at `README.md`), build plan in `docs/plan/`.

## Privacy rules (never break these)
- Real bank data never enters the repo: not in files, tests, docs, commit messages, handoff notes or your final report. Invented examples only.
- Do not open anything under `$BUDGET_REAL_DATA` or `~/budget-data` unless your brief is marked `real-data`. When it is, use tools that print counts and shapes; do not print row text.
- Certificates and keys never enter the repo. Tests generate their own in temporary folders.
- Never push, and never add or change a git remote. The user decides what is published and when.

## Commands
- `scripts/check`: all committed tests, quiet on success. Must pass before a work package is done.
- `scripts/check <module>`: one of `pki`, `core`, `server`, `tools`, `tui`, `web`.
- `scripts/e2e`: the end-to-end test. `scripts/e2e-dist`: the test of the distribution and its install scripts. Neither is run by `scripts/check`.
- `scripts/check-real`: local real-data suite. `real-data` briefs only.
- Scripts set `JAVA_HOME` themselves. Do not rely on the shell's.

## Conventions
- Follow the design. If it is wrong or silent, do not improvise on anything that affects transaction keys, the schema, the protocol or security: write the question in your handoff note and stop that part.
- History is linear: never a merge commit. A branch is rebased onto `main` and its commits appended there, fast-forward only (user, 2026-12-18).
- No new dependencies without the lead's approval.
- Java: records and sealed types for data, constructor injection, no static mutable state, no reflection frameworks, `java.time.Clock` injected wherever time is read. Money is `long` cents. Only `budget.core.store` imports `java.sql`. Package dependency rule: `docs/design/09-build-deploy.md` §2.
- JavaScript (`web/`, the client for Safari): modules as Safari runs them, no dependency and no build step; every text from the core is set as text, never as markup. Tested under the system's `jsc` by `scripts/check web`.
- Python: standard library only, requires 3.15 (the `python3` that pyenv provides; never `/usr/bin/python3`). Write current Python: type hints, `match`, dataclasses, and newer features where they make the code clearer.
- Tests come with the code. Real SQLite in a temporary folder rather than mocks. No network beyond loopback, no dependence on time zone or locale.
- Tests are code: keep them DRY and fast. Before writing a fixture or helper, look for one in the module's test support and use or extend it; never copy one into another class. Build an expensive fixture (an imported samples home, a server, a generated PKI) once and share it, or copy its folder for a test that writes. Report the slowest test classes in your handoff note.
- Keep comments to what the code cannot say. Routine log lines carry ids, counts and durations, no descriptions and no amounts; a failure is logged in full, with messages, causes and the data that explains it.

## Agent protocol
1. Read this file, then your brief `docs/plan/briefs/WP-NN.md`, then only the design sections it lists.
2. If `docs/plan/handoff/WP-NN.md` exists, an earlier agent was interrupted. Read it, check out branch `wp/NN-<slug>`, and continue from there.
3. Otherwise create branch `wp/NN-<slug>` from `main`.
4. Work in small steps. After each step: update `docs/plan/handoff/WP-NN.md` (done, next, decisions, open questions), then commit. You may be cut off at any moment; whatever is not committed is lost.
5. Commit messages: `WP-NN: <what>` plus the attribution line you are given. Local commits on your branch only. Do not merge, rebase `main`, or touch other branches.
6. Do not edit `docs/design/` or other briefs. Do not start work outside your brief.
7. Done means every acceptance command in the brief passes. Then reply with at most 200 words: what was built, the acceptance commands and their one-line results, anything you could not do, and design questions.
