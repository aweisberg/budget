# 09 Build and deployment

## 1. Repository layout

```
pom.xml  mvnw  .mvn/          Maven parent and wrapper
pki/                          Java: certificate tool (BouncyCastle). Depends on nothing else here.
core/                         Java: everything except networking. Needs no secrets to build or test.
server/                       Java: HTTPS transport, config, main. Depends on core; on pki in tests only.
tools/                        Java, never shipped: scrubber, census, repo guards, architecture test.
tui/                          Python client and its tests.
protocol/golden/              Request and response pairs shared by Java and Python tests.
samples/                      Scrubbed sample exports.
scripts/                      check, check-real, e2e, scrub-samples, build-dist, install-core, install-tui, dev/
docs/                         design/ and plan/
```

## 2. Packages inside `core` and their dependency rule

```
budget.core.model     Money, TxnKey, enums, small value records
budget.core.csv       CsvReader, CsvWriter
budget.core.ingest    SourceFormat, FormatRegistry, ParsedFile, formats.{bofa,citi,robinhood,apple}
budget.core.ledger    Reconciler
budget.core.classify  Condition, Rule, RuleEngine, MerchantNormalizer
budget.core.budget    BudgetCalculator
budget.core.assist    what is sent to Claude and what comes back: the prompts, the schema, the answer's types
  ---- everything above is pure: values in, values out; no java.sql, no files, no clock ----
budget.core.store     Db, Migrator, repositories, ArchiveStore        the only user of java.sql
budget.core.app       IngestService, LedgerService, Categorizer, BudgetService,
                      ReparseService, BackupService, ConfigExportService,
                      Assistant (asks; ClaudeProgram runs the program), AssistService (the one job)
budget.core.view      Screen, Table, Form, UiResult, Formatters, screens.*, forms.*
budget.core.rpc       JsonRpcDispatcher, MethodRegistry, RpcError
```

A package may import only packages above it in this list, and `view` and `rpc` never import `store`: they go through `app`. The architecture test in `tools` reads the import statements and fails on a violation.

The style is a pure centre with a thin shell: algorithms take values and return values; a service in `app` loads, calls the algorithm, and saves inside one `db.write`.

## 3. Toolchain and dependencies

| Need | Choice | Why |
| --- | --- | --- |
| Language | Java 25 (LTS, installed) | Records, sealed types, pattern matching, virtual threads |
| Build | Maven with the wrapper | Already installed; boring and durable |
| Database | `org.xerial:sqlite-jdbc` | SQLite with native libraries bundled |
| JSON and YAML | Jackson 3 `databind` and `dataformat-yaml` (`tools.jackson.*`) | One library for both |
| HTTPS server | `com.sun.net.httpserver.HttpsServer` in the JDK | No dependency; adequate for one user |
| Certificates | BouncyCastle `bcpkix`, in `pki` only | The JDK has no public API to issue certificates |
| Tests | JUnit 5 | |
| Logging | `System.Logger` with `java.util.logging` | No dependency |
| CSV, migrations, architecture test | Our own, small | Exact control, nothing to go stale |
| Python | Standard library, 3.15+ | Decided by the user 2026-12-07: modern runtimes and language features. Each client Mac needs Python 3.15 (pyenv or Homebrew); the system Python has no TLS 1.3 and is not used |

Versions are the latest stable at build time, pinned exactly in the parent `pom.xml`. A new dependency needs the lead's approval.

Note for whoever bootstraps: this machine's `JAVA_HOME` points at a JDK 17 folder that does not exist, which breaks `mvn`. Scripts set `JAVA_HOME` from `/usr/libexec/java_home -v 25` themselves and do not rely on the shell.

## 4. Configuration: `core.yaml`

```yaml
listen: {host: 0.0.0.0, port: 8443}
allowed_networks: [127.0.0.0/8, 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16]
accounts:
  - {id: bofa-checking,  name: "BofA Checking",       type: checking,    format: bofa-checking-csv}
  - {id: citi-card,      name: "Citi Card",           type: credit_card, format: citi-card-csv}
  - {id: robinhood-card, name: "Robinhood Gold Card", type: credit_card, format: robinhood-card-csv}
  - {id: apple-card,     name: "Apple Card",          type: credit_card, format: apple-card-csv}
backup: {hour: 3, keep_daily: 14, keep_monthly: 24}
assistant: {program: /Users/you/.local/bin/claude, model: opus, effort: high, timeout_seconds: 600, max_transactions: 100}   # optional; these are the values when a key is left out
```
`assistant` (WP-42) names the `claude` program the core runs to ask Claude (03 §7.1, 06 §6). Left out, nothing is ever asked. `scripts/install-core` writes it into a starter `core.yaml` when it finds `claude`, and for a `core.yaml` that is already there prints the line to add; `scripts/dev/run-core --claude` does the same for a development core, and `BUDGET_CLAUDE` names another program, which is how tests give a stand-in.
Account ids match `[a-z0-9-]{1,40}`. Read at startup and validated strictly: an unknown key or a missing required one stops the core with a message naming the line. Account IDs are permanent because they are part of transaction keys; the core refuses to start if an ID that has transactions disappears from the file.

## 5. Build outputs

`scripts/build-dist` (needs `BUDGET_PKI_DIR`):
- `dist/budget-core/`: a `jlink` runtime image, the server jar with the CA and server certificate baked in, `bin/budget-core` and `VERSION` (the version and the commit, or `uncommitted`). Self-contained, so a JDK upgrade or removal on the always-on Mac cannot break it. The runtime holds the modules `jdeps` finds in the jars less `java.desktop`, which only Jackson names and does without; `scripts/e2e-dist` imports samples and draws screens on it.
- It fails with a clear message, and writes nothing, if the PKI folder or a needed file is missing, or the server certificate has fewer than 7 days left. Ordinary builds and `scripts/check` never need the PKI folder.

`scripts/install-core` (run on the always-on Mac):
- Copies `dist/budget-core/` to `~/Library/Application Support/BudgetCore/`.
- Creates `$BUDGET_HOME` with a starter `core.yaml` if absent.
- Writes `~/Library/LaunchAgents/local.budget.core.plist` (`RunAtLoad`, `KeepAlive`, `ExitTimeOut` 40 because the core's grace is 30 seconds, output to `$BUDGET_HOME/logs/core.log`), loads it with `launchctl bootstrap gui/$UID` and waits until the core accepts a TLS connection.
- Refuses a distribution built from uncommitted changes unless told otherwise, and a program folder or home inside a git tree. Removes the distribution once installed.
- Run again to upgrade: it stops the service, swaps the folder, starts it, and keeps the folder it replaced as `BudgetCore.previous` for one upgrade. `scripts/uninstall-core` removes the agent and the program folder and leaves `$BUDGET_HOME` alone.

A LaunchAgent runs while your user is logged in, which fits an always-on Mac with automatic login. If that Mac sits at the login window, the alternative is a LaunchDaemon with a `UserName`; the plist differs by a few lines. That variant is not built (WP-22); `docs/operations.md` says so.

`scripts/install-tui <client name>`: see [07-tui.md](07-tui.md).

`scripts/e2e-dist` tests all of this in temporary folders, with a stand-in for `launchctl` (`$BUDGET_LAUNCHCTL`); the real one is never run by a test. `docs/operations.md` is the user's guide to installing the core and keeping it running.

Development run: `scripts/dev/run-core` starts the core from the build tree with a throwaway home and certificates generated into a temporary folder, and prints the command to start the client against it. With `--pki <folder> --client <name>` it uses a PKI folder of the user's in place, writing nothing there, and with `--lan` as well it listens on `0.0.0.0` and prints the addresses for Safari (WP-46, 10 §2). **The rule for homes:** a development core's home says `127.0.0.1` in its `listen` entry whenever no core runs from it; `--lan` writes `0.0.0.0` for the run and `run-core` writes `127.0.0.1` back when the core stops. A home that says anything else is taken for an installed core's and refused, so a `--lan` run that was killed outright leaves a home the next run refuses, with the entry to write.

## 6. Inside the running core

- `Main` reads `core.yaml`, opens the database (migrating if needed, after a snapshot), syncs accounts, notes on the imports screen if a parser version moved, then starts the HTTPS server on a virtual-thread executor.
- A small scheduler runs the nightly backup.
- Shutdown on `SIGTERM` stops accepting requests, lets running ones finish, and closes the database.
