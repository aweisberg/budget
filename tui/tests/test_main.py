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

import base64
import io
import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from budget_tui import cli, term
from budget_tui.protocol import Rpc, UiResult
from budget_tui.term import MemoryTerm
from budget_tui.rpc import ConfigError, RpcError, TransportError
from tests.support import Core, golden, listing, pages, row, screen

def run(argv: list[str], call: Rpc | None = None, connect_error: Exception | None = None) -> tuple[int, str, str]:
    """Runs the command; gives its exit code and what it wrote to stdout and stderr."""
    out, err = io.StringIO(), io.StringIO()

    def connect() -> Rpc:
        if connect_error:
            raise connect_error
        return call

    code = cli.main(argv, out, err, connect)
    return code, out.getvalue(), err.getvalue()


class Tty(io.StringIO):
    def isatty(self) -> bool:
        return True


SENT = base64.b64encode(b"Date,Amount\n2026-03-01,1.00\n").decode("ascii")
SEVERAL: UiResult = golden("screen.imported.regular.response.json")
NOT_IMPORTED: UiResult = SEVERAL | {"message": {"level": "warn", "text": "3 of 6 files were not imported."}}


class ImportTest(unittest.TestCase):
    folder: str
    file: str

    def setUp(self) -> None:
        self.folder = self.enterContext(tempfile.TemporaryDirectory(prefix="budget-tui-import-"))
        self.file = os.path.join(self.folder, "invented.csv")
        Path(self.file).write_bytes(base64.b64decode(SENT))

    def test_report_of_a_golden_upload(self) -> None:
        fake = Core(golden("import.upload.duplicate.response.json"))
        code, out, err = run(["import", self.file], fake)
        self.assertEqual((code, err), (1, ""), "sent before, and it is not imported")
        (method, params), = fake.calls
        self.assertEqual(method, "import.upload")
        self.assertEqual(params["values"], {"files": [{"name": "invented.csv", "data_b64": SENT}]})
        self.assertEqual(sorted(params), ["client", "values"])
        self.assertEqual(params["client"]["kind"], "tui")
        lines = out.splitlines()
        self.assertEqual(lines[:3], ["apple-broken.csv", "Failed · Apple Card", "Rows: 0"])
        self.assertIn("Added: —", lines)
        self.assertIn("State: Failed", lines)
        self.assertIn("Archived as: archive/2026-11/f530c21b73f503a0_apple-broken.csv", lines)
        self.assertIn("apple.date  Failed  transaction date is not a valid MM/DD/YYYY  Line 2", lines)
        named = lines.index("apple.date (error, line 2): transaction date is not a valid MM/DD/YYYY")
        self.assertEqual(lines[named + 1:named + 3], [
            "  1: Transaction Date,Clearing Date,Description,Merchant,Category,Type,Amount (USD),Purchased By",
            '> 2: 13/45/2025,05/02/2025,"INVENTED SHOP","Invented Shop","Other","Purchase","12.00",'
            '"Invented Person"'])
        self.assertIn("Failed  Nov 22, 2026, 9:00 AM  Import  Apple Card", lines)
        self.assertEqual(lines[-1], "This file was sent before, on Nov 22, 2026, 9:00 AM, and is not imported: "
                                    "it failed a check.")

    def test_several_files_and_a_folder_go_in_one_call_and_the_files_in_trouble_are_reported_under_the_totals(
            self) -> None:
        more = Path(self.folder, "more")
        more.mkdir()
        for name in ("b.csv", "a.csv", ".hidden"):
            (more / name).write_bytes(b"x")
        failed = golden("screen.import.failed.response.json")
        fake = Core(**{"import.upload": NOT_IMPORTED, "screen.import": failed})
        code, out, err = run(["import", str(more), self.file], fake)
        self.assertEqual((code, err), (1, ""))
        client = fake.calls[0][1]["client"]
        self.assertEqual(fake.calls[0][1]["values"], {"files": [
            {"name": "a.csv", "data_b64": "eA=="}, {"name": "b.csv", "data_b64": "eA=="},
            {"name": "invented.csv", "data_b64": SENT}]})
        # The rows whose state is bad or a warning: failed, unrecognized, needs an account.
        self.assertEqual(fake.calls[1:], [("screen.import", {"ref": {"file": n}, "client": client}) for n in (3, 4, 5)])
        totals, *reports = out.removesuffix("\n").split("\n\n")
        self.assertEqual(totals.splitlines(), [
            "Import of 6 files", "Files imported: 2 of 6", "Added: 19", "Already known: 0", "Pending replaced: 0",
            "Superseded: 0", "Uncategorized: 11",
            "checking-invented.csv  Accepted  BofA Checking  15 added, 0 already known",
            "robinhood-invented.csv  Duplicate  Robinhood Card  Imported before, on Nov 2, 2026, 9:00 AM",
            "apple-broken.csv  Failed  Apple Card  transaction date is not a valid MM/DD/YYYY",
            "notes.txt  Unrecognized  —  —",
            "citi-invented.csv  Needs account  —  Open it to assign its account",
            "apple-invented.csv  Accepted  Apple Card  4 added, 0 already known",
            "3 of 6 files were not imported."])
        self.assertEqual(reports, ["\n".join(cli.report(failed))] * 3)

    def test_the_exit_status_is_0_only_for_a_screen_without_a_warning(self) -> None:
        for answer, code in ((SEVERAL, 0), (NOT_IMPORTED, 1), (golden("import.upload.no-files.response.json"), 1),
                             ("not a result", 1)):
            with self.subTest(answer=str(answer)[:60]):
                self.assertEqual(run(["import", self.file], Core(answer, otherwise=SEVERAL))[0], code)

    def test_in_a_terminal_the_client_opens_with_the_answer_over_the_dashboard(self) -> None:
        home = screen("ui.home", listing([row("a1")])) | {"title": "Home"}
        terminal = MemoryTerm(keys=["esc", "q"])
        for answer, code in ((SEVERAL, 0), (NOT_IMPORTED, 1)):
            fake = Core(**{"import.upload": answer, "ui.home": {"nav": "push", "screen": home}})
            terminal.keys, terminal.frames = ["esc", "q"], []
            out = Tty()
            with self.subTest(code), mock.patch("sys.stdin", Tty()), \
                    mock.patch.object(term, "CursesTerm", return_value=terminal):
                self.assertEqual(cli.main(["import", self.file], out, out, lambda: fake), code)
            self.assertEqual(fake.methods(), ["import.upload", "ui.home", "ui.home"])
            self.assertEqual(out.getvalue(), "")
            (_, first), (_, back) = terminal.frames
            self.assertStartsWith(first[0], "Import of 6 files")
            self.assertStartsWith(first[-1], answer.get("message", {}).get("text", SEVERAL["screen"]["status"]))
            self.assertStartsWith(back[0], "Home")

    def test_a_path_that_gives_no_file_is_reported_and_nothing_is_sent(self) -> None:
        fake = Core()
        missing = os.path.join(self.folder, "absent.csv")
        self.assertEqual(run(["import", missing, self.file], fake), (1, "", f"budget: No file matches {missing}.\n"))
        self.assertEqual(fake.calls, [])

    def test_an_error_and_a_form_fail(self) -> None:
        code, out, err = run(["import", self.file], Core(RpcError(-32000, "The file is too large.")))
        self.assertEqual((code, out, err), (1, "", "budget: The file is too large.\n"))
        code, out, err = run(["import", self.file], Core(golden("import.upload.no-files.response.json")))
        self.assertEqual((code, out, err), (1, "Import files\nFiles: Choose at least one file to import.\n", ""))

    def test_a_list_sent_a_page_at_a_time_is_printed_whole(self) -> None:
        rows = [row(f"t{n}") for n in range(7)] + [row("sum", kind="total")]
        first, page = pages(screen("screen.import", listing(rows))["blocks"][0], 3, "screen.import.more", ref={"file": 4})
        shown = {"nav": "push", "screen": {"title": "invented.csv", "blocks": [first]}}
        fake = Core(shown, page({"after": 3}), page({"after": 6}))
        code, out, err = run(["import", self.file], fake)
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out.splitlines(), ["invented.csv", *(f"Row t{n}" for n in range(7)), "Row sum"])
        client = fake.calls[0][1]["client"]
        self.assertEqual(fake.calls[1:], [("screen.import.more", {"ref": {"file": 4}, "after": after, "client": client})
                                          for after in (3, 6)])

    def test_a_page_that_does_not_come_fails_and_prints_nothing(self) -> None:
        first, page = pages(screen("screen.import", listing([row(f"t{n}") for n in range(7)]))["blocks"][0], 3)
        shown = {"nav": "push", "screen": {"title": "invented.csv", "blocks": [first]}}
        for failure, said in ((TransportError("could not connect"), "could not connect"),
                              ({"nav": "none"}, "the core sent no rows for the rest of a list")):
            with self.subTest(said):
                code, out, err = run(["import", self.file], Core(shown, page({"after": 3}), failure))
                self.assertEqual((code, out, err), (1, "", f"budget: {said}\n"))

    def test_no_config(self) -> None:
        code, out, err = run(["import", self.file], connect_error=ConfigError("no client.json in /x"))
        self.assertEqual((code, out, err), (1, "", "budget: no client.json in /x\n"))

    def test_usage(self) -> None:
        self.assertEqual(run(["import"])[0], 2)
        self.assertEqual(run(["frobnicate"])[0], 2)

    def test_interactive_needs_a_terminal(self) -> None:
        code, out, err = run([])
        self.assertEqual(code, 2)
        self.assertIn("needs a terminal", err)

    def test_interactive_without_config(self) -> None:
        code, out, err = run([], connect_error=ConfigError("no client.json in /x"))
        self.assertEqual((code, err), (1, "budget: no client.json in /x\n"))


class VersionTest(unittest.TestCase):
    def test_with_core(self) -> None:
        fake = Core(golden("system.hello.response.json"))
        self.assertEqual(run(["--version"], fake), (0, f"budget-tui {cli.VERSION}\nprotocol 1\ncore 1.0.0\n", ""))
        self.assertEqual(fake.calls, [("system.hello", {})])

    def test_core_unreachable(self) -> None:
        code, out, err = run(["--version"], Core(TransportError("could not connect to https://x")))
        self.assertEqual(code, 0)
        self.assertEndsWith(out, "core not reachable: could not connect to https://x\n")

    def test_core_with_other_protocol(self) -> None:
        fake = Core({"core_version": "2.0.0", "protocol": [2, 3], "server_time": "2026-03-09T17:04:05Z"})
        code, out, err = run(["--version"], fake)
        self.assertEqual(code, 1)
        self.assertIn("speaks protocol 2, 3", err)
        self.assertNotIn("core 2.0.0", out)


if __name__ == "__main__":
    unittest.main()
