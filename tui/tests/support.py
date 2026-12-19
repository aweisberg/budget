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

"""What the client's tests share: the golden answers of the protocol, a scripted core, and builders of what a
core sends."""

import atexit
import copy
import functools
import json
import shutil
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Callable, Iterable, Iterator
from dataclasses import dataclass
from pathlib import Path
from typing import Self

from budget_tui import controller
from budget_tui.protocol import Action, Block, Call, Json, ListBlock, Message, Params, Row, Screen, UiResult

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO / "scripts" / "lib"))  # the scripts make certificates the same way
import devcore  # noqa: E402
from common import Failure  # noqa: E402

GOLDEN = REPO / "protocol" / "golden"
OPENSSL = Path("/usr/bin/openssl")
CLIENT = controller.CLIENT

# What a scripted core does with a call: a result, an exception to raise, or a function of the params.
type Answer = Json | Exception | Callable[[Params], Json]


def golden(name: str) -> Json:
    """The result of the golden answer in the file of that name."""
    return json.loads((GOLDEN / name).read_text(encoding="utf-8"))["result"]


def goldens() -> Iterator[tuple[str, UiResult]]:
    """Every golden answer that is a UiResult, under its file name."""
    for path in sorted(GOLDEN.glob("*.response.json")):
        match json.loads(path.read_text(encoding="utf-8")).get("result"):
            case {"nav": _} as result:
                yield path.name, result


def drawable() -> Iterator[tuple[str, UiResult]]:
    """The golden results with something to draw: a screen or a form."""
    return ((name, result) for name, result in goldens() if "screen" in result or "form" in result)


def golden_pages() -> Iterator[tuple[str, Json, UiResult]]:
    """Each `more` call on file: the name of its file, the request, and the result of its golden answer."""
    for path in sorted(GOLDEN.glob("*.more.request.json")):
        request = json.loads(path.read_text(encoding="utf-8"))
        yield path.name, request, golden(path.name.replace(".request.", ".response."))


@dataclass(frozen=True, slots=True)
class Pki:
    """What scripts/pki made: a folder with a CA, a server certificate for localhost and the certificate of the
    one client it lists; that server's key, taken out of its keystore; and the CA of another PKI."""

    folder: Path
    client: str
    server_key: Path
    other_ca: Path

    @property
    def ca(self) -> Path:
        return self.folder / "ca.pem"

    @property
    def server_cert(self) -> Path:
        return self.folder / "server.pem"

    @property
    def cert(self) -> Path:
        return self.folder / "clients" / f"{self.client}.pem"

    @property
    def key(self) -> Path:
        return self.folder / "clients" / f"{self.client}.key.pem"


@functools.cache
def pki() -> Pki:
    """The certificates of this test run, made on first use. The tests that need them are skipped when a tool
    that makes them is missing. A test that changes the folder works on a copy."""
    if not OPENSSL.exists():
        raise unittest.SkipTest(f"{OPENSSL} not found, needed to unpack server.p12")
    tmp = Path(tempfile.mkdtemp(prefix="budget-tui-pki-"))
    atexit.register(shutil.rmtree, tmp, ignore_errors=True)
    made = Pki(folder=tmp / "pki", client="tui-test", server_key=tmp / "server.key.pem",
               other_ca=tmp / "other" / "ca.pem")
    try:
        devcore.make_pki(made.folder, made.client)
        devcore.pki(made.other_ca.parent, "init")
    except Failure as e:
        raise unittest.SkipTest(f"no certificates: {e}") from e
    subprocess.run([OPENSSL, "pkcs12", "-in", made.folder / "server.p12", "-passin", "pass:budget", "-nocerts",
                    "-nodes", "-out", made.server_key], check=True, capture_output=True)
    return made


class Core:
    """A scripted core, which keeps the calls it was sent. It answers a call with the next of its script; when
    that has run out, with what it has for the method, and failing that with `otherwise`."""

    script: list[Answer]
    answers: dict[str, Answer]
    otherwise: Answer
    calls: list[tuple[str, Params]]

    def __init__(self, *script: Answer, otherwise: Answer = AssertionError("the test has no answer for a call"),
                 **answers: Answer) -> None:
        self.script = list(script)
        self.answers = answers
        self.otherwise = otherwise
        self.calls = []

    def __call__(self, method: str, params: Params) -> Json:
        self.calls.append((method, params))
        answer = self.script.pop(0) if self.script else self.answers.get(method, self.otherwise)
        match answer(params) if callable(answer) else answer:
            case Exception() as error:
                raise error
            case result:
                return copy.deepcopy(result)

    def then(self, *script: Answer) -> Self:
        self.script.extend(script)
        return self

    def methods(self) -> list[str]:
        return [method for method, _ in self.calls]


def call(method: str, **params: Json) -> Call:
    return {"method": method, "params": params}


def action(key: str, method: str, scope: str = "screen", label: str | None = None, **params: Json) -> Action:
    return {"id": key, "label": label or method, "role": "normal", "key": key, "scope": scope,
            "call": call(method, **params)}


def row(row_id: str, ref: bool = True, kind: str = "data") -> Row:
    return {"id": row_id, "kind": kind, "cells": [f"Row {row_id}"]} | ({"ref": {"r": row_id}} if ref else {})


def listing(rows: Iterable[Row] = (), select: str = "row") -> ListBlock:
    """A list of one column."""
    return {"type": "list", "select": select, "rows": list(rows),
            "fields": [{"name": "m", "title": "M", "role": "title", "priority": 1, "align": "left"}]}


def screen(method: str, *blocks: Block, actions: Iterable[Action] = (), **params: Json) -> Screen:
    return {"source": call(method, **params), "title": method, "blocks": list(blocks), "actions": list(actions)}


def push(s: Screen, **extra: Json) -> UiResult:
    return {"nav": "push", "screen": s, **extra}


def pages(whole: ListBlock, size: int, method: str = "ui.home.more",
          **params: Json) -> tuple[ListBlock, Callable[[Params], UiResult]]:
    """A list as the core sends it `size` rows at a time (05 §12): the list with its first page, its total rows
    and its `more`, and what answers a `more` call from its params."""
    rows = [r for r in whole["rows"] if r["kind"] != "total"]

    def more(after: int) -> dict[str, Json]:
        return {"more": call(method, **params, after=after)} if after < len(rows) else {}

    def answer(sent: Params) -> UiResult:
        after = sent["after"]
        return copy.deepcopy({"nav": "none", "rows": {"rows": rows[after:after + size]} | more(after + size)})

    first = dict(whole, rows=rows[:size] + [r for r in whole["rows"] if r["kind"] == "total"]) | more(size)
    return copy.deepcopy(first), answer


LIST: ListBlock = {"type": "list", "select": "multi", "empty_text": "Nothing yet.",
        "fields": [{"name": "m", "title": "Merchant", "role": "title", "priority": 1},
                   {"name": "a", "title": "Amount", "role": "value", "priority": 2, "align": "right"},
                   {"name": "c", "title": "Category", "role": "subtitle", "priority": 3},
                   {"name": "d", "title": "Date", "role": "status", "priority": 4},
                   {"name": "n", "title": "Note", "role": "meta", "priority": 5}],
        "rows": [{"kind": "group", "cells": ["March", "", "", "", ""]},
                 {"id": "r1", "kind": "data", "cells": ["Corner Bakery", {"text": "-$12.50", "style": "bad"},
                                                        "Food", "Mar 9", "a note"], "ref": {"t": 1}},
                 {"id": "r2", "kind": "data", "cells": ["Paycheck", "$2,500.00", "Money in", "Mar 9", ""]},
                 {"kind": "total", "cells": ["Total", "$2,487.50", "", "", ""]}]}


def ledger(prefix: str, count: int, select: str = "row", total: bool = True) -> ListBlock:
    """An invented list with the fields of LIST: so many rows, then a total."""
    rows = [{"id": f"{prefix}{n}", "kind": "data", "cells": [f"Shop {prefix}{n}", f"-${n}.00", "Food", "Mar 9", ""]}
            for n in range(count)]
    return dict(LIST, select=select, rows=rows + [{"kind": "total", "cells": [f"Total {prefix}", "-$9.00"]}] * total)


TOTALS = ("Total", "Transfers", "Excluded")


def three_totals(prefix: str, count: int) -> ListBlock:
    """An invented ledger that ends in three total rows, as the transactions list does."""
    block = ledger(prefix, count, total=False)
    return dict(block, rows=block["rows"] + [{"kind": "total", "cells": [name, "-$9.00"]} for name in TOTALS])


# A message wider than the terminal, and its lines at 80 columns, beside the status "40 transactions", and at 50.
LONG: Message = {"level": "info", "text": "Groceries: $100.00 a month from August 2022. It replaces the changes "
                 "from January 2023 and May 2023. It keeps what is left for good."}
WRAPPED = {80: ["Groceries: $100.00 a month from August 2022. It replaces the changes from",
                "January 2023 and May 2023. It keeps what is left for good.       40 transactions"],
           50: ["Groceries: $100.00 a month from August 2022. It", "replaces the changes from January 2023 and May",
                "2023. It keeps what is left for good."]}
