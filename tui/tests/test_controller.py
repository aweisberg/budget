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

import copy
import unittest
from collections.abc import Callable, Iterable

from budget_tui import controller, protocol
from budget_tui.controller import Controller
from budget_tui.protocol import ListBlock, Params, Row, UiResult
from budget_tui.rpc import RpcError, TransportError
from tests.support import CLIENT, Answer, Core, action, listing, pages, push, row, screen

HOME = screen("ui.home", listing([row("a"), row("b")]))


def started(*script: Answer) -> tuple[Controller, Core]:
    fake = Core(push(HOME), *script)
    c = Controller(fake)
    c.open_home()
    return c, fake


class NavTest(unittest.TestCase):
    def test_open_home(self) -> None:
        c, fake = started()
        self.assertEqual(fake.calls, [("ui.home", {"client": CLIENT})])
        self.assertEqual(c.screen, HOME)
        self.assertEqual([e.source for e in c.stack], [HOME["source"]])
        self.assertEqual(c.top.cursor, "a")

    def test_push_replace_pop(self) -> None:
        one = screen("screen.transactions", listing([row("t1"), row("t2")]), month="2026-03")
        two = screen("screen.transactions", listing([row("t9")]), month="2026-04")
        three = screen("screen.transaction", ref={"txn": "t9"})
        c, fake = started(push(one), dict(nav="replace", screen=two), push(three), dict(nav="pop"), push(one))
        c.run_action(action("t", "screen.transactions"))
        c.move_cursor("t2")
        c.run_action(action("]", "screen.transactions", month="2026-04", nav="replace"))
        self.assertEqual([e.source["method"] for e in c.stack], ["ui.home", "screen.transactions"])
        self.assertEqual(c.top.source, two["source"])
        self.assertEqual(c.top.cursor, "t9")
        c.run_action(action("enter", "screen.transaction", "row"))
        self.assertEqual(len(c.stack), 3)
        c.run_action(action("x", "txn.hide"))
        self.assertEqual(fake.calls[-1], ("screen.transactions", {"month": "2026-04", "client": CLIENT}))
        self.assertEqual([e.source["method"] for e in c.stack], ["ui.home", "screen.transactions"])
        self.assertEqual(c.screen, one)

    def test_pop_on_first_screen_stays_and_reloads(self) -> None:
        c, fake = started(dict(nav="pop"), push(HOME))
        c.run_action(action("x", "txn.hide"))
        self.assertEqual(len(c.stack), 1)
        self.assertEqual(fake.calls[-1], ("ui.home", {"client": CLIENT}))

    def test_reload_keeps_cursor_on_surviving_row(self) -> None:
        c, fake = started(dict(nav="reload"), push(screen("ui.home", listing([row("z"), row("a"), row("b")]))))
        c.move_cursor("b")
        c.set_scroll(3)
        c.run_action(action("x", "txn.hide"))
        self.assertEqual(fake.calls[-1], ("ui.home", {"client": CLIENT}))
        self.assertEqual((c.top.cursor, c.top.scroll), ("b", 3))
        self.assertEqual(c.screen["blocks"][0]["rows"][0]["id"], "z")

    def test_reload_moves_cursor_when_row_is_gone(self) -> None:
        c, fake = started(push(screen("ui.home", listing([row("a"), row("c")]))),
                          push(screen("ui.home", listing([row("a")]))),
                          push(screen("ui.home", listing([row("t", kind="total")]))))
        c.move_cursor("b")
        c.reload()
        self.assertEqual(c.top.cursor, "c")
        c.reload()
        self.assertEqual(c.top.cursor, "a")
        c.reload()
        self.assertIsNone(c.top.cursor)

    def test_none_with_message(self) -> None:
        c, fake = started(dict(nav="none", message={"level": "info", "text": "Saved."}))
        before = list(c.stack)
        c.run_action(action("s", "config.save"))
        self.assertEqual(c.message, {"level": "info", "text": "Saved."})
        self.assertEqual(c.stack, before)
        self.assertEqual(c.screen, HOME)

    def test_download(self) -> None:
        got = []
        download = {"name": "budget.yaml", "media_type": "application/yaml", "data_b64": "eA=="}
        fake = Core(push(HOME), dict(nav="none", download=download))
        c = Controller(fake, on_download=got.append)
        c.open_home()
        c.run_action(action("e", "config.export"))
        self.assertEqual(got, [download])
        self.assertEqual(len(c.stack), 1)

    def test_errors_leave_everything_but_the_message(self) -> None:
        for error, text in ((RpcError(-32000, "March has no budget yet."), "March has no budget yet."),
                            (TransportError("could not connect"), "could not connect")):
            c, fake = started(error)
            c.move_cursor("b")
            stack, top = list(c.stack), (c.top.source, c.top.cursor, c.top.scroll)
            c.run_action(action("t", "screen.transactions"))
            self.assertEqual(c.message, {"level": "error", "text": text})
            self.assertEqual(c.stack, stack)
            self.assertEqual((c.top.source, c.top.cursor, c.top.scroll), top)

    def test_failed_reload_keeps_screen(self) -> None:
        c, fake = started(TransportError("down"))
        c.reload()
        self.assertEqual(c.screen, HOME)
        self.assertEqual(c.message["text"], "down")

    def test_back_fetches_the_screen_it_returns_to_and_keeps_its_cursor_and_scroll(self) -> None:
        """What was changed from the screen above shows on the one below: its source answers anew."""
        now = screen("ui.home", listing([row("z"), row("a"), row("b")]))
        c, fake = started(push(screen("screen.transaction", ref={"txn": "b"})), push(now))
        c.move_cursor("b")
        c.set_scroll(3)
        c.run_action(action("enter", "screen.transaction", "row"))
        c.message = {"level": "info", "text": "Excluded."}
        self.assertTrue(c.back())
        self.assertEqual(fake.calls[-1], ("ui.home", {"client": CLIENT}))
        self.assertEqual((c.screen, c.top.cursor, c.top.scroll, c.message, len(c.stack)), (now, "b", 3, None, 1))
        self.assertFalse(c.back())
        self.assertEqual((len(c.stack), len(fake.calls)), (1, 3), "the first screen is left without a call")

    def test_back_when_the_call_fails_shows_the_screen_as_it_was_and_the_error(self) -> None:
        c, fake = started(push(screen("screen.imports", listing([row("f1")]))), TransportError("down"))
        c.move_cursor("b")
        c.run_action(action("i", "screen.imports"))
        self.assertTrue(c.back())
        self.assertEqual((c.screen, c.top.cursor, len(c.stack), c.message),
                         (HOME, "b", 1, {"level": "error", "text": "down"}))


class PagingTest(unittest.TestCase):
    """A list of seven rows and a total, sent three rows at a time (05 §12, 07 §3)."""

    ROWS = [row(f"t{n}") for n in range(7)] + [row("sum", ref=False, kind="total")]
    page: Callable[[Params], UiResult]

    def opened(self, *script: Answer, rows: Iterable[Row] = ROWS) -> tuple[Controller, Core, ListBlock]:
        """A controller on the list's first page, with what answers its `more` under `page`."""
        first, self.page = pages(screen("ui.home", listing(rows))["blocks"][0], 3, month="2026-03")
        fake = Core(push(dict(HOME, blocks=[first])), *script)
        c = Controller(fake)
        c.open_home()
        return c, fake, c.screen["blocks"][0]

    def after(self, *starts: int) -> list[UiResult]:
        return [self.page({"after": start}) for start in starts]

    @staticmethod
    def ids(block: ListBlock) -> list[str]:
        return [r["id"] for r in block["rows"]]

    def test_more_puts_the_rows_before_the_totals_and_sends_the_call_with_only_the_client(self) -> None:
        c, fake, block = self.opened()
        fake.then(*self.after(3, 6))
        sent = copy.deepcopy(block["more"])
        self.assertTrue(c.more(block))
        self.assertEqual(fake.calls[-1], ("ui.home.more", {"month": "2026-03", "after": 3, "client": CLIENT}))
        self.assertEqual(self.ids(block), ["t0", "t1", "t2", "t3", "t4", "t5", "sum"])
        self.assertEqual(block["more"], {"method": "ui.home.more", "params": {"month": "2026-03", "after": 6}})
        self.assertEqual(sent["params"], {"month": "2026-03", "after": 3})
        self.assertTrue(c.more(block))
        self.assertEqual(self.ids(block), [r["id"] for r in self.ROWS])
        self.assertNotIn("more", block)
        self.assertFalse(c.more(block))
        self.assertEqual(len(fake.calls), 3)
        self.assertIsNone(c.message)

    def test_a_failed_more_leaves_the_rows_and_its_message_goes_when_the_next_one_comes(self) -> None:
        c, fake, block = self.opened(TransportError("down"), RpcError(-32000, "Not now."))
        fake.then(*self.after(3, 6))
        before = copy.deepcopy(block)
        for said in ("down", "Not now."):
            self.assertFalse(c.more(block))
            self.assertEqual(c.message, {"level": "error", "text": said})
            self.assertEqual(block, before)
        self.assertTrue(c.more(block))
        self.assertIsNone(c.message)
        self.assertEqual(protocol.loaded(block), 6)
        # A message that came since is not the failure's, and stays.
        c.message = {"level": "info", "text": "Saved."}
        self.assertTrue(c.more(block))
        self.assertEqual(c.message["text"], "Saved.")

    def test_an_answer_without_rows_is_an_error_and_an_empty_page_ends_the_list(self) -> None:
        c, fake, block = self.opened({"nav": "none"}, push(HOME))
        before = copy.deepcopy(block)
        for _ in range(2):
            self.assertFalse(c.more(block))
            self.assertEqual(c.message["text"], "The core sent no rows for the rest of a list.")
            self.assertEqual(block, before)
        fake.then({"nav": "none", "rows": {"rows": [], "more": block["more"]}})
        self.assertTrue(c.more(block))
        self.assertEqual((self.ids(block), "more" in block), (self.ids(before), False))

    def test_load_rest_fetches_page_by_page_to_the_end_and_stops_where_a_page_fails(self) -> None:
        c, fake, block = self.opened()
        fake.then(*self.after(3), TransportError("down"), *self.after(6))
        c.load_rest()
        self.assertEqual((protocol.loaded(block), c.message["text"], len(fake.calls)), (6, "down", 3))
        c.load_rest()
        self.assertEqual((protocol.loaded(block), c.message, len(fake.calls)), (7, None, 4))
        c.load_rest()
        self.assertEqual(len(fake.calls), 4)

    def test_a_reload_fetches_pages_until_the_cursor_row_is_back(self) -> None:
        c, fake, block = self.opened()
        fake.then(*self.after(3, 6))
        c.load_rest()
        c.move_cursor("t4")
        fake.then(push(dict(HOME, blocks=[pages(block, 3, month="2026-03")[0]])), *self.after(3))
        c.reload()
        self.assertEqual([method for method, _ in fake.calls[3:]], ["ui.home", "ui.home.more"])
        self.assertEqual(c.top.cursor, "t4")
        # The third page was here before the reload and is fetched when the cursor nears it again.
        self.assertEqual(c.screen["blocks"][0]["more"]["params"]["after"], 6)

    def test_a_reload_fetches_as_many_rows_as_were_here_when_the_cursor_row_is_gone(self) -> None:
        c, fake, block = self.opened()
        fake.then(*self.after(3, 6))
        c.load_rest()
        c.move_cursor("t6")
        longer = [row(f"t{n}") for n in range(6)] + [row(f"u{n}") for n in range(5)] + self.ROWS[-1:]
        first, page = pages(dict(block, rows=longer), 3, month="2026-03")
        fake.then(push(dict(HOME, blocks=[first])), page({"after": 3}), page({"after": 6}))
        c.reload()
        self.assertEqual(len(fake.calls), 6)
        self.assertEqual(protocol.loaded(c.screen["blocks"][0]), 9)
        self.assertEqual(c.top.cursor, "u0")

    def test_a_reload_whose_page_fails_keeps_what_came_and_says_so(self) -> None:
        c, fake, block = self.opened()
        fake.then(*self.after(3, 6))
        c.load_rest()
        c.move_cursor("t6")
        fake.then(push(dict(HOME, blocks=[pages(block, 3, month="2026-03")[0]])), TransportError("down"))
        c.reload()
        self.assertEqual((protocol.loaded(c.screen["blocks"][0]), c.top.cursor, c.message["text"]),
                         (3, "t2", "down"))


class MergeTest(unittest.TestCase):
    def test_screen_action_adds_only_client(self) -> None:
        c, fake = started(push(HOME))
        a = action("t", "screen.transactions", month="2026-03", nav="replace")
        c.run_action(a)
        self.assertEqual(fake.calls[-1],
                         ("screen.transactions", {"month": "2026-03", "nav": "replace", "client": CLIENT}))
        self.assertEqual(a["call"]["params"], {"month": "2026-03", "nav": "replace"})

    def test_row_action_adds_ref(self) -> None:
        c, fake = started(push(HOME))
        c.move_cursor("b")
        c.run_action(action("enter", "screen.transactions", "row", month="2026-03"))
        self.assertEqual(fake.calls[-1], ("screen.transactions",
                                          {"month": "2026-03", "ref": {"r": "b"}, "client": CLIENT}))

    def test_row_without_ref_does_nothing(self) -> None:
        c, fake = started(push(screen("s", listing([row("x", ref=False)]))))
        c.run_action(action("t", "s"))
        self.assertFalse(c.run_action(action("enter", "screen.transaction", "row")))
        self.assertEqual(len(fake.calls), 2)

    def test_selection_action_adds_refs(self) -> None:
        rows = [row("g", ref=False, kind="group"), row("t1"), row("t2"), row("t3"), row("tot", kind="total")]
        c, fake = started(push(screen("s", listing(rows, select="multi"))), dict(nav="none", form={"title": "F"}))
        c.run_action(action("t", "s"))
        for row_id in ("t3", "t1", "tot", "g"):
            c.toggle_mark(row_id)
        c.run_action(action("a", "txn.categorize.form", "selection"))
        self.assertEqual(fake.calls[-1], ("txn.categorize.form",
                                          {"refs": [{"r": "t1"}, {"r": "t3"}], "client": CLIENT}))
        self.assertEqual(c.marked, {"t1", "t3"})

    def test_selection_without_marks_uses_cursor_row(self) -> None:
        c, fake = started(push(screen("s", listing([row("t1"), row("t2")], select="multi"))), dict(nav="none"))
        c.run_action(action("t", "s"))
        c.move_cursor("t2")
        c.run_action(action("a", "txn.categorize.form", "selection"))
        self.assertEqual(fake.calls[-1][1]["refs"], [{"r": "t2"}])

    def test_marks_only_in_multi_lists_and_cleared_on_change(self) -> None:
        multi = screen("s", listing([row("t1"), row("t2")], select="multi"))
        c, fake = started(push(multi), push(screen("s", listing([row("t1")], select="multi"))),
                          dict(nav="reload"), push(multi))
        c.toggle_mark("a")
        self.assertEqual(c.marked, set())
        c.run_action(action("t", "s"))
        c.toggle_mark("t1")
        c.toggle_mark("t2")
        c.reload()
        self.assertEqual(c.marked, {"t1"})
        c.run_action(action("x", "txn.hide"))
        self.assertEqual(c.marked, set())


class FormTest(unittest.TestCase):
    FORM = {"title": "Assign an account",
            "fields": [{"name": "account", "label": "Account", "type": "choice", "required": True,
                        "options": [{"value": "a", "label": "A"}]}],
            "submit": {"method": "import.assign", "params": {"ref": {"file": 8}}}, "submit_label": "Assign"}

    def test_open_errors_submit(self) -> None:
        again = dict(self.FORM, fields=[dict(self.FORM["fields"][0], value="", error="Choose an account.")])
        c, fake = started(dict(nav="none", form=self.FORM), dict(nav="none", form=again),
                          dict(nav="reload"), push(HOME))
        c.run_action(action("s", "import.assign", "row"))
        self.assertEqual(fake.calls[-1], ("import.assign", {"ref": {"r": "a"}, "client": CLIENT}))
        self.assertEqual(c.form, self.FORM)
        c.submit_form({"account": ""})
        self.assertEqual(fake.calls[-1], ("import.assign", {"ref": {"file": 8}, "values": {"account": ""},
                                                            "client": CLIENT}))
        self.assertEqual(c.form, again)
        c.submit_form({"account": "a"})
        self.assertIsNone(c.form)
        self.assertEqual(fake.calls[-1], ("ui.home", {"client": CLIENT}))
        self.assertEqual(self.FORM["submit"]["params"], {"ref": {"file": 8}})

    def test_submit_error_keeps_form(self) -> None:
        c, fake = started(dict(nav="none", form=self.FORM), RpcError(-32000, "No such file."))
        c.run_action(action("s", "import.assign"))
        c.submit_form({"account": "a"})
        self.assertEqual(c.form, self.FORM)
        self.assertEqual(c.message["text"], "No such file.")

    def test_cancel_and_back_close_form(self) -> None:
        c, fake = started(dict(nav="none", form=self.FORM), dict(nav="none", form=self.FORM))
        c.run_action(action("s", "import.assign"))
        c.cancel_form()
        self.assertIsNone(c.form)
        c.run_action(action("s", "import.assign"))
        self.assertTrue(c.back())
        self.assertIsNone(c.form)
        self.assertEqual(len(c.stack), 1)
        self.assertEqual(len(fake.calls), 3)

    def test_confirmation_sends_empty_values(self) -> None:
        confirm = dict(self.FORM, fields=[], submit={"method": "import.withdraw", "params": {"ref": {"file": 4}}})
        c, fake = started(dict(nav="none", form=confirm), dict(nav="pop"), push(HOME))
        c.run_action(action("w", "import.withdraw"))
        c.submit_form({})
        self.assertEqual(fake.calls[2], ("import.withdraw", {"ref": {"file": 4}, "values": {}, "client": CLIENT}))


if __name__ == "__main__":
    unittest.main()
