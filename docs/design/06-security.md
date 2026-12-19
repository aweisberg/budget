# 06 Security

Goal: the core answers only programs you built, only from inside the house, and nothing sensitive is ever committed.

## 1. Certificates

A private certificate authority (CA) that exists only on your machines issues one server certificate and one client certificate per client install. Everything is ECDSA P-256 with SHA-256.

| Certificate | Subject | Lifetime | Use |
| --- | --- | --- | --- |
| CA | `CN=Budget Private CA` | 100 years | Signs the others. Self-signed. |
| Server | `CN=budget-core`, SAN = every name in `pki.yaml` (the always-on Mac's `.local` name, the development Mac's, `localhost`) and any fixed IPs | 825 days | TLS server authentication only |
| Client | `CN=<client name>`, for example `tui-laptop`, `web-phone` | 100 years, and no later than the CA's end | TLS client authentication only |

- **Lifetimes (user, 2026-12-14: "can we go with a longer expiration? Like basically forever?").** The CA and the clients' certificates last 100 years (WP-50; 20 and 10 before): nothing limits them, and a device then never needs a new one. The server's cannot follow: Apple's rule is "TLS server certificates must have a validity period of 825 days or fewer" for every one issued after 1 July 2019, it names no exception for an authority the user added, and it is Safari's rule on the phone and the Mac alike (support.apple.com/103769; the later 398-day rule is only for the authorities Apple ships). Whether Safari takes a client certificate and an authority that end in 2126 is not documented and is seen at gate G4.
- Server lifetime is 825 days because Apple platforms refuse longer-lived TLS server certificates. From 60 days before its end the dashboard of both clients begins with a line that says how many days are left, the day it ends on and where the guide says what to run, and the core's log says so at each start (WP-51). The days are calendar days by the core's clock, counted when the screen is asked for. The core's view learns of the end through a small value the server hands it (`Ending`); `budget.core` knows nothing of certificates. Renewal reissues the server certificate from the same CA and redeploys the core; clients are untouched because they trust the CA.
- If a device is lost, the remedy is a new CA and a rebuild of the core and the remaining clients. With one user and a handful of clients this is simpler and safer than a revocation list.

### The PKI folder

```
$BUDGET_PKI_DIR/                 default ~/budget-secrets/pki, mode 0700, never inside a git repo
  pki.yaml                       inputs: server names and IPs, port, client names
  ca.p12        ca.pem
  server.p12    server.pem
  clients/<name>.p12   <name>.pem   <name>.key.pem
```
- `.p12` files use the fixed password `budget`. It protects nothing and is not meant to: file permissions do that, and encryption at rest is out of scope. It exists because iOS will not import a PKCS#12 file with an empty password.
- The `pki` tool (Java, BouncyCastle) creates and renews these: `pki init`, `pki issue-server`, `pki issue-client <name>`, `pki show`. It refuses to write inside a git working tree.

### Baking

| Build output | Gets | From |
| --- | --- | --- |
| Core distribution | `ca.pem`, `server.p12` as resources in the jar | `scripts/build-dist` appends them to the copy of the server jar in the new distribution folder; they are never a file anywhere else (WP-22) |
| TUI install | `ca.pem`, the client certificate and key, `client.json` with the core's URL | `scripts/install-tui <client name>` copies them into the install folder, mode 0600 |

Certificates reach build outputs and never source folders. The code loads them through one interface, `PkiSource`, with two implementations: baked resources, and a directory (used by tests and by a development run).

## 2. TLS

- TLS 1.3 only. The server requires a client certificate (`needClientAuth`) and trusts only the CA. The handshake fails for anyone without a certificate issued by it.
- Clients trust only the bundled CA, not the system trust store, and verify the server name.
- Implemented with the JDK's `HttpsServer` and an `SSLContext` built in memory. Each request's client `CN` is logged.

## 3. Staying inside the house

1. **IPv4 only.** The launcher sets `java.net.preferIPv4Stack=true` and binds `0.0.0.0`. Home IPv4 addresses are not routable from the internet, which IPv6 addresses can be.
2. **Address filter.** Before handling a request the core checks the peer address against `allowed_networks` in `core.yaml`, default loopback and the RFC 1918 ranges. Anything else gets 403 and a log line.
3. **Mutual TLS** as above.
4. **You** do not forward a port to this Mac, and the operations guide says so. The core never asks the router to open one (no UPnP).

Reaching the core from outside the house, for example over a VPN, is deliberately not supported.

## 4. Keeping secrets and real data out of the repo

Automated, in the committed test suite (module `tools`):
- **No certificates or keys.** Fails if any file that git tracks or would track has an extension in `pem p12 pfx jks keystore key crt cer der`, or contains `-----BEGIN` followed by `CERTIFICATE`, `PRIVATE KEY`, `EC PRIVATE KEY`, `RSA PRIVATE KEY` or `ENCRYPTED PRIVATE KEY`, unless its path is listed in `tools/allowed-test-pki.txt`. That list starts empty, because tests generate what they need in temporary folders.
- **No bank exports.** Fails if a `csv`, `ofx`, `qfx` or `qif` file exists outside `samples/` and test-resource folders.
- `.gitignore` blocks the same patterns as a first line of defence.

Local only:
- **Canary check.** A git pre-commit hook, installed by `scripts/dev/install-hooks`, reads `~/budget-secrets/canary.txt` (one string per line: surnames, account numbers, employer, town) and refuses a commit whose staged content contains any of them, without printing the match. The canary file itself is never in the repo.

## 5. Other points

- Routine log lines (`INFO`) carry counts, IDs and durations, never descriptions or amounts.
- **A failure is logged in full (user, 2026-12-08: "Failures 100% should log all the information they can and not be concerned with leaking data.").** An unexpected exception is logged as the throwable, with its message, causes and frames; a stopped import, reparse, apply, snapshot or start logs everything that explains it, the failed check's message and the offending value included. The logs are in the owner-only home. This replaces the lead's rule of WP-21D that a failure line carried class names and frames without messages. What a client is shown is unchanged: an unexpected failure is answered "Internal error".
- The core runs as your user, not root.
- **The server's key is in three places and no more (WP-22):** the PKI folder, the installed program folder (mode 0700, the jar that holds the key 0600), and, until the next upgrade, the program folder kept beside it as `.previous`. The distribution `scripts/build-dist` makes is 0700 and `scripts/install-core` removes it once it is installed, so no key stays in the working tree.
- Request bodies are capped at 32 MB; the server has connection and read timeouts.
- Dependencies are pinned to exact versions.
- **The home is the owner's alone (decided by the lead after the full review, 2026-12-08; WP-21D).** Everything under `$BUDGET_HOME` holds bank data, so nothing in it is readable by another account on the Mac: the home folder, `archive/` and every folder under it, `backups/`, `applied/` and `logs/` are mode 0700; archived originals and their sidecars are 0400; applied files 0400; the database with its `-wal` and `-shm` files, snapshots and exports are 0600. The core sets these when it creates a file or folder and tightens what it finds looser at start, and it does not depend on the process umask.

## 6. What leaves the machine

Nothing does, with one exception the user asked for: the core asks Claude (03 §7.1) by running the `claude` program on its own Mac. The core's own process still opens no connection to the internet; the program it starts does.

User, 2026-12-10: "the privacy issues are not a big deal if the numbers are rewritten/scrubbed"; earlier, "all description numbers get scrambled so no account or transaction IDs get uploaded to anthropic". User, 2026-12-11: "do provide the AI with dates and amounts since that could contribute to categorization decisions and do as little mangling as possible to the description field. Don't touch names only numbers."

- **One mask, in the core** (`budget.core.classify.Mask`): in a description, a merchant text, a rule's condition value or a rule's merchant name, every run of letters and digits that holds a digit becomes `#` (account, card, reference and transaction ids, phone and store numbers). Nothing else is changed: names stay, the user's own and those of the people they pay among them (decided by the user, above).
- **Sent as written (WP-43):** an answer the user writes to one of Claude's questions, digits included; the answer form says so before it is sent. The question and a text Claude asks to look for are its own words. A transaction that looking finds is masked as every other.
- **A review (WP-44)** is sent the same things masked the same way: every rule, and the newest 3,000 posted transactions of its period. Nothing more of a transaction than an import's job sends, but what decides it.
- **Sent:** dates, amounts, account names, masked texts, the categories and the rules (03 §7.1). Category names go whole, in the list and in a rule: they are the user's own words and the answer has to name one. **Not sent:** transaction keys, account ids, budgets, the plan, notes.
- **Checked twice.** The core refuses to ask, and says where, if a masked text still holds a digit. The real-data suite (`scripts/check-real`) masks every distinct statement text of the real exports and passes only if none still holds one; it prints counts only.
- **Seen before sent** (WP-44): the patterns screen shows exactly what would be sent and sends nothing.
- **The program** is the one `core.yaml` names (09 §4); without that entry nothing is ever asked. It is run with `--model opus --effort high` unless `core.yaml` says otherwise (user, 2026-12-11: "it should use opus on high effort, that should help with faster responses. Also I don't consistently have access to Fable."), so what it costs and how long it takes do not follow the default of the user's own Claude Code. The user may choose another model and effort on the form that starts a job (03 §7.1); only the listed values are ever passed to the program. It runs in an empty temporary folder with no tools, no MCP servers and no session kept (`-p --output-format json --tools "" --strict-mcp-config --no-session-persistence --json-schema … --system-prompt …`), the prompt on standard input, and is stopped when it has run for `timeout_seconds`. What it prints when it fails is logged in full, the prompt with it (CLAUDE.md: a failure is logged with the data that explains it); the log is the owner's alone.
- **No test and no agent runs the real program.** Tests, `scripts/e2e` and `scripts/dev/run-core` without `--claude` use a stand-in or none.
- **Untested until the first install:** whether the program, started by the core under launchd, finds the sign-in of the account. The first job there is the test; a failure is on the screen and in the log.
