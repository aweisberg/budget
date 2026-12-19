# Budget

A self-hosted app that imports the CSV files your bank and cards let you download and tells you what you are spending against a budget.

## What it is

It tracks spending. It is not an accounting app: it keeps no double-entry books, tracks no balances, and does not care about income or investments. The one number it is built to get right is what you spent, less refunds, by category and over any period, against what you budgeted.

You download CSV exports from your bank and card websites, import them, and the app does the rest. It reads four formats today: Bank of America checking, Citi card, Robinhood Gold Card and Apple Card. Another bank means writing another parser, which is a contained piece of work (`docs/design/01-data-sources.md`).

## What it looks like

These are the two clients on the example data in `samples/`: scrubbed bank exports whose merchant names are made-up words. The categories, the tidy merchant names and the budgets were invented for the pictures.

**The web client.** The dashboard for a month: what is left, and the budgets with the most overspent first.

![The dashboard in the web client](docs/screenshots/web-dashboard.png)

**The budget for a month.** Each budget with what rolled over, what is available, what was spent and what is left. Discretionary is what the budgets leave of the month's total.

![The budget screen in the web client](docs/screenshots/web-budget.png)

**Transactions.** Every kind is listed and colour-coded, and only spending and refunds reach the total. Card payments and transfers are summed underneath, not counted. Click a column to sort by it.

![The transactions of a month in the web client](docs/screenshots/web-transactions.png)

**Spending by category**, month beside month.

![Spending by category over several months](docs/screenshots/web-spending.png)

**Looking ahead** twelve months: what discretionary would be at most, and what it is likely to be at the usual rate of spending.

![The look-ahead screen](docs/screenshots/web-look-ahead.png)

**Rules** give transactions a category and a clean merchant name. The list says how many transactions each rule decides.

![The rules screen](docs/screenshots/web-rules.png)

**On a phone**, in Safari, with the system's dark appearance.

<img src="docs/screenshots/phone-budget.png" alt="The budget screen on a phone" width="320">

**The terminal client** shows the same screens, because the core draws them for both.

![The budget screen in the terminal client](docs/screenshots/term-budget.png)

![The transactions of a month in the terminal client](docs/screenshots/term-transactions.png)

## Features

### Importing
- **Several files in one go.** Import a month from every account at once; from the outside it is one batch of transactions.
- **Overlapping exports just work.** Download the same dates twice, or a longer range later, and nothing is counted twice. Pending charges are replaced when they post, and genuinely identical charges on one day stay separate.
- **Every file is checked before anything is stored.** A file that fails a check imports nothing, and the report shows the offending line with the lines around it.
- **Nothing is ever lost.** The ledger is a log: every version of every transaction is kept, every import is recorded, and the original file is archived untouched. The database is snapshotted nightly when it has changed, and before every change to its schema.

### Getting the spending number right
- **Money moving around is not spending.** Card payments, transfers to savings or a brokerage, and money coming in are shown and colour-coded by kind, and left out of the totals.
- **Card payments are matched to the bank side** that paid them, up to three months apart, and counted once. Totals are right whether you look at all accounts, the checking account alone or one card.
- **Refunds offset spending** without any matching: a credit on a card that is not a payment counts against what you spent.
- **Exclude a transaction with a reason** (reimbursed, for example). It stays in the list, struck through, and leaves every total.

### Categories and rules
- **Rules** give transactions a category and a clean merchant name, by matching the statement text (contains, starts with, ends with, or a regular expression). The first matching rule wins, and a category you set by hand wins over every rule.
- **A preview before every change.** Saving a rule, or applying a settings file, first shows exactly which transactions would change.
- **A patterns screen** groups what is still uncategorised by merchant, largest first, and turns a group into a rule in one step.
- **The raw statement text** is always one key away, and search looks at both the cleaned name and the raw text.

### Budgets
- **A monthly total and a budget per category.** Each month inherits the one before; a change applies from a month onward or to a range of months.
- **What is left rolls over, your way.** Each budget either keeps what it did not spend, gives it back every month, or gives it back at the end of the year.
- **Discretionary is what the budgets leave of the total**, and it rolls over, so you can see what you can actually say yes to.
- **Looking ahead** twelve months: what discretionary will be if you spend nothing more, and if you keep spending at your usual rate.
- **Spread a large purchase** over months, so the budget carries it as a monthly cost.
- **What if:** mark transactions you could have skipped and see what the month would have looked like without them. Nothing real changes.

### Looking at it
- **Any period on every view:** a month, 3 months, 6 months, a year, year to date, or any two dates.
- **Spending by category**, month beside month or year beside year.
- **Search** by text, account, category, kind, amount and period; sort by any column; lists page through everything, with no limits.
- **Totals stay in view** while a long list scrolls.
- **Every button and figure explains itself:** a sentence on hover in the page, and in the help of both clients.

### Claude, optionally
If the `claude` command-line program is installed on the machine that runs the core, the core can ask it for help:
- **After an import** it sends what is uncategorised, with your categories and rules, and comes back with suggested rules and questions. You answer the questions, accept or decline each suggestion, and nothing changes until you apply.
- **A review of all your rules** on demand, suggesting which to merge, correct or remove.
- **You can see exactly what would be sent** before anything is. Statement text goes with its runs of digits masked; dates and amounts go as they are.

Without `claude` installed, none of this is offered and everything else works.

## How it is deployed

There are three parts:

- **The core** is a Java service that owns everything: the SQLite database, the archived files, the imports, the rules, the budget arithmetic and every screen. It runs as a login item on an always-on Mac.
- **A web client**, served by the core itself. Open the core's address in Safari on a Mac or an iPhone. Safari is the only browser it is written for.
- **A terminal client** in Python, for a terminal at least 140 columns wide.

Both clients are deliberately thin. They draw what the core sends and send back what you do, so every feature works the same in both.

### Authentication, and what that means
- **Certificates, not passwords.** The core and its clients authenticate each other with TLS 1.3 client certificates issued by a private certificate authority that you create with `scripts/pki`. A device without a certificate you issued cannot connect.
- **Single user, by design.** There are no accounts, no roles and no sharing. Anyone holding a client certificate is you.
- **Not for the public internet.** It is designed to be reached on your home network only, and refuses addresses outside the private ranges by default. It has had no security review. Do not expose it to the internet.

## Requirements

- macOS, for the core and for the install scripts (they use `launchd`).
- JDK 25 with its `jmods` folder, to build. The installed core carries its own runtime.
- Python 3.15, for the scripts and the terminal client. Standard library only.
- Safari, on macOS or iOS, for the web client.

The Java side depends on Jackson, the SQLite JDBC driver and, for the certificate tool only, Bouncy Castle. The web client has no dependencies and no build step.

## Trying it

```sh
scripts/check                 # every test suite
scripts/dev/run-core          # a throwaway core on this Mac, with throwaway certificates
scripts/dev/run-tui import samples/*/*.csv    # in a second terminal: import the sample data and open the client
```

`samples/` holds scrubbed example exports that the tests run on. A real install, the certificates for your devices, upgrades, backups and what to do when something fails are in [`docs/operations.md`](docs/operations.md).

## Finding your way around

| Path | What is there |
| --- | --- |
| `core/` | The domain, the ledger, the store and every screen (Java) |
| `server/` | The HTTPS server and configuration around the core (Java) |
| `pki/` | The certificate tool (Java) |
| `tools/` | The sample scrubber and the repository's guards (Java) |
| `tui/` | The terminal client (Python) |
| `web/` | The web client (JavaScript, HTML, CSS) |
| `protocol/` | Reference requests and responses that pin the protocol |
| `scripts/` | Checking, building, installing, running |
| `docs/design/` | The design, starting at `README.md` |
| `docs/plan/` | The build plan, every work package's brief and handoff note, and the status log |
| `CLAUDE.md` | The rules every coding agent works under |

## License

Apache License, Version 2.0. See [`LICENSE`](LICENSE).
