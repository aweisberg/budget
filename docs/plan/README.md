# Build plan

How the build is run. The work itself is listed in [work-packages.md](work-packages.md) and tracked in [STATUS.md](STATUS.md).

## 1. Roles

| Who | Model, paid by | Does |
| --- | --- | --- |
| Lead | Fable, usage credits | Design, briefs, the usage gate, review, merging, status. Writes no product code. |
| Agents | Opus, Pro plan | One work package each: code, tests, scripts, fixtures. |
| You | | Approve the design, answer the open questions, review scrubbed samples, try each milestone. |

**Changed by the user 2026-12-07 (Max plan): from WP-15A on, every agent is spawned with the model override `fable` and effort `high`, and its commits end with `Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>`. The rest of this paragraph is history.** Every agent is spawned with the model override `opus` and effort `high`, both set explicitly on each spawn (decided 2026-12-05). The lead never uses a forked agent, because a fork ignores the model override and runs on the lead's model.

Opus agents are taken to bill against the Pro plan unless the usage credits run out (verified on WP-00; decided 2026-12-07 not to keep re-checking).

One agent runs at a time. The Pro limit is on tokens, so running two at once finishes nothing sooner and adds merge work.

## 2. Work packages

A work package (WP) is sized for one agent in one sitting: roughly 800 lines of code and tests at most, one area of the design, and acceptance commands that either pass or fail. If a brief grows beyond that, the lead splits it before dispatch.

For each WP the lead writes `docs/plan/briefs/WP-NN.md` just before dispatch, against the repo as it then stands: goal, the design sections to read, files to create, interfaces to honour, acceptance commands, and what is out of scope. Briefs are written late on purpose, so they reflect what earlier packages actually produced.

The agent is started with a four-line prompt naming the brief. Everything else it needs is in `CLAUDE.md` and the brief.

## 3. Surviving interruption

Agents will be cut off by the five-hour limit, and each one starts with no memory. So all state is in the repo:

- **Branch** `wp/NN-<slug>`: the agent commits after every step.
- **Handoff note** `docs/plan/handoff/WP-NN.md`: done, next, decisions, open questions. Updated before each commit.
- **STATUS.md**: one row per WP with its state, branch, and plan usage before and after.

A fresh agent given the same brief reads the handoff note and continues. The lead can also be restarted cold: a new lead session reads `STATUS.md` and this file and carries on, which keeps the lead's own context, and so its cost, small. To start the build in a fresh session, use [LEAD-PROMPT.md](LEAD-PROMPT.md). To resume later, the sentence is: *"Continue the build as described in docs/plan/README.md."*

## 4. Staying inside the Pro plan

What is known:
- **There is no setting that makes Claude Code stop at the plan limit instead of continuing on credits.** With credits on, it continues with a notice. (Documentation, checked 2026-12-05 against Claude Code 2.1.337.)
- **The lead cannot read plan usage.** The only live signal is `rate_limits` in the status line input, and a session whose model draws from credits is not given it. The lead is Fable, which the Pro plan can only use on credits. Tested 2026-12-07: a status line was installed, reported nothing, and was removed. Do not try this again.
- How an Opus subagent is billed when the lead's model draws from credits is not documented and not yet verified. WP-00 is the test (below).

So the plan cannot guarantee zero credit spend on agent work, and your monthly spend limit remains the only hard stop. The gate is manual, one package at a time:

**Superseded 2026-12-07.** The user moved to a Max plan and said: keep going, do not ask about usage or credits, and when a usage limit is hit, pause, wait for the reset and retry. So the lead no longer asks for `/usage` readings and there is no gate before dispatch. An agent stopped by a limit leaves its handoff note; the lead waits for the reset and resumes it. The numbered steps below are kept as history.

1. **You read `/usage` between packages.** When a package comes back, and before the first one, the lead asks you for the two percentages from `/usage` (five-hour and weekly) and, if it shows them, the reset times. One reading serves as "after" for the finished package and "before" for the next.
2. **Gate before dispatch.** The lead dispatches only if five-hour use is at most 50% and weekly use at most 80%. Once three packages have been measured, the rule becomes: dispatch only if current use plus one and a half times the largest WP cost seen so far stays under 90%.
3. **During a run there is no guard.** The lead cannot see the limit approaching. Packages are kept small so one fits in the headroom the gate leaves. If you see the limit notice, interrupt; the agent's commits and handoff note make that cheap.
4. **When the gate is closed.** The lead records it in `STATUS.md` and stops. If you gave a reset time within a day, it schedules itself to resume a few minutes after it, which needs the terminal left open, and asks for `/usage` again when it wakes.
5. **Record.** Usage before and after each WP goes into `STATUS.md`, so by the third package there is a real cost per WP and a real forecast.

**WP-00 doubles as the billing test.** Before and after it the lead also asks you for the credits balance. If the five-hour percentage did not rise, or credits fell by clearly more than a lead session costs (a few dollars), agent work is landing on credits: the lead stops and says so before anything else is dispatched.

Your other Claude use draws on the same weekly limit. If you want to reserve some, say what share the build may take and the gate will use that instead of 80%.

## 5. Review and merge

For each finished WP the lead:
1. runs the acceptance commands itself;
2. reads every line of the diff before merging: implementation and tests, method bodies and test bodies, fixtures included (user, 2026-12-08: "Review everything, implementation and test"; reading test names or assertions only is not a review). It tells the user what it read and what it found;
3. judges the tests as code: they are DRY (shared fixtures and helpers live in test support, not copied between classes) and fast (an expensive fixture is built once and shared or copied, not rebuilt per test), and it looks at the surefire and unittest times of the package's classes;
4. sends the agent back with specific findings, by resuming the same agent with a message so it keeps its context (decided 2026-12-07), or lands the branch on `main` by rebasing it onto `main` and fast-forwarding, never with a merge commit (user, 2026-12-18; until then each package was a `--no-ff` merge), and deletes it;
5. updates `STATUS.md`.

The lead owns the result. Findings that are not worth a second pass are written down and scheduled as a follow-up package, never dropped.

Design changes go through the lead: an agent raises a question in its handoff note, the lead decides, edits `docs/design/`, and tells you at the next gate if it was significant.

**No size targets (user, 2026-12-07).** Briefs, designs and reviews set no line counts. Ask for clean architecture, design and implementation, and let the code be the size it is. A package is still split when it is too much for one sitting.

## 6. Gates where you are needed

| Gate | When | What you do |
| --- | --- | --- |
| G0 | Now | Review the design; answer the questions in `docs/design/README.md` §5; set the effort level; say start |
| G1 | After WP-02 | Read the scrubbed files in `samples/` before they are committed |
| G2 | After WP-16 | Import your real exports on the development Mac and browse them in the terminal client |
| G3 | After WP-22 | Install on the always-on Mac and use it from another machine |
| G4 | After WP-26 | Final acceptance |

Between gates the build needs you only for the `/usage` reading between packages (§4).

## 7. Before the first work package

Done by you:
- ~~Move the real exports out of the repo.~~ Done 2026-12-07: all six are in `~/budget-data/exports/` (a second Robinhood export was added).
- Optionally create `~/budget-secrets/canary.txt` with strings that must never be committed (surname, employer, town, account numbers), one per line.

Done by the lead:
- ~~First commit.~~ Done 2026-12-07.
- Ask for the `/usage` and credits baseline, then WP-00.
