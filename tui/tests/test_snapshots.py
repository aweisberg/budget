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

"""Every golden screen and form that a client of the terminal's size is sent, drawn at 140 columns and compared
with committed text. So are a short terminal and a transactions screen made longer than the terminal, after
the keys that scroll them, and a screen after a key whose action the core answers with another golden result.

BUDGET_UPDATE_SNAPSHOTS=1 rewrites the files instead (scripts/dev/update-snapshots)."""

import copy
import json
import os
import tempfile
import unittest
from collections.abc import Sequence
from pathlib import Path

from budget_tui.app import App
from budget_tui.protocol import Params, UiResult
from budget_tui.term import Keystroke, MemoryTerm
from tests.support import drawable, golden, golden_pages

SNAPSHOTS = Path(__file__).resolve().parent / "snapshots"
UPDATE = os.environ.get("BUDGET_UPDATE_SNAPSHOTS") == "1"
NARROWER = {"compact", "regular"}  # a case of these sizes is also on file as `wide`, which is what the client asks for
ROWS = 24
# name: (golden file, rows, keys)
EXTRA = {"screen.transactions.wide.scrolled": ("screen.transactions.wide.response.json", 12, ["end"]),
         # The dashboard's help is taller than the terminal: G scrolls it to its last line.
         "ui.home.wide.help.end": ("ui.home.wide.response.json", ROWS, ["?", "G"]),
         # A first page in a terminal too short to come near its end: nothing is fetched yet.
         "rule.preview.many.first-page": ("rule.preview.many.response.json", 8, []),
         # End fetches what is left, which is the one page on file, and goes to its last row.
         "screen.rule.paged.end": ("screen.rule.paged.response.json", 10, ["end"]),
         # What would be left without the what-ifs is below the budgets, which fill a terminal this short: End
         # goes to the last budget, and again scrolls on to what follows.
         "screen.budget.what-if.wide.below": ("screen.budget.what-if.wide.response.json", 14, ["end", "end"]),
         # A question about more transactions than it lists: Down goes from the suggestions into the question,
         # and the row that counts the rest is under the last transaction it lists.
         "screen.proposal.questions.wide.more": ("screen.proposal.questions.wide.response.json", ROWS,
                                                 ["down"] * 7)}
# name: (golden screen, key, the golden answer to that key's action). The screen is the only one on the stack,
# so an answer of pop leaves it there, loaded again, under the answer's message.
ANSWERED = {"config.apply.applied": ("config.apply.changes.wide.response.json", "y",
                                     "config.apply.applied.response.json"),
            "import.reparse.reparsed": ("screen.imports.reparsed.response.json", "R",
                                        "import.reparse.done.response.json"),
            "txn.whatif.marked": ("screen.transactions.what-if.wide.response.json", "w", "txn.whatif.response.json")}
# The golden transactions screen with its rows three times over, after these keys.
LONG = "screen.transactions.wide.response.json"
LONG_KEYS = {"screen.transactions.long.top": [], "screen.transactions.long.middle": ["pagedown"],
             "screen.transactions.long.end": ["end"]}


def lengthened(result: UiResult, times: int = 3) -> UiResult:
    """The screen with the data rows of its list repeated, each under an id of its own, before the total."""
    result = copy.deepcopy(result)
    block = result["screen"]["blocks"][0]
    data = [row for row in block["rows"] if row["kind"] == "data"]
    block["rows"] = ([row | {"id": f"{row["id"]}-{n}"} for n in range(times) for row in data]
                     + [row for row in block["rows"] if row["kind"] != "data"])
    return result


# The golden answer to each `more` call on file, by the call as JSON.
PAGES = {json.dumps([request["method"], request["params"]], sort_keys=True): answer
         for _, request, answer in golden_pages()}
NO_ROWS: UiResult = {"nav": "none", "rows": {"rows": []}}


def draw(folder: str, result: UiResult, rows: int = ROWS, keys: Sequence[Keystroke] = (),
         answer: UiResult | None = None) -> MemoryTerm:
    """The terminal after the keys. Every call is answered with `result`, but for the first after the home
    screen is loaded when there is an `answer`: that is the call of the key's action. A `more` call is answered
    with its golden answer where it is on file, and else with no rows, which ends the list there. `folder` is
    where the client would save a download."""
    term = MemoryTerm(rows=rows, keys=keys)
    answers = [result, answer] if answer is not None else []

    def call(method: str, params: Params) -> UiResult:
        if method.endswith(".more"):
            return copy.deepcopy(PAGES.get(json.dumps([method, params], sort_keys=True), NO_ROWS))
        return copy.deepcopy(answers.pop(0) if answers else result)

    App(call, term, folder=folder).run()
    return term


def framed(term: MemoryTerm) -> list[str]:
    edge = "+" + "-" * term.columns + "+"
    return [f"{term.columns} x {term.rows}", edge, *(f"|{line}|" for line in term.lines), edge, ""]


def snapshots(folder: str) -> dict[str, str]:
    """Snapshot name to the text of its file, drawn by clients that save into `folder`."""
    out = {}
    for name, result in drawable():
        if not NARROWER & {*name.split(".")}:
            out[name.removesuffix(".response.json")] = "\n".join([f"golden: {name}", "", *framed(draw(folder, result))])
    for name, (file, rows, keys) in EXTRA.items():
        out[name] = "\n".join([f"golden: {file}, keys: {" ".join(keys)}", "",
                               *framed(draw(folder, golden(file), rows, keys))])
    for name, (file, key, answered) in ANSWERED.items():
        out[name] = "\n".join([f"golden: {file}, key: {key}, answered with {answered}", "",
                               *framed(draw(folder, golden(file), keys=[key], answer=golden(answered)))])
    long = lengthened(golden(LONG))
    for name, keys in LONG_KEYS.items():
        out[name] = "\n".join([f"golden: {LONG} with its rows three times over, keys: {" ".join(keys) or "none"}",
                               "", *framed(draw(folder, long, keys=keys))])
    return out


class SnapshotTest(unittest.TestCase):
    maxDiff = None

    def test_snapshots(self) -> None:
        expected = snapshots(self.enterContext(tempfile.TemporaryDirectory(prefix="budget-tui-snap-")))
        self.assertGreater(len(expected), 40)
        if UPDATE:
            SNAPSHOTS.mkdir(exist_ok=True)
            for old in SNAPSHOTS.glob("*.txt"):
                if old.stem not in expected:
                    old.unlink()
            for name, text in expected.items():
                (SNAPSHOTS / f"{name}.txt").write_text(text, encoding="utf-8")
        self.assertEqual(sorted(p.stem for p in SNAPSHOTS.glob("*.txt")), sorted(expected))
        for name, text in expected.items():
            with self.subTest(name):
                self.assertEqual((SNAPSHOTS / (name + ".txt")).read_text(encoding="utf-8"), text)


if __name__ == "__main__":
    unittest.main()
