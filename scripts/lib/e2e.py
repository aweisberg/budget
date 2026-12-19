# Copyright 2026 Ariel Weisberg
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""scripts/e2e: the pieces together for the first time (08 §1, the end-to-end row).

A real core process with generated certificates; the client installed by scripts/install-tui, importing
committed samples over mutual TLS and browsing them through MemoryTerm; strangers refused; a clean stop. On
a development core of its own (run-core --claude), an import that Claude is asked about and a review of the
rules: fake_claude.py stands in, and the real program is never run. Then the development scripts against a
core of their own. Everything lives in one temporary folder.

Nothing a sample holds is printed, on failure either: the checks name files, rows by number and counts."""

import base64
import contextlib
import csv
import http.client
import itertools
import json
import os
import re
import shlex
import shutil
import signal
import sqlite3
import ssl
import subprocess
import sys
import time
from collections import Counter
from collections.abc import Callable, Sequence
from datetime import date, timedelta
from pathlib import Path
from typing import IO, Any

import devcore
import fake_claude
import steps
from common import REPO, Failure, run
from steps import COMMAND_TIMEOUT, alive, command, env, expect

CLIENT = "e2e-tui"
TRIAL = "trial-tui"  # the client of the PKI folder that run-core is given
# The web client's files: their media types, what the page names, and what a module imports from beside it.
WEB_TYPES = {"html": "text/html; charset=utf-8", "css": "text/css; charset=utf-8",
             "js": "text/javascript; charset=utf-8", "png": "image/png"}
WEB_NAMED = re.compile(r'''\s(?:src|href)="([^"]+)"''')
WEB_IMPORTED = re.compile(r'''^import\s[^"]*"\./([^"]+)"''', re.MULTILINE)
FORMATS = ("bofa-checking-csv", "citi-card-csv", "robinhood-card-csv", "apple-card-csv")
SAMPLES = [REPO / "samples" / name / f"1-{cut}.csv" for name in FORMATS for cut in ("early", "late")]
# Tall enough that a month of one account is on the screen whole. The terminal is as wide as the client is made
# for and no wider: 140 columns.
ROWS = 1100


def cents(money: str) -> int:
    """An amount as a screen writes it, such as -$1,234.50, in cents."""
    digits = money.replace("$", "").replace(",", "").replace("-", "")
    whole, _, fraction = digits.partition(".")
    return (-1 if money.startswith("-") else 1) * (int(whole) * 100 + int(fraction or 0))


class EndToEnd:
    tmp: Path
    pki: Path
    home: Path
    prefix: Path
    install: Path
    budget: Path
    log: IO[str]
    core: devcore.Core | None
    dev: subprocess.Popen[str] | None
    dev_core: int | None
    claude: Path  # the folder of the stand-in for claude: what it was sent, and what it is to answer
    asked: Any  # the client's controller on the development core that asks the stand-in
    asks: Callable[[str, dict[str, Any]], dict[str, Any]]  # a call to that core, with the client's context
    ruled: dict[str, str]  # the rule saved from the first proposal: its description and its category
    month: tuple[str, str | None, int]
    period: dict[str, str]
    plan: str
    transactions: int

    def __init__(self, tmp: Path) -> None:
        self.tmp = tmp
        self.pki = tmp / "pki"
        self.home = tmp / "home"
        self.prefix = tmp / "prefix"
        self.install = self.prefix / "share" / "budget-tui"
        self.budget = self.prefix / "bin" / "budget"
        self.log = (tmp / "core.log").open("w", encoding="utf-8")
        self.core = None
        self.dev = None
        self.dev_core = None

    def steps(self) -> list[Callable[[], None]]:
        return [self.core_starts, self.client_installs, self.samples_import, self.client_browses,
                self.client_goes_by_year, self.client_chooses_a_period, self.a_search_finds_a_text,
                self.text_mode_reads_every_row, self.a_plan_is_set,
                self.a_period_is_totalled,
                self.an_export_is_applied, self.files_are_reparsed, self.going_back_shows_a_change,
                self.a_purchase_is_spread, self.claude_is_asked_after_an_import,
                self.claude_looks_and_asks_and_is_answered, self.claude_reviews_the_rules,
                self.a_claude_that_fails_is_said, self.the_page_is_served,
                self.strangers_are_refused, self.core_stops_cleanly, self.development_scripts_run,
                self.a_trial_core_runs_with_given_certificates]

    def close(self) -> None:
        """Leaves no process behind, whatever step failed."""
        if self.core is not None:
            self.core.stop()
        if self.dev is not None and self.dev.poll() is None:
            self.dev.send_signal(signal.SIGINT)
            try:
                self.dev.wait(devcore.GRACE + 10)
            except subprocess.TimeoutExpired:
                self.dev.kill()
                self.dev.wait()
        if self.dev_core is not None and alive(self.dev_core):  # run-core failed to stop its core
            os.kill(self.dev_core, signal.SIGKILL)
        self.log.close()

    def summary(self) -> str:
        return f"{len(SAMPLES)} files imported, {self.transactions} transactions"

    def core_starts(self) -> None:
        build = devcore.build()
        devcore.make_pki(self.pki, CLIENT)
        devcore.write_config(self.home, 0)
        self.core = devcore.start(build, self.home, self.pki, self.log)

    def client_installs(self) -> None:
        done = command(REPO / "scripts" / "install-tui", CLIENT, "--prefix", self.prefix, "--url", self.core.url,
                            BUDGET_PKI_DIR=str(self.pki))
        expect(done.returncode == 0, f"install-tui exited {done.returncode}: {done.stderr.strip()}")
        done = command(self.budget, "--version")
        expect(done.returncode == 0 and f"core {self.core.version}" in done.stdout.splitlines(),
               f"the installed 'budget --version' exited {done.returncode} without reporting core "
               f"{self.core.version}: {" / ".join(done.stdout.splitlines())} {done.stderr.strip()}")
        # From here on `import budget_tui` is the installed copy, with the installed client.json and certificates.
        sys.path.insert(0, str(self.install))

    def samples_import(self) -> None:
        """Every sample in one `budget import`, of each format the late cut before the early one, so that the
        core has to put them in order. The one report it prints counts every file as imported, and each of its
        totals is the sum of what the files' own reports say. Then one file by itself, which is a duplicate."""
        from budget_tui import cli, controller
        from budget_tui.protocol import cell_text

        sent = [file for early, late in itertools.batched(SAMPLES, 2) for file in (late, early)]
        done = command(self.budget, "import", *sent)
        expect(done.returncode == 0, f"'budget import' of {len(sent)} files exited {done.returncode}: "
               f"{done.stderr.strip()}")
        printed = dict(line.split(": ", 1) for line in done.stdout.splitlines() if ": " in line)
        expect(printed.get("Files imported") == f"{len(sent)} of {len(sent)}",
               f"the report of {len(sent)} files counts {printed.get("Files imported")} as imported")
        accepted = [line.split("  ")[0] for line in done.stdout.splitlines() if "  Accepted  " in line]
        expect(accepted == [file.name for file in SAMPLES], f"the report lists as accepted, in the order imported, "
               f"{", ".join(accepted)}: not each format's early cut and then its late one")

        call = cli.connect()
        client = {"client": controller.CLIENT}
        files = call("screen.imports", client)["screen"]["blocks"][-1]["rows"]
        expect(len(files) == len(sent), f"the imports screen lists {len(files)} files after {len(sent)} were sent")
        single: Counter[str] = Counter()
        for row in files:
            report = call("screen.import", {"ref": row["ref"]} | client)["screen"]["blocks"][0]["items"]
            single.update({item["label"]: int(cell_text(item["value"]).replace(",", "")) for item in report})
        for label in ("Added", "Already known", "Pending replaced", "Superseded"):
            expect(printed.get(label, "").replace(",", "") == str(single[label]), f"the report of all the files "
                   f"says {label}: {printed.get(label)}, and the files' own reports together {single[label]}")
        expect(single["Added"] > 0, "the files' own reports add nothing")

        again = command(self.budget, "import", SAMPLES[0])
        expect(again.returncode == 0 and "imported before" in again.stdout and "State: Accepted" in again.stdout,
               f"importing {SAMPLES[0].relative_to(REPO)} a second time did not report a duplicate")

    def client_browses(self) -> None:
        """Home, Enter on the first account, down a row, Enter on it, back: five frames."""
        from budget_tui import app, cli, controller, term
        from budget_tui.protocol import cell_text

        call = cli.connect()
        screen = term.MemoryTerm(rows=ROWS, keys=[term.Key.ENTER, term.Key.DOWN, term.Key.ENTER, "q"])
        client = app.App(call, screen)
        client.run()
        said = client.c.message or {}
        expect(said.get("level") != "error", f"the client reported: {said.get("text")}")
        frames = [lines for _, lines in screen.frames]
        expect(len(frames) == 5 and len(client.c.stack) == 2, "the client did not draw home, the transactions, "
               f"the moved cursor, a transaction and the transactions again ({len(frames)} frames)")
        home, opened, moved, detail, back = frames

        # What the client was shown must be what the core answers when asked directly for the same month: every
        # cell of a row but those of the `meta` fields, which a list leaves out where its titles need the room.
        source = client.c.top.source
        expect(source["method"] == "screen.transactions", f"Enter on an account opened {source["method"]}")
        direct = call(source["method"], source["params"] | {"client": controller.CLIENT})
        block = direct["screen"]["blocks"][0]
        rows = block["rows"]

        def shown(row: dict[str, Any]) -> list[str]:
            return [text for field, cell in zip(block["fields"], row["cells"])
                    if field["role"] != "meta" and (text := cell_text(cell))]

        data = [row for row in rows if row["kind"] == "data"]
        totals = [row for row in rows if row["kind"] == "total"]
        expect(len(data) >= 2 and len(totals) == 1,
               f"the month has {len(data)} rows and {len(totals)} total rows: too few to move between and compare")
        at = 0
        for number, row in enumerate(rows, start=1):
            at = next((n for n in range(at, len(opened)) if all(text in opened[n] for text in shown(row))), None)
            what = "the total" if row in totals else f"row {number} of {len(data)}"
            expect(at is not None, f"{what} of the month is not on the transactions screen where the core has it")
            at += 1

        def cursor_line(frame: list[str]) -> str:
            return next((line for line in frame if line.startswith(">")), "")

        def on_cursor(frame: list[str], row: dict[str, Any]) -> bool:
            return all(text in cursor_line(frame) for text in shown(row))

        expect(home != opened and on_cursor(opened, data[0]), "the transactions did not open on their first row")
        expect(on_cursor(moved, data[1]), "Down did not move the cursor to the second row")
        one = call("screen.transaction", {"ref": data[1]["ref"], "client": controller.CLIENT})["screen"]
        expect(all(one[part] in detail[0] for part in ("title", "subtitle")),
               "Enter did not open the transaction under the cursor")
        expect(back == moved, "going back did not show the transactions as they were left")
        self.period = {name: source["params"][name] for name in ("from", "to")}
        expect(self.period["from"].endswith("-01") and self.period["to"].startswith(self.period["from"][:7]),
               f"an account opened on {self.period}, which is no month")
        self.month = (self.period["from"][:7], source["params"].get("account"), len(data))

    def client_goes_by_year(self) -> None:
        """The keys of a period (03 §4.1): `s` for the spending report, `y` for its years, `[` a year back, Enter
        on its first row for that category's year, and `y` again for the year's last month."""
        from budget_tui import app, cli, controller, term

        call = cli.connect()
        screen = term.MemoryTerm(rows=ROWS, keys=["s", "y", "[", term.Key.ENTER, "y"])
        client = app.App(call, screen)
        client.run()
        said = client.c.message or {}
        expect(said.get("level") != "error", f"the client reported: {said.get("text")}")
        sources = [entry.screen["source"] for entry in client.c.stack]
        expect([s["method"] for s in sources] == ["ui.home", "screen.spending", "screen.transactions"],
               f"s, y, [, Enter and y led to {[s["method"] for s in sources]}")
        newest = call("screen.spending", {"by": "year", "client": controller.CLIENT})["screen"]["source"]["params"]
        report, opened = sources[1]["params"], sources[2]["params"]
        expect(report == newest | {"year": newest["year"] - 1},
               f"y and [ on the report led to {report}, and the newest year is {newest}")
        december = {"from": f"{report["year"]}-12-01", "to": f"{report["year"]}-12-31"}
        expect(opened | december == opened and opened.keys() & {"category", "uncategorized"},
               f"Enter on a row of {report["year"]} and y led to {opened}")
        by_year = [lines for _, lines in screen.frames if any("Per month" in line for line in lines)]
        expect(len(by_year) == 2 and str(report["year"]) in by_year[1][0],
               f"{len(by_year)} frames show a report by year with what a row comes to per month, not the newest "
               f"years and then those that end with {report["year"]}")

    def client_chooses_a_period(self) -> None:
        """The period of the dashboard (03 §4.3): `[` is the month before, `p` opens the form, which lists every
        period and on Enter shows the one it opened with, and `t` lists the transactions of that month."""
        from budget_tui import app, cli, term

        screen = term.MemoryTerm(rows=ROWS, keys=["[", "p", term.Key.ENTER, "t"])
        client = app.App(cli.connect(), screen)
        client.run()
        said = client.c.message or {}
        expect(said.get("level") != "error", f"the client reported: {said.get("text")}")
        sources = [entry.screen["source"] for entry in client.c.stack]
        expect([s["method"] for s in sources] == ["ui.home", "screen.transactions"],
               f"[, p, Enter and t led to {[s["method"] for s in sources]}")
        last = date.fromisoformat(self.period["from"]) - timedelta(days=1)
        before = {"from": last.replace(day=1).isoformat(), "to": last.isoformat()}
        expect(sources[0]["params"] == before, f"the dashboard is of {sources[0]["params"]}, not of {before}")
        expect(sources[1]["params"] | before == sources[1]["params"],
               f"t on the dashboard of {before} listed {sources[1]["params"]}")
        periods = ("Today", "This week", "This month", "3 months", "6 months", "Year to date", "This year", "Custom")
        expect(any(all(name in "\n".join(lines) for name in periods) for _, lines in screen.frames),
               "no frame shows the period form with its eight periods")

    def a_search_finds_a_text(self) -> None:
        """`/` on the dashboard (07 §3): the text typed, All dates set eight fields further down, and Enter. The
        text is the merchant the Apple files name most often. What the list counts is the transactions those
        files hold with it in the description or the merchant: one for each date, description and amount, since
        a row the two files share, or one file repeats, is one transaction (02 §3). No other file has the text."""
        from budget_tui import app, cli, term

        apple = [file for file in SAMPLES if file.parent.name == "apple-card-csv"]
        rows = [row for file in apple for row in csv.DictReader(file.read_text(encoding="utf-8").splitlines())]
        text, _ = Counter(row["Merchant"] for row in rows).most_common(1)[0]
        held = {(row["Transaction Date"], row["Description"], row["Amount (USD)"]) for row in rows
                if text.casefold() in f"{row["Description"]} {row["Merchant"]}".casefold()}
        elsewhere = [str(file.relative_to(REPO)) for file in SAMPLES if file not in apple
                     and text.casefold() in file.read_text(encoding="utf-8-sig").casefold()]
        expect(len(held) > 1 and not elsewhere,
               f"the Apple samples hold the merchant to search for {len(held)} times, and {elsewhere} hold it too")

        screen = term.MemoryTerm(rows=ROWS, keys=["/", *text, *[term.Key.DOWN] * 8, "y", term.Key.ENTER])
        client = app.App(cli.connect(), screen)
        client.run()
        said = client.c.message or {}
        expect(said.get("level") != "error", f"the client reported: {said.get("text")}")
        sources = [entry.screen["source"] for entry in client.c.stack]
        expect([s["method"] for s in sources] == ["ui.home", "screen.transactions"],
               f"/, a text, All dates and Enter led to {[s["method"] for s in sources]}")
        found = client.c.top.screen
        params = sources[1]["params"]
        expect(params.get("search") is True and params.get("q") == text and "account" not in params,
               f"the list has the params {sorted(params)}, or another text than the one typed")
        expect(not {"previous", "next"} & {action["id"] for action in found["actions"]},
               f"a search over all dates can move to another period: it is of {params["from"]} to {params["to"]}")
        counted = int(found["status"].split()[0].replace(",", ""))
        expect(counted == len(held), f"the search counts {counted} transactions, and the files hold {len(held)}")
        last = "\n".join(screen.lines)
        expect(all(said in last for said in ("Search · ", "/ Search", "C Clear search")),
               "the list of what was found does not say it is a search, or how to search again or clear it")

    def text_mode_reads_every_row(self) -> None:
        """Text mode follows `more` to the end of a list (05 §12). The month the client browsed is printed with
        as many rows as its status counts. No month of the samples is longer than a page, so a rule that
        matches everything is previewed too: its matches come in several pages and are printed to the last."""
        from budget_tui import cli, controller
        from budget_tui.protocol import cell_text

        call = cli.connect()
        client = controller.CLIENT

        def printed(method: str, params: dict[str, Any]) -> tuple[dict[str, Any], int, int]:
            """A screen in text mode: the screen, the calls it took, and how many of its data rows are printed."""
            calls = []

            def counted(method: str, params: dict[str, Any]) -> Any:
                calls.append(method)
                return call(method, params)

            result = cli.whole(counted, counted(method, params | {"client": client}))
            lines = set(cli.report(result))
            rows = [row for block in result["screen"]["blocks"] if block["type"] == "list"
                    for row in block["rows"] if row["kind"] == "data"]
            return result["screen"], len(calls), sum("  ".join(map(cell_text, row["cells"])) in lines for row in rows)

        _, account, browsed = self.month
        screen, _, rows = printed("screen.transactions", self.period | ({"account": account} if account else {}))
        counted = int(screen["status"].split()[0].replace(",", ""))
        expect(rows == counted == browsed, f"text mode printed {rows} rows of a month whose status counts {counted} "
               f"and of which the client was shown {browsed}")

        values = {"field1": "description", "op1": "regex", "value1": ".", "merchant": "Anything"}
        screen, calls, rows = printed("rule.preview", {"values": values})
        matches = next((int(cell_text(item["value"]).replace(",", "")) for block in screen.get("blocks", [])
                        if block["type"] == "stats" for item in block["items"] if item["label"] == "Matches"), None)
        expect(matches is not None, "the preview of a rule that matches everything has no count of its matches")
        expect(calls > 2 and rows == matches, f"text mode printed {rows} of the {matches} transactions a rule "
               f"matches, in {calls} calls: fewer than three pages, or not every row")

    def a_plan_is_set(self) -> None:
        """The plan (03 §4.2) from the budget screen of the month the client browsed: Set total and New budget
        through their forms, a total of 6,000.00 a month and Groceries at 1,200.00 a year. The month then has
        5,900.00 of discretionary, and what is left of it is that less what it spent; text mode prints it, and
        the dashboard leads with it. Looking ahead from the budget screen, each of the next twelve months adds
        5,900.00 to what there is at most."""
        from budget_tui import cli, controller
        from budget_tui.protocol import cell_text

        call = cli.connect()
        client = {"client": controller.CLIENT}
        month = self.month[0]

        def budget() -> dict[str, Any]:
            return call("screen.budget", {"month": month} | client)

        def stats(screen: dict[str, Any]) -> dict[str, str]:
            return {item["label"]: cell_text(item["value"]) for block in screen["blocks"]
                    if block["type"] == "stats" for item in block["items"]}

        def form(action: str) -> dict[str, Any]:
            opens = next(a["call"] for a in budget()["screen"]["actions"] if a["id"] == action)
            return call(opens["method"], opens["params"] | client)["form"]

        def saved(form: dict[str, Any], **values: object) -> str:
            """What the core says to the form sent with these values over the ones it came with."""
            typed = {field["name"]: field["value"] for field in form["fields"]} | values
            answer = call(form["submit"]["method"], form["submit"]["params"] | {"values": typed} | client)
            said = answer.get("message") or {}
            expect(said.get("level") == "info", f"{form["title"]} was not saved: it answered {sorted(answer)}")
            return said["text"]

        before = budget()["screen"]
        expect("Total" not in stats(before) and any("has no total" in line for line in cli.report({"screen": before})),
               "the budget screen of a home without a plan does not say that the month has no total")
        said = saved(form("total"), amount="6000")
        expect("$6,000.00 a month" in said, "setting a total of 6000 a month did not say $6,000.00 a month")
        new = form("new")
        groceries = [option["value"] for field in new["fields"] if field["name"] == "category"
                     for option in field["options"] if option["label"] == "Groceries"]
        expect(len(groceries) == 1, "the form of a new budget does not offer Groceries once")
        said = saved(new, category=groceries[0], amount="1200", per="year", keeps="always")
        expect("Groceries: $1,200.00 a year, $100.00 a month" in said and "for good" in said,
               "a budget of 1200 a year that keeps what is left did not say $1,200.00 a year, $100.00 a month and "
               "for good")

        planned = budget()
        shown = stats(planned["screen"])
        expect(list(shown)[:5] == ["Total", "Budgeted", "Discretionary", "Discretionary spent", "Discretionary left"],
               f"the budget screen of a month of the plan leads with {list(shown)[:5]}")
        expect([shown[label] for label in ("Total", "Budgeted", "Discretionary")]
               == ["$6,000.00", "$100.00", "$5,900.00"],
               "a total of 6,000.00 and one budget of 100.00 do not leave 5,900.00 of discretionary")
        expect(cents(shown["Discretionary left"]) == 590000 - cents(shown["Discretionary spent"]),
               "what is left of discretionary is not what it has less what it spent")
        rows = [list(map(cell_text, row["cells"])) for block in planned["screen"]["blocks"] if block["type"] == "list"
                for row in block["rows"] if row["kind"] == "group" and cell_text(row["cells"][0]) == "Discretionary"]
        expect(len(rows) == 1 and rows[0][1:6] == ["$5,900.00", "$0.00", "$5,900.00", shown["Discretionary spent"],
                                                    shown["Discretionary left"]],
               f"the budgets have {len(rows)} rows of discretionary, or its row is not what the totals say")
        expect(f"Discretionary left: {shown["Discretionary left"]}" in cli.report(planned),
               "text mode does not print what is left of discretionary")
        home = stats(call("ui.home", client)["screen"])
        expect(next(iter(home), None) == "Discretionary left",
               f"the dashboard of a month of the plan leads with {next(iter(home), None)}")
        ahead = next(a["call"] for a in planned["screen"]["actions"] if a["id"] == "ahead")
        months = [list(map(cell_text, row["cells"])) for block in call(ahead["method"], client)["screen"]["blocks"]
                  if block["type"] == "list" for row in block["rows"]]
        most = [cents(cells[4]) for cells in months]
        expect(len(months) == 12 and all(cells[1:4] == ["$6,000.00", "$100.00", "$5,900.00"] for cells in months)
               and all(after - before == 590000 for before, after in zip(most, most[1:])),
               f"looking ahead lists {len(months)} months, or one does not add 5,900.00 to what there is at most")
        self.plan = f'plan:\n  - {{from: "{month}", total: "6000.00"}}\n'

    def a_period_is_totalled(self) -> None:
        """Spending over any two dates (03 §4.3), chosen through the form of the spending screen: the month
        the client browsed without its first and its last day. That is no whole month, so the table has no
        budget columns; its total is the sum of its days' totals, and the spending that the list of the same
        dates totals. The month itself is against the plan: its total row has the 6,000.00 and what is left."""
        from budget_tui import cli, controller
        from budget_tui.protocol import cell_text

        call = cli.connect()
        client = {"client": controller.CLIENT}
        first, last = (date.fromisoformat(self.period[name]) for name in ("from", "to"))
        days = [first + timedelta(n) for n in range(1, (last - first).days)]

        def total(screen: dict[str, Any], row: str) -> dict[str, str]:
            """The last row of that kind in the screen's first list, by the titles of its columns."""
            block = next(block for block in screen["blocks"] if block["type"] == "list")
            cells = [r["cells"] for r in block["rows"] if r["kind"] == row][-1]
            return {field["title"]: cell_text(cell) for field, cell in zip(block["fields"], cells)}

        def table(since: date, until: date) -> dict[str, str]:
            params = {"from": since.isoformat(), "to": until.isoformat()}
            return total(call("screen.spending", params | client)["screen"], "total")

        opens = next(a["call"] for a in call("screen.spending", client)["screen"]["actions"] if a["id"] == "range")
        form = call(opens["method"], opens["params"] | client)["form"]
        typed = {"range": "custom", "from": days[0].isoformat(), "to": days[-1].isoformat()}
        chosen = call(form["submit"]["method"], form["submit"]["params"] | {"values": typed} | client)["screen"]
        expect(chosen["source"] == {"method": "screen.spending", "params": {"from": typed["from"], "to": typed["to"]}},
               f"the form sent with {typed} answered {chosen["source"]}")
        over = total(chosen, "total")
        expect(list(over) == ["Category", "Spent"], f"the table of {len(days)} days of a month has {list(over)}")
        spent = cents(over["Spent"])
        expect(spent != 0 and spent == sum(cents(table(day, day)["Spent"]) for day in days),
               f"the total of {len(days)} days is nothing, or not the sum of the days' totals")
        listed = total(call("screen.transactions", chosen["source"]["params"] | client)["screen"], "total")
        expect(cents(listed["Amount"]) == -spent, "the list of the same dates does not total what the table spent")

        month = table(first, last)
        expect(list(month) == ["Category", "Budget", "Spent", "Left"] and month["Budget"] == "$6,000.00"
               and cents(month["Left"]) == 600000 - cents(month["Spent"]),
               f"the table of a month of the plan has {list(month)}, or its total is not 6,000.00 less what it spent")

    def an_export_is_applied(self) -> None:
        """The export applied as it is changes nothing; with a rule added by hand it is shown, applied after
        a snapshot, and then changes nothing either. It carries the plan that was set."""
        from budget_tui import cli, controller

        call = cli.connect()
        client = {"client": controller.CLIENT}

        def shown(text: str) -> dict[str, Any]:
            file = {"name": "edited.yaml", "data_b64": base64.b64encode(text.encode()).decode()}
            return call("config.apply", {"file": file} | client)["screen"]

        download = call("config.export", client).get("download") or {}
        expect(str(download.get("name", "")).startswith("budget-config-") and download["name"].endswith(".yaml"),
               "config.export did not answer a download named budget-config-<minute>.yaml")
        export = base64.b64decode(download["data_b64"]).decode()
        expect("\nrules: []\n" in export and 'name: "Groceries"' in export,
               "the export of a home without rules does not say 'rules: []' or lacks the default categories")
        expect(f"\n{self.plan}" in export and 'amount: "100.00", keeps: "always"' in export,
               "the export does not carry the total that was set, or the budget with what it keeps")
        expect(not shown(export)["actions"], "the export, applied to the home it came from, would change something")

        rule = ('rules:\n  - conditions:\n      - {field: "description", op: "regex", value: "."}\n'
                '    category: "Groceries"\n    enabled: true\n')
        edited = shown(export.replace("rules: []\n", rule))
        apply = [action for action in edited["actions"] if action["id"] == "apply"]
        expect(len(apply) == 1 and apply[0]["role"] == "primary",
               "the export with a rule added was not shown with a plain Apply")
        answer = call(apply[0]["call"]["method"], apply[0]["call"]["params"] | client)
        said = answer.get("message") or {}
        expect(answer.get("nav") == "pop" and said.get("level") == "info" and "Applied 1 change" in said.get("text", ""),
               "applying the export with a rule added did not answer pop and say that one change was applied")
        expect(not shown(export.replace("rules: []\n", rule))["actions"],
               "the file that was applied would still change something")
        snapshots = [path.name for path in (self.home / "backups").glob("*-apply.sqlite3")]
        expect(len(snapshots) == 1, f"applying a file left {len(snapshots)} apply snapshots in backups/, not 1")
        kept = [path.name for path in (self.home / "applied").glob("*.yaml")]
        expect(kept == [f"{apply[0]["call"]["params"]["sha256"]}.yaml"],
               f"applying a file left {len(kept)} files in applied/, not the one file named for its sha256")

    def files_are_reparsed(self) -> None:
        """A reparse with the parsers the files were read with changes nothing."""
        from budget_tui import cli, controller

        call = cli.connect()
        client = {"client": controller.CLIENT}

        def lines(blocks: list[dict[str, Any]]) -> str:
            return " ".join(str(line if isinstance(line, str) else line.get("text"))
                            for block in blocks if block["type"] == "text" for line in block["lines"])

        form = call("import.reparse", client).get("form") or {}
        expect("Nothing would change" in " ".join(str(cell if isinstance(cell, str) else cell.get("text"))
                                                  for cell in form.get("text", [])),
               "the reparse preview does not say that nothing would change")
        answer = call("import.reparse", {"values": {}} | client)
        expect(answer.get("nav") == "reload" and "Nothing changed." in (answer.get("message") or {}).get("text", ""),
               "the reparse did not answer reload and say that nothing changed")
        reparsed = call("screen.imports", client)["screen"]
        expect("Last reparse" in lines(reparsed["blocks"]), "the imports screen does not say what the reparse did")
        found = len(list((self.home / "backups").glob("*-reparse*.sqlite3")))
        expect(found == 1, f"{found} reparse snapshots are in backups/, not 1")

    def going_back_shows_a_change(self) -> None:
        """From the budget of the month the client browsed, Groceries' transactions, where the rule that was
        applied put them; one is excluded through its form and stays in the list, struck through and out of its
        total; and going back shows the budget as it is now: Groceries has spent less by that transaction."""
        from budget_tui import cli, controller
        from budget_tui.protocol import cell_text

        c = controller.Controller(cli.connect())

        def act(action: str) -> None:
            c.run_action(next(a for a in c.screen["actions"] if a["id"] == action))
            said = c.message or {}
            expect(said.get("level") != "error", f"{action} on {c.screen["title"]} answered: {said.get("text")}")

        def cell(named: str, of: Callable[[dict[str, Any]], bool], kind: str = "data") -> tuple[str | None, int]:
            """The id of the first row of the screen that is such a one, and its amount in that field."""
            for block in c.screen["blocks"]:
                names = [field["name"] for field in block.get("fields", [])]
                for row in block.get("rows", []) if named in names else []:
                    if row["kind"] == kind and of(dict(zip(names, map(cell_text, row["cells"])))):
                        return row.get("id"), cents(cell_text(row["cells"][names.index(named)]))
            raise Failure(f"{c.screen["title"]} has no such row with {named}")

        def total() -> int:
            return cell("amount", lambda row: row["merchant"] == "Total", kind="total")[1]

        c.open_home()
        c.run_action({"scope": "screen", "call": {"method": "screen.budget", "params": {"month": self.month[0]}}})
        groceries, spent = cell("spent", lambda row: row["category"] == "Groceries")
        c.move_cursor(groceries)
        act("open")
        # A pending transaction takes no decision.
        posted, amount = cell("amount", lambda row: row["category"] == "Groceries" and row["amount"] != "$0.00"
                              and "pending" not in row["date"])
        counted = total()
        c.move_cursor(posted)
        act("exclude")
        expect(c.form is not None and c.form["submit"]["method"] == "txn.exclude",
               "Exclude on a transaction of Groceries did not open the form that excludes it")
        reason = next(field for field in c.form["fields"] if field["name"] == "reason")["options"][0]["value"]
        c.submit_form({"reason": reason, "note": ""})
        expect(c.form is None and (c.message or {}).get("level") == "info",
               f"the transaction was not excluded: {(c.message or {}).get("text")}")
        # The exclusion is beside the category: the row stays in Groceries' list.
        cells = next((row["cells"] for block in c.screen["blocks"] for row in block.get("rows", [])
                      if row.get("id") == posted), [])
        expect(bool(cells) and all(isinstance(x, dict) and x.get("style") == "struck" for x in cells),
               f"the excluded transaction is not in Groceries' list with every cell struck: {cells}")
        expect(counted - amount == total(),
               f"the list's total was {counted} cents, a transaction of {amount} was excluded, and it is {total()}")
        expect(c.back() and len(c.stack) == 2 and c.top.cursor == groceries,
               "going back from the transactions did not return to the budget with the cursor on Groceries")
        _, now = cell("spent", lambda row: row["category"] == "Groceries")
        expect(spent + amount == now and amount != 0,
               f"Groceries had spent {spent} cents, a transaction of {amount} was excluded, and after going back the "
               f"budget says {now}")

    def a_purchase_is_spread(self) -> None:
        """A posted spend of the month the client browsed is spread over three months through its form
        (03 §3). The month's list has its first part where it was, and the month after has the second: one
        row more, and a total that is more by that part. Ended from that row, both months are as they were."""
        from budget_tui import cli, controller
        from budget_tui.protocol import cell_text

        c = controller.Controller(cli.connect())
        account = {"account": self.month[1]} if self.month[1] else {}
        after = date.fromisoformat(self.period["to"]) + timedelta(days=1)
        following = {"from": after.isoformat(),
                     "to": ((after + timedelta(days=32)).replace(day=1) - timedelta(days=1)).isoformat()}

        def listed(period: dict[str, str]) -> tuple[dict[str, dict[str, str]], int]:
            """The whole list of the browsed account over the period, which the controller is left on: its
            data rows by id, each as its cells by field, and its Total in cents, nothing for an empty list."""
            c.open_home()
            c.run_action({"scope": "screen", "call": {"method": "screen.transactions", "params": period | account}})
            c.load_rest()
            block = c.screen["blocks"][0]
            names = [field["name"] for field in block["fields"]]
            rows = [(row, dict(zip(names, map(cell_text, row["cells"])))) for row in block["rows"]]
            return ({row["id"]: cells for row, cells in rows if row["kind"] == "data"},
                    next((cents(cells["amount"]) for row, cells in rows
                          if row["kind"] == "total" and cells["merchant"] == "Total"), 0))

        def spread(row: str, months: str) -> str:
            """What the form of Spread answers on the row of the list the controller is on."""
            c.move_cursor(row)
            c.run_action(next(a for a in c.screen["actions"] if a["id"] == "spread"))
            expect(c.form is not None and c.form["submit"]["method"] == "txn.spread",
                   f"Spread on a row did not open its form: {(c.message or {}).get("text")}")
            c.submit_form({"months": months})
            expect(c.form is None and (c.message or {}).get("level") == "info",
                   f"the form of Spread was not saved: {(c.message or {}).get("text")}")
            return c.message["text"]

        later = listed(following)
        before = listed(self.period)
        key = next((key for key, cells in before[0].items() if cells["kind"] == "Spend"
                    and "pending" not in cells["date"] and cents(cells["amount"]) <= -300), None)
        expect(key is not None, "the month the client browsed has no posted spend of 3.00 or more to spread")
        whole = cents(before[0][key]["amount"])
        part = -(-whole // 3)
        expect("over 3 months" in spread(key, "3"), "spreading over 3 months did not say so")
        now = listed(self.period)
        first = now[0].get(f"{key}#1", {})
        expect(key not in now[0] and first.get("amount") and cents(first["amount"]) == part
               and "part 1 of 3" in first["kind"] and now[1] - before[1] == part - whole,
               "the month of a purchase spread over 3 months does not list its first part in its place, or its "
               "total is not less by the other two")
        next_month = listed(following)
        second = next_month[0].get(f"{key}#2", {})
        expect(set(next_month[0]) - set(later[0]) == {f"{key}#2"} and cents(second["amount"]) == part
               and second["date"].endswith("2 of 3") and next_month[1] - later[1] == part,
               "the month after does not list the second part of a purchase spread over 3 months, or its total "
               "is not more by that part")
        expect(spread(f"{key}#2", "").startswith("No longer spread"), "emptying Months did not end the spread")
        expect(listed(following) == later and listed(self.period) == before,
               "with the spread ended, the two months are not as they were")

    def sends(self, file: Path) -> None:
        """Imports a file into the development core as the client does, from the dashboard."""
        c = self.asked
        c.open_home()
        c.run_action(next(a for a in c.screen["actions"] if a["id"] == "import"))
        c.submit_form({"files": [{"name": file.name, "data_b64": base64.b64encode(file.read_bytes()).decode()}]})
        expect(c.form is None and c.screen["source"]["method"] == "screen.import",
               f"importing {file.name} did not answer its report: {(c.message or {}).get("text")}")

    def of_claude(self) -> list[str]:
        """What the screen on top says of Claude."""
        from budget_tui.protocol import cell_text

        said = [[cell_text(line) for line in block["lines"]] for block in self.asked.screen["blocks"]
                if block["type"] == "text"]
        return [line for lines in said if lines[0].startswith("Claude") for line in lines]

    def rows(self, block: dict[str, Any]) -> list[dict[str, str]]:
        """The rows of a list, each cell's text by its field's name."""
        from budget_tui.protocol import cell_text

        return [{field["name"]: cell_text(cell) for field, cell in zip(block["fields"], row["cells"])}
                for row in block["rows"]]

    def uncategorized(self) -> int:
        """How many transactions the development core's dashboard counts as uncategorized, over all time."""
        from budget_tui.protocol import cell_text

        stats = [item for block in self.asks("ui.home", {})["screen"]["blocks"] if block["type"] == "stats"
                 for item in block["items"]]
        shown = next(item["value"] for item in stats if item["label"].startswith("Uncategorized, all"))
        return int(cell_text(shown).replace(",", ""))

    def run_as_claude_is(self) -> None:
        """Fails when the stand-in found fault with how the core ran it or with what it was sent."""
        refused = self.claude / fake_claude.REFUSED
        if refused.exists():
            raise Failure(f"the stand-in for claude refused: {refused.read_text(encoding="utf-8")}")

    def sent_to_claude(self, what: str) -> list[dict[str, Any]]:
        """The lines of what the stand-in's next run is sent, once it runs: the screen on top is refreshed
        until then. What it kept is taken away, so that the next call waits for the run after."""
        prompt = self.claude / fake_claude.PROMPT
        self.refreshed(prompt.exists, what)
        sent = [json.loads(line) for line in prompt.read_text(encoding="utf-8").splitlines() if line.startswith("{")]
        prompt.unlink()
        return sent

    def answers(self, answer: dict[str, Any]) -> None:
        """What the stand-in's run that waits, or its next one, answers."""
        fake_claude.keep(self.claude / fake_claude.ANSWER,
                         json.dumps({"is_error": False, "structured_output": answer}))

    def refreshed(self, until: Callable[[], bool], what: str) -> None:
        """Makes the refresh call of the screen on top, as the client does when it is due, until `until`."""
        c = self.asked
        deadline = time.monotonic() + COMMAND_TIMEOUT
        while not until():
            self.run_as_claude_is()
            expect("refresh" in c.screen, f"{what}, and the screen is refreshed no longer: it says {self.of_claude()}")
            expect(time.monotonic() < deadline, f"{what} within {COMMAND_TIMEOUT} seconds")
            time.sleep(0.1)
            c.poll()

    def claude_is_asked_after_an_import(self) -> None:
        """run-core --claude on a home of its own, where the claude on the PATH is a stand-in: the real one is
        never run. An import there leaves everything without a category, so the core asks, and its report is
        refreshed until the proposal is pushed. The answer is made from what the stand-in was sent: a rule for
        one description, a rule for another, and a category once. With the second rule not accepted and the
        rest applied, the first rule is saved and decides what the proposal said it would, the one transaction
        has its category, and the line that was not accepted wrote nothing."""
        from budget_tui import cli, controller, rpc

        self.claude = self.tmp / "claude"
        stand_in = self.claude / "bin" / "claude"
        stand_in.parent.mkdir(parents=True)
        runs = shlex.join([sys.executable, fake_claude.__file__, str(self.claude)])
        stand_in.write_text(f'#!/bin/sh\nexec {runs} "$@"\n', encoding="utf-8")
        stand_in.chmod(0o700)
        tmp = self.tmp / "claude-dev"
        tmp.mkdir()
        with (self.tmp / "run-core-claude.log").open("w", encoding="utf-8") as log:
            self.dev = subprocess.Popen(
                [REPO / "scripts" / "dev" / "run-core", "--claude"], stdin=subprocess.DEVNULL,
                stdout=subprocess.PIPE, stderr=log, text=True,
                env=env(TMPDIR=str(tmp), PATH=f"{stand_in.parent}{os.pathsep}{os.environ["PATH"]}"))
        with self.dev.stdout as out:
            said = [devcore.read_line(out, devcore.START_TIMEOUT + COMMAND_TIMEOUT)]
            # What it says it prints at once, so the rest is here, or it ended and nothing more comes.
            while said[-1] and not said[-1].startswith("Ctrl-C"):
                said.append(out.readline())
            expect(said[-1], f"run-core --claude ended after {"".join(said[:-1]).strip() or "printing nothing"}")
        expect(f"  Claude        {stand_in}\n" in said, "run-core --claude did not say that it runs the stand-in, "
               f"which is the claude on its PATH: {"".join(said)}")
        folders = devcore.running(tmp)
        expect(len(folders) == 1, f"run-core --claude has {len(folders)} folders with a running core")
        self.dev_core = devcore.core_pid(folders[0])
        config = rpc.load_config(folders[0])
        call = rpc.Client(config["url"], config["ca"], config["cert"], config["key"]).call
        client = {"client": controller.CLIENT}
        c = self.asked = controller.Controller(call)
        self.asks = lambda method, params: call(method, params | client)

        def proposed() -> tuple[list[dict[str, str]], list[dict[str, str]]]:
            rules, once = (self.rows(block) for block in c.screen["blocks"] if block["type"] == "list")
            return rules, once

        self.sends(SAMPLES[2])
        looking = self.of_claude()
        expect(looking and looking[0].startswith("Claude (opus, high) is looking at ") and "refresh" in c.screen,
               f"the report of an import that left transactions without a category says of Claude: {looking}")
        sent = self.sent_to_claude("the stand-in for claude was not run")
        expect(c.screen["source"]["method"] == "screen.import" and self.of_claude() == looking,
               "the report did not stay as it was while Claude had not answered")

        categories = [line["name"] for line in sent if line.get("kind") == "expense"]
        chosen: list[dict[str, Any]] = []
        for line in sent:
            text = line.get("description", "#").casefold()
            if "#" not in text and not any(text in other["description"].casefold()
                                           or other["description"].casefold() in text for other in chosen):
                chosen.append(line)
        expect(len(chosen) > 2 and len(categories) > 2, f"the stand-in was sent {len(categories)} categories of "
               f"spending and {len(chosen)} descriptions that differ and that the mask left whole")
        ruled, declined, once = chosen[:3]

        def rule(of: dict[str, Any], category: str) -> dict[str, Any]:
            condition = {"field": "description", "op": "contains", "value": of["description"]}
            return {"replace": None, "before": None, "why": "An invented reason.",
                    "rule": {"conditions": [condition], "category": category}}

        self.ruled = {"description": ruled["description"], "category": categories[0]}
        self.answers({"rules": [rule(ruled, categories[0]), rule(declined, categories[1])],
                      "once": [{"txn": once["n"], "category": categories[2], "why": "An invented reason."}],
                      "notes": "An invented note."})
        self.refreshed(lambda: c.screen["source"]["method"] == "screen.proposal", "the proposal was not pushed")
        rules, single = proposed()
        expect([(line["sets"], line["state"]) for line in rules] == [(name, "Accepted") for name in categories[:2]]
               and all(of["description"] in line["when"] for of, line in zip((ruled, declined), rules)),
               f"the proposal's {len(rules)} rules are not the two that were answered, both accepted")
        expect([(line["text"], line["category"], line["state"]) for line in single]
               == [(once["description"], categories[2], "Accepted")] and "An invented note." in cli.report(
                   {"screen": c.screen}), f"the proposal's {len(single)} lines of a category once are not the one "
               "that was answered, or it lacks the notes")
        changes = int(rules[0]["decides"]) + int(rules[0]["others"].split()[0].replace("—", "0"))
        expect(changes > 0, f"the proposal says its first rule changes {changes} transactions")

        c.move_cursor("3")
        c.run_action(next(a for a in c.screen["actions"] if a["id"] == "open"))
        expect(c.screen["source"]["method"] == "screen.transaction", "the line of a category once did not open "
               "its transaction")
        key = c.screen["source"]["params"]["ref"]["txn"]
        c.back()
        c.move_cursor("2")
        c.run_action(next(a for a in c.screen["actions"] if a["id"] == "accept"))
        expect([line["state"] for line in proposed()[0]] == ["Accepted", "Not accepted"],
               "the second rule was not shown as not accepted")

        before = self.uncategorized()
        c.run_action(next(a for a in c.screen["actions"] if a["id"] == "apply"))
        expect(c.form is not None and c.form["title"].startswith("Apply"), "Apply did not ask first")
        c.submit_form({})
        expect((c.message or {}).get("text") == "Wrote 1 rule and 1 category."
               and c.screen["source"]["method"] == "screen.import" and not self.of_claude(),
               f"applying did not go back to the report with what was written: {(c.message or {}).get("text")}")
        saved = [line for line in cli.report(self.asks("screen.rules", {})) if "description contains" in line]
        expect(len(saved) == 1 and ruled["description"] in saved[0] and categories[0] in saved[0],
               f"there are {len(saved)} rules after applying, or the one is not the rule that was accepted")
        got = before - self.uncategorized()
        expect(got == changes + 1, f"{got} transactions got a category, "
               f"and the proposal said its rule changes {changes}, with one more categorised once")
        shown = cli.report(self.asks("screen.transaction", {"ref": {"txn": key}}))
        expect(f"Category: {categories[2]}" in shown, f"the transaction categorised once is not in {categories[2]}")

    def claude_looks_and_asks_and_is_answered(self) -> None:
        """Another import, and the stand-in looks before it decides: its first answer asks to see what holds
        the text of the rule the step before saved, and it is run again with what that found, each decided by
        that rule. Its second answer is one question. The proposal shows it, and its first action answers it
        with the cursor left where it was, in words that hold a number. Ask again runs the stand-in a third
        time, on the model and at the effort its form chose, with the question and the answer as written, and
        the category that comes back for the question's transaction is applied."""
        from budget_tui import cli

        c = self.asked
        self.sends(SAMPLES[4])
        first = self.sent_to_claude("the stand-in for claude was not run for a second import")
        self.answers({"look": [{"text": self.ruled["description"], "months": 120}]})
        second = self.sent_to_claude("the stand-in was not run again after it asked to see more")
        looked = [line for line in second if "looked_for" in line]
        found = [line for line in second if "decided" in line]
        expect(len(looked) == 1 and 0 < len(found) == looked[0].get("shown", looked[0]["found"])
               and all(line["decided"].startswith("rule ") and line.get("category") == self.ruled["category"]
                       for line in found),
               f"after a look the stand-in was sent {len(looked)} looks and {len(found)} transactions found, or "
               "one of them is not decided by the rule that was saved")
        asked = [line for line in first if "n" in line and "description" in line]
        expect(asked and asked == [line for line in second if "n" in line and "description" in line],
               "the stand-in's second run was not asked about the transactions of its first")
        c.open_home()
        expect(" earlier " in self.of_claude()[0], "the dashboard does not say that Claude looks at earlier "
               f"transactions it asked for: {len(self.of_claude())} lines of Claude")

        question = "An invented question?"
        self.answers({"rules": [], "once": [], "questions": [{"txns": [asked[0]["n"]], "question": question}],
                      "notes": ""})
        self.refreshed(lambda: c.screen["source"]["method"] == "screen.proposal",
                       "the proposal with a question was not pushed")
        lists = [block for block in c.screen["blocks"] if block["type"] == "list"]
        expect(len(lists) == 1 and [row["ref"].get("question") for row in lists[0]["rows"]] == [1]
               and question in cli.report({"screen": c.screen}),
               f"the proposal has {len(lists)} lists, or not the question with its one transaction")
        first = c.screen["actions"][0]
        expect((first["id"], first["scope"]) == ("answer", "screen"),
               f"the proposal's first action is {first["id"]}, not the one that answers a question")
        c.run_action(first)
        expect(c.form is not None and c.form["title"].startswith("Answer"),
               "the action that answers a question did not open its form")
        answer = "An invented answer, 2 words."
        c.submit_form({"category": "", "as": "once", "answer": answer})
        expect(c.form is None and any(answer in line for line in cli.report({"screen": c.screen})),
               f"the answer does not wait under its question: {(c.message or {}).get("text")}")

        c.run_action(next(a for a in c.screen["actions"] if a["id"] == "ask"))
        held = {field["name"]: field.get("value") for field in (c.form or {}).get("fields", [])}
        expect(held == {"model": "opus", "effort": "high", "timeout_seconds": "600"},
               f"Ask again is not a form that holds the model, the effort and the time limit of core.yaml: {held}")
        c.submit_form({"model": "sonnet", "effort": "low", "timeout_seconds": "900"})
        third = self.sent_to_claude("the stand-in was not run when it was asked again")
        run = json.loads((self.claude / fake_claude.RUN).read_text(encoding="utf-8"))
        expect((run["model"], run["effort"]) == ("sonnet", "low") and "(sonnet, low)" in self.of_claude()[0],
               f"the stand-in was run with {run["model"]} and {run["effort"]}, not with what the form chose, "
               f"or the proposal does not say so: {self.of_claude()}")
        about = [line["description"] for line in third if "n" in line and "description" in line]
        expect([line for line in third if "question" in line] == [{"txns": [1], "question": question, "answer": answer}]
               and about == [asked[0]["description"]],
               f"asked again, the stand-in was sent {len(about)} transactions, or not the question with its "
               "transaction and the answer as it was written")
        category = next(line["name"] for line in third if line.get("kind") == "expense")
        self.answers({"rules": [], "once": [{"txn": 1, "category": category, "why": "An invented reason."}],
                      "questions": [], "notes": ""})
        self.refreshed(lambda: "refresh" not in c.screen, "the proposal did not say that Claude had answered again")
        lists = [block for block in c.screen["blocks"] if block["type"] == "list"]
        expect(len(lists) == 1 and [(line["category"], line["state"]) for line in self.rows(lists[0])]
               == [(category, "Accepted")] and question not in cli.report({"screen": c.screen}),
               f"what came back did not take the question's place: the proposal has {len(lists)} lists")
        c.move_cursor(lists[0]["rows"][0]["id"])
        c.run_action(next(a for a in c.screen["actions"] if a["id"] == "open"))
        key = c.screen["source"]["params"]["ref"]["txn"]
        c.back()
        c.run_action(next(a for a in c.screen["actions"] if a["id"] == "apply"))
        c.submit_form({})
        expect((c.message or {}).get("text") == "Wrote 1 category." and not self.of_claude()
               and c.screen["source"]["method"] != "screen.proposal",
               f"applying what came back said: {(c.message or {}).get("text")}")
        shown = cli.report(self.asks("screen.transaction", {"ref": {"txn": key}}))
        expect(f"Category: {category}" in shown, f"the transaction that was asked about is not in {category}")

    def claude_reviews_the_rules(self) -> None:
        """A second rule is saved that says less than the first: the same category for what starts with the
        text the first looks for anywhere. A review of everything is asked for from the rules screen, on
        another model and at another effort, which is what the stand-in is run with. It is sent both rules by
        number and answers with one suggestion: one rule in place of the two. The review is pushed with
        nothing accepted and says that no category would change. Accepted and applied, the one rule is there
        with Claude's reason as its note and decides what the two decided, and as many transactions are
        uncategorized as before."""
        c = self.asked
        description, category = self.ruled["description"], self.ruled["category"]

        def rules() -> list[dict[str, str]]:
            expect(c.screen["source"]["method"] == "screen.rules", "the screen on top is not the rules: "
                   f"{c.screen["source"]["method"]} says {(c.message or {}).get("text")}")
            return self.rows(next(block for block in c.screen["blocks"] if block["type"] == "list"))

        def act(action: str) -> None:
            expect(c.run_action(next(a for a in c.screen["actions"] if a["id"] == action)),
                   f"{action} does not apply on {c.screen["source"]["method"]}")

        c.open_home()
        act("rules")
        act("new")
        chosen = next(option["value"] for field in c.form["fields"] if field["name"] == "category"
                      for option in field["options"] if option["label"] == category)
        c.submit_form({"field1": "description", "op1": "starts_with", "value1": description, "category": chosen})
        act("save")
        saved = rules()
        expect(len(saved) == 2 and all(line["sets"] == category for line in saved),
               f"there are {len(saved)} rules after one more was saved, or they do not set the same category")
        decided = sum(int(line["decides"].replace(",", "")) for line in saved)
        uncategorized = self.uncategorized()

        act("review")
        held = {field["name"]: field.get("value") for field in (c.form or {}).get("fields", [])}
        expect(held == {"months": "12", "model": "sonnet", "effort": "low", "timeout_seconds": "900"},
               f"the review's form does not hold a year and what was chosen last: {held}")
        c.submit_form({"months": "all", "model": "opus", "effort": "medium"})
        sent = self.sent_to_claude("the stand-in for claude was not run for a review")
        run = json.loads((self.claude / fake_claude.RUN).read_text(encoding="utf-8"))
        expect((run["model"], run["effort"]) == ("opus", "medium")
               and self.of_claude()[0].startswith("Claude (opus, medium) is reviewing 2 rules against "),
               f"the stand-in was run with {run["model"]} and {run["effort"]}, not with what the form chose, or "
               f"the rules screen does not say so: {self.of_claude()}")
        numbered = [line for line in sent if "conditions" in line]
        looked_at = [line for line in sent if "decided" in line]
        expect([line["n"] for line in numbered] == [1, 2] and all(line["category"] == category for line in numbered)
               and sum(line["decides"] for line in numbered) == decided
               == sum(line["decided"].startswith("rule ") for line in looked_at),
               f"for a review the stand-in was sent {len(numbered)} rules and {len(looked_at)} transactions, and "
               f"not the two rules with the {decided} transactions they decide")

        merged = {"conditions": [{"field": "description", "op": "contains", "value": description}],
                  "category": category}
        self.answers({"suggestions": [{"remove": [1, 2], "add": [{"before": 1, "rule": merged}],
                                       "why": "An invented reason."}], "notes": "An invented note."})
        self.refreshed(lambda: c.screen["source"]["method"] == "screen.review", "the review was not pushed")
        block = next(block for block in c.screen["blocks"] if block["type"] == "list")
        suggested = [(line["change"], line["state"], line["categories"]) for line in self.rows(block)]
        expect(suggested == [("Merge 2 rules into one", "Not accepted", "0")],
               f"the review is not the one suggestion, not accepted, that changes no category: {suggested}")
        expect(not any(a["id"] == "apply" for a in c.screen["actions"]), "a review can be applied with nothing "
               "accepted")
        c.move_cursor(block["rows"][0]["id"])
        act("accept")
        act("apply")
        expect(c.form is not None and c.form["title"].startswith("Apply"), "applying a review did not ask first")
        c.submit_form({})
        expect((c.message or {}).get("text") == "2 rules removed, 1 rule added. No transaction changed.",
               f"applying the review said: {(c.message or {}).get("text")}")
        left = rules()
        expect(len(left) == 1 and description in left[0]["when"] and "contains" in left[0]["when"]
               and left[0]["sets"] == category and left[0]["note"] == "Suggested by Claude: An invented reason."
               and not self.of_claude(),
               f"after the review was applied there are {len(left)} rules, or the one is not the rule suggested")
        now = int(left[0]["decides"].replace(",", ""))
        expect(now == decided and self.uncategorized() == uncategorized,
               f"the one rule decides {now} transactions where the two decided {decided}, or "
               f"{self.uncategorized()} are uncategorized where {uncategorized} were: a category changed")

    def a_claude_that_fails_is_said(self) -> None:
        """The stand-in ends with an error now. The report of the next import says that Claude could not be
        asked and why, and so does the dashboard, which can clear it. Then the stand-in waits for an answer
        that never comes, and Ctrl-C while the core asks it about a third import: run-core and its core are
        gone, and so are the stand-in's process and the folder the core ran it in. The stand-in never found
        fault with how it was run."""
        c = self.asked
        (self.claude / fake_claude.FAILS).touch()
        self.sends(SAMPLES[6])
        self.refreshed(lambda: "refresh" not in c.screen, "the report did not say that Claude failed")
        for where in ("the report", "the dashboard"):
            said = self.of_claude()
            expect(len(said) == 1 and said[0].startswith("Claude could not be asked.") and "exit status 3" in said[0],
                   f"{where} says of a claude that ended with an error: {said}")
            c.open_home()
        expect(any(a["id"] == "dismiss" for a in c.screen["actions"]), "the dashboard cannot clear the failure")

        run = self.claude / fake_claude.RUN
        for left in (fake_claude.FAILS, fake_claude.RUN):
            (self.claude / left).unlink()
        self.sends(SAMPLES[0])
        self.refreshed(run.exists, "the stand-in for claude was not run for a third import")
        asked = json.loads(run.read_text(encoding="utf-8"))
        folder = Path(asked["folder"]).parent
        expect(alive(asked["pid"]) and folder.name.startswith("budget-claude-") and folder.is_dir()
               and (asked["model"], asked["effort"]) == ("opus", "medium")
               and self.of_claude()[0].startswith("Claude (opus, medium) is looking at "),
               "the stand-in is not being asked, or not with what was chosen last, which an import that "
               f"chooses nothing keeps: the report says {self.of_claude()}")

        self.dev.send_signal(signal.SIGINT)
        try:
            status = self.dev.wait(devcore.GRACE + 10)
        except subprocess.TimeoutExpired:
            raise Failure("run-core --claude was still running after Ctrl-C") from None
        expect(status == 0 and not alive(self.dev_core) and not any((self.tmp / "claude-dev").iterdir()),
               f"run-core --claude exited {status} after Ctrl-C, or left its core or its temporary folder")
        gone = time.monotonic() + 2  # a killed process is there until its parent, or the system, collects it
        while alive(asked["pid"]) and time.monotonic() < gone:
            time.sleep(0.05)
        expect(not alive(asked["pid"]) and not folder.exists(), "a core stopped while it asked left "
               f"{"the stand-in running" if alive(asked["pid"]) else "the folder it ran the stand-in in"}")
        self.run_as_claude_is()

    def the_page_is_served(self) -> None:
        """The web client (10 §6): the page and every file it names, and every module those import, come from
        the core to the client certificate with the right type; and the core refuses a call that a browser
        would make for a page of another site, while one from its own page is answered."""
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.minimum_version = ssl.TLSVersion.TLSv1_3
        context.load_verify_locations(self.pki / "ca.pem")
        context.load_cert_chain(self.pki / "clients" / f"{CLIENT}.pem", self.pki / "clients" / f"{CLIENT}.key.pem")
        origin = f"https://{devcore.HOST}:{self.core.port}"

        def ask(method: str, path: str, body: bytes | None = None, **headers: str) -> tuple[int, str, str]:
            conn = http.client.HTTPSConnection(devcore.HOST, self.core.port, timeout=10, context=context)
            try:
                conn.request(method, path, body, headers)
                answer = conn.getresponse()
                kind = answer.getheader("Content-Type", "")
                expect(method != "GET" or answer.status != 200 or "default-src 'none'" in answer.getheader(
                    "Content-Security-Policy", ""), f"GET {path} came without a content security policy")
                return answer.status, kind, answer.read().decode("utf-8", "replace")
            finally:
                conn.close()

        status, kind, page = ask("GET", "/")
        expect((status, kind) == (200, WEB_TYPES["html"]), f"GET / answered {status} {kind}")
        named = WEB_NAMED.findall(page)
        expect({"/web/main.js", "/web/app.css"} <= set(named), f"the page names only {named}")
        fetched: set[str] = set()
        while named:
            path = named.pop()
            if path in fetched:
                continue
            fetched.add(path)
            status, kind, text = ask("GET", path)
            expect((status, kind) == (200, WEB_TYPES.get(path.rpartition(".")[2])),
                   f"GET {path}, which the page needs, answered {status} {kind}")
            if path.endswith(".js"):
                named += [f"/web/{name}" for name in WEB_IMPORTED.findall(text)]
        expect(len(fetched) >= 9, f"the page and its modules name only {sorted(fetched)}")

        hello = b'{"jsonrpc": "2.0", "id": 1, "method": "system.hello", "params": {}}'
        json_type = {"Content-Type": "application/json"}
        status, _, _ = ask("POST", "/rpc", hello, **json_type, Origin="https://another.example")
        expect(status == 403, f"a call made for another site's page answered {status}")
        status, _, answer = ask("POST", "/rpc", hello, **json_type, Origin=origin)
        expect(status == 200 and "core_version" in answer, f"a call from the core's own page answered {status}")

    def strangers_are_refused(self) -> None:
        from budget_tui import rpc

        other = self.tmp / "other-pki"
        devcore.make_pki(other, CLIENT, server=False)
        stranger = rpc.Client(self.core.url, self.pki / "ca.pem", other / "clients" / f"{CLIENT}.pem",
                              other / "clients" / f"{CLIENT}.key.pem", timeout=10)
        try:
            stranger.call("system.hello", {})
        except rpc.TransportError as e:
            # Refused in the handshake or by closing the connection, and not for a reason of the client's own.
            expect(isinstance(e.__cause__, ssl.SSLError | ConnectionError),
                   f"the client with another CA's certificate never reached the core: {e}")
        else:
            raise Failure("the core answered a client whose certificate another CA signed")

        plain = http.client.HTTPConnection("127.0.0.1", self.core.port, timeout=10)
        try:
            plain.request("POST", "/rpc", b'{"jsonrpc": "2.0", "id": 1, "method": "system.hello", "params": {}}',
                          {"Content-Type": "application/json"})
            answer = plain.getresponse()
        except (OSError, http.client.HTTPException):
            pass
        else:
            raise Failure(f"the core answered plain HTTP with status {answer.status}")
        finally:
            plain.close()

        done = command(self.budget, "--version")
        expect(f"core {self.core.version}" in done.stdout.splitlines(),
               "the core stopped answering its own client after refusing the others")

    def core_stops_cleanly(self) -> None:
        status = self.core.stop()
        expect(status == 128 + signal.SIGTERM, "the core did not stop in order within its grace period after "
               f"SIGTERM (exit status {status})")
        month, account, shown = self.month
        with self.closed_database() as db:
            (health,), = db.execute("PRAGMA integrity_check")
            (self.transactions,), = db.execute("SELECT COUNT(*) FROM txn_current")
            (in_month,), = db.execute("SELECT COUNT(*) FROM txn_current WHERE account_id = ? AND date LIKE ?",
                                      (account, f"{month}-%"))
        expect(health == "ok", "the database fails SQLite's integrity check after the stop")
        expect(in_month == shown, f"the database holds {in_month} transactions for {account} in {month}, "
               f"and the client was shown {shown}")

    def closed_database(self) -> contextlib.closing[sqlite3.Connection]:
        """The home's database, read-only, once it is seen that the core that stopped closed it."""
        database = self.home / "budget.sqlite3"
        left = sorted(path.name for path in self.home.glob(f"{database.name}-*"))
        expect(not left, f"the core left {", ".join(left)} beside its database: it was not closed")
        # immutable: nothing else has the file open now, and without it SQLite wants to create the files that
        # go with write-ahead logging, which read-only forbids.
        return contextlib.closing(sqlite3.connect(f"{database.as_uri()}?mode=ro&immutable=1", uri=True))

    def development_scripts_run(self) -> None:
        """run-core with a temporary folder of its own, on the home the first core left; run-tui against it;
        Ctrl-C. The temporary folder and the process are gone, the home is as it was."""
        run_core, run_tui = REPO / "scripts" / "dev" / "run-core", REPO / "scripts" / "dev" / "run-tui"
        tmp = self.tmp / "dev"
        tmp.mkdir()
        tmpdir = {"TMPDIR": str(tmp)}

        repository = self.tmp / "repository"
        (repository / ".git").mkdir(parents=True)
        refused = command(run_core, "--home", repository / "home", **tmpdir)
        expect(refused.returncode == 2 and "inside the git working tree" in refused.stderr
               and not (repository / "home").exists(), "run-core did not refuse a home inside a git tree")
        real = self.tmp / "real-home"
        real.mkdir()
        shutil.copy(devcore.STARTER_CONFIG, real / "core.yaml")
        refused = command(run_core, "--home", real, **tmpdir)
        expect(refused.returncode == 2 and "not the home of a development core" in refused.stderr
               and (real / "core.yaml").read_bytes() == devcore.STARTER_CONFIG.read_bytes()
               and not any(tmp.iterdir()), "run-core did not leave alone a home that listens beyond loopback")

        # The home is the user's: its core.yaml keeps what they wrote, apart from the port and the program that
        # is Claude, which is the one BUDGET_CLAUDE names: the stand-in.
        config = self.home / "core.yaml"
        ours = config.read_text(encoding="utf-8") + "# a line of the user's\n"
        config.write_text(ours.replace("port: 0}", "port: 1}"), encoding="utf-8")
        refused = command(run_core, "--home", self.home, BUDGET_CLAUDE=str(self.claude / "no-program"), **tmpdir)
        expect(refused.returncode == 2 and "not a program" in refused.stderr and not any(tmp.iterdir())
               and "port: 1}" in config.read_text(encoding="utf-8"),
               "run-core did not refuse a BUDGET_CLAUDE that is no program, or wrote something all the same")
        stand_in = self.claude / "bin" / "claude"
        with (self.tmp / "run-core.log").open("w", encoding="utf-8") as log:
            self.dev = subprocess.Popen([run_core, "--home", self.home], stdin=subprocess.DEVNULL,
                                        stdout=subprocess.PIPE, stderr=log, text=True,
                                        env=env(BUDGET_CLAUDE=str(stand_in), **tmpdir))
        with self.dev.stdout as out:
            line = devcore.read_line(out, devcore.START_TIMEOUT + COMMAND_TIMEOUT)
        expect(line and " is running at https://localhost:" in line, "run-core did not print its core's address")
        expect(config.read_text(encoding="utf-8") == f"{ours}{devcore.assistant(stand_in)}\n",
               "run-core changed more of core.yaml than its port and its assistant entry")
        folders = devcore.running(tmp)
        expect(len(folders) == 1, f"run-core has {len(folders)} folders with a running core in its TMPDIR")
        self.dev_core = devcore.core_pid(folders[0])

        done = command(run_tui, "--version", **tmpdir)
        expect(done.returncode == 0 and f"core {self.core.version}" in done.stdout.splitlines(),
               f"'run-tui --version' exited {done.returncode} without the core's version: {done.stderr.strip()}")

        self.dev.send_signal(signal.SIGINT)
        try:
            status = self.dev.wait(devcore.GRACE + 10)
        except subprocess.TimeoutExpired:
            raise Failure("run-core was still running after Ctrl-C") from None
        expect(status == 0, f"run-core exited with status {status} after Ctrl-C")
        expect(not alive(self.dev_core), "run-core left its core running")
        left = sorted(path.name for path in tmp.iterdir())
        expect(not left, f"run-core left {", ".join(left)} in its temporary folder")
        with self.closed_database() as db:
            (transactions,), = db.execute("SELECT COUNT(*) FROM txn_current")
        expect(transactions == self.transactions, f"the home run-core was given held {self.transactions} "
               f"transactions before it ran and {transactions} after")
        devcore.write_config(self.home, 0)
        expect(config.read_text(encoding="utf-8") == ours, "without --claude and BUDGET_CLAUDE the assistant "
               "entry that run-core wrote is not taken out again, or more than it is")
        done = command(run_tui, "--version", **tmpdir)
        expect(done.returncode == 2 and "no development core is running" in done.stderr,
               "run-tui did not say that no development core is running")


    def a_trial_core_runs_with_given_certificates(self) -> None:
        """run-core --pki, --client and --lan (the core the web client is first tried on). The PKI folder given
        is used where it is and left byte for byte as it was. Nothing here listens beyond loopback: what --lan
        writes and prints is read, and a core told to listen that way is one that stops before it listens."""
        run_core, run_tui = REPO / "scripts" / "dev" / "run-core", REPO / "scripts" / "dev" / "run-tui"
        tmp = self.tmp / "trial"
        tmp.mkdir()
        tmpdir = {"TMPDIR": str(tmp)}
        pki, home = self.tmp / "trial-pki", self.tmp / "trial-home"
        devcore.make_pki(pki, TRIAL, names=("trial-mac.local", devcore.HOST, "always-on.local"))

        def held() -> dict[str, bytes]:
            return {str(file.relative_to(pki)): file.read_bytes() for file in pki.rglob("*") if file.is_file()}

        before = held()
        for args, why in (
                (["--lan"], "--lan needs --pki <folder>"),
                (["--client", TRIAL], "--client names a client certificate of the folder --pki gives"),
                (["--pki", pki], f"--pki needs --client <name>: the client certificate of {pki} that run-tui uses. "
                                 f"It has: {TRIAL}."),
                (["--pki", pki, "--client", CLIENT], f"has no certificate and key for '{CLIENT}'. It has: {TRIAL}."),
                (["--pki", self.pki, "--client", CLIENT, "--lan"], f"carries no name but {devcore.HOST}"),
                (["--pki", self.tmp / "no-pki", "--client", TRIAL], "has no ca.pem, server.p12, server.pem")):
            refused = command(run_core, "--home", home, *args, **tmpdir)
            expect(refused.returncode == 2 and why in refused.stderr and not any(tmp.iterdir()) and not home.exists(),
                   f"run-core {" ".join(map(str, args))} exited {refused.returncode} and said: "
                   f"{refused.stderr.strip()}")

        with (self.tmp / "trial-core.log").open("w", encoding="utf-8") as log:
            self.dev = subprocess.Popen([run_core, "--home", home, "--pki", pki, "--client", TRIAL],
                                        stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=log, text=True,
                                        env=env(**tmpdir))
        with self.dev.stdout as out:
            said = [devcore.read_line(out, devcore.START_TIMEOUT + COMMAND_TIMEOUT) or ""]
            while said[-1] and not said[-1].startswith("Ctrl-C stops the core"):
                said.append(out.readline())
        expect(f" is running at https://{devcore.HOST}:" in said[0]
               and f"  certificates  {pki}  (yours: nothing in it is changed)\n" in said
               and not any("Safari" in line for line in said), f"run-core --pki printed: {"".join(said)}")
        folders = devcore.running(tmp)
        expect(len(folders) == 1, f"run-core --pki has {len(folders)} folders with a running core in its TMPDIR")
        self.dev_core = devcore.core_pid(folders[0])
        kept = sorted(str(file.relative_to(folders[0])) for file in folders[0].rglob("*"))
        expect(kept == [devcore.CLIENT_CONFIG, devcore.PID_FILE],
               f"run-core --pki has more in its temporary folder than run-tui needs: {kept}")
        done = command(run_tui, "--version", **tmpdir)
        expect(done.returncode == 0 and f"core {self.core.version}" in done.stdout.splitlines(),
               f"'run-tui --version' with the given client certificate exited {done.returncode}: "
               f"{done.stderr.strip()}")
        self.dev.send_signal(signal.SIGINT)
        try:
            status = self.dev.wait(devcore.GRACE + 10)
        except subprocess.TimeoutExpired:
            raise Failure("run-core --pki was still running after Ctrl-C") from None
        expect(status == 0 and not alive(self.dev_core) and not any(tmp.iterdir()),
               f"run-core --pki exited {status} after Ctrl-C, or left its core or its temporary folder")

        # --lan. The home says loopback whenever no core runs from it, which is how a development core's home
        # is told from a real one's: so the same home runs with --lan and without, one after the other, and
        # while its entry says anything else it is refused as a real core's is.
        config = home / "core.yaml"
        rest = config.read_text(encoding="utf-8")
        expect(f"listen: {{host: {devcore.LOOPBACK}, port: 0}}" in rest, "the trial home does not rest on loopback")
        devcore.write_config(home, 8443, host=devcore.EVERYWHERE)
        lan = config.read_text(encoding="utf-8")
        expect(lan == rest.replace(f"host: {devcore.LOOPBACK}, port: 0", f"host: {devcore.EVERYWHERE}, port: 8443"),
               "what --lan writes into core.yaml is not the listen entry alone")
        refused = command(run_core, "--home", home, **tmpdir)
        expect(refused.returncode == 2 and "not the home of a development core" in refused.stderr
               and config.read_text(encoding="utf-8") == lan and not any(tmp.iterdir()),
               "run-core did not leave alone a home that says to listen beyond loopback")
        devcore.rest_on_loopback(home)
        expect(config.read_text(encoding="utf-8") == rest.replace("port: 0", "port: 8443"),
               "the listen entry is not put back on loopback with the rest of core.yaml as it was")
        # The whole of a --lan run but the listening: this core.yaml stops the core before it opens its port.
        config.write_text(rest + "no_such_entry: 1\n", encoding="utf-8")
        stopped = command(run_core, "--home", home, "--pki", pki, "--client", TRIAL, "--lan", "--port", "8443",
                          **tmpdir)
        expect(stopped.returncode == 1 and "the core did not start" in stopped.stderr
               and "unknown key 'no_such_entry'" in stopped.stderr and not any(tmp.iterdir())
               and config.read_text(encoding="utf-8") == rest.replace("port: 0", "port: 8443") + "no_such_entry: 1\n",
               f"a --lan run whose core stops did not put the home back on loopback: exit {stopped.returncode}, "
               f"{stopped.stderr.strip()[-300:]}")
        config.write_text(rest.replace("port: 0", "port: 8443"), encoding="utf-8")
        devcore.write_config(home, 0)  # what run-core does first, and refuses a home with
        expect(config.read_text(encoding="utf-8") == rest,
               "after a --lan run the same home is not as a run without --lan left it")

        found = devcore.certificates(pki, TRIAL, lan=True)
        expect(found.name == devcore.HOST and found.for_safari(8443, True)[:2] == [
            "  Safari        https://trial-mac.local:8443/", "  Safari        https://always-on.local:8443/"]
               and "--port says" in found.for_safari(8443, True)[-1]
               and "--port <n> fixes it" in found.for_safari(50001, False)[-1],
               f"what --lan prints for Safari: {found.for_safari(8443, True)}")
        expect(held() == before, "run-core changed the PKI folder it was given")


def main(argv: Sequence[str]) -> int:
    return steps.main("e2e", "The end-to-end test.", EndToEnd, argv)


if __name__ == "__main__":
    run("e2e", main)
