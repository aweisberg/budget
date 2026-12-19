### What I need

I'm building a personal budgeting app, and I want you to lead it in two phases:

1. **Design.** Design the app and plan its implementation. Then stop, so I can review the design and change your effort level before building starts.
2. **Implementation.** When I tell you to start, lead the build in Claude Code.

You run on paid usage credits, so for cost reasons, have Opus subagents do the non-design work. Do the work that needs more intelligence yourself, such as planning and coordination. If the agents hit their usage limits, waiting for the reset is better than doing their work yourself.

The agents run on my $20 Pro plan, which has a five-hour session limit and a weekly limit shared across all my Claude use. Usage credits are on so that you can run, so once those limits are used up, the agents' work is billed to credits too, up to my monthly spend limit. I'd rather wait for my plan limits to reset than pay for agent work. Plan for agents being interrupted and starting each session fresh.

### Background

- I'm a retired software engineer. I want to see where my money goes and track spending against a budget.
- My accounts are Bank of America checking, a Citi credit card and a Robinhood Gold credit card.
- Data comes from CSV files I download from each one. Scrubbed samples are in `samples/`, and my notes on them are at the end. More sources may come later, such as Citi's OFX feed, an aggregator like Plaid, or bank alert emails.
- Privacy matters: my data stays on my own machines, and I won't pay for subscriptions.
- This is a long-term investment, so it needs to last and be easy to extend.

### Requirements

- It runs on macOS. The core runs as a background service on an always-on Mac on my home network.
- The core is written in Java and does all the data processing. SQLite is probably the right local storage.
- The core always archives every original input file, unprocessed, so it can be rechecked later.
- UIs are thin. They render what the core generates without munging it, and rely on the core for everything, down to sort order and which columns are shown. Code outside the core should stay minimal, because UI code is platform-specific and harder for me to work on.
- The first UI is a curses-style terminal app in Python, opened with one command. An iOS app comes later so I can check things from my phone, and there may be other UIs.
- UIs talk to the core over RPC in JSON, from any computer on my home network. The core must not be reachable from outside my house. YAML is fine for hand-edited config files.
- Authentication is certificate-based, not password-based, and all traffic is encrypted, so the core only accepts requests from clients I built. There is one user.
- The binaries are never distributed, so self-signed certificates are baked into everything we build. Certificates never go in the repo: builds read them from a folder outside it, at *(path to fill in)*. Tests generate the certificates they need instead of checking them in, and a build test fails if the repo contains any certificate or key file that isn't a known test file. Encryption at rest isn't needed.
- Budgets are a monthly target per category, with optional rollover.
- The design must be clean, testable and extensible, with complete unit tests based on the real input data. Real data never goes in the repo: committed tests use scrubbed fixtures that keep the real formats, and a local-only suite runs against my real archive.

### Data notes

| Source | Account | How I export it | My notes on the sample |
| --- | --- | --- | --- |
| Bank of America | Checking | CSV from the website (Quicken-format files are no longer offered) | *(fill in)* |
| Citi | Credit card | CSV from the website | *(fill in)* |
| Robinhood Gold Card | Credit card (Visa) | Robinhood phone app: Menu, Documents, Export transaction history; arrives as an emailed download link | *(fill in)* |

Do not commit these CSV files to the repo. You can sanitize them and commit new versions of them if you want.
