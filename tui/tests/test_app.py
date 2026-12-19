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
import itertools
import json
import os
import stat
import tempfile
import unittest
from collections.abc import Sequence
from pathlib import Path

from budget_tui import app, views
from budget_tui.app import App
from budget_tui.controller import cursor_rows
from budget_tui.layout import width, wrap
from budget_tui.protocol import Block, Form, Json, Params, Row, Screen, UiResult, cell_text
from budget_tui.rpc import TransportError
from budget_tui.term import COLUMNS, Keystroke, MemoryTerm, Resize
from tests.support import (CLIENT, LONG, TOTALS, Answer, Core, action, call, golden, ledger, listing, pages, push,
                           row, screen, three_totals)

HOME: Screen = screen("ui.home", listing([row("a1"), row("a2"), row("a3", ref=False)], "multi"),
               listing([row("b1"), row("b2")]),
               actions=[action("enter", "screen.detail", "row"), action("m", "rows.mark", "selection"),
                        action("n", "screen.next"), action("f", "demo.form"), action("d", "demo.export"),
                        action("x", "broken")]) | {"title": "Home"}
DETAIL: Screen = screen("screen.detail", {"type": "text", "lines": ["detail"]}, ref={"r": "a1"}) | {"title": "Detail"}
FORM: Form = {"title": "Categorize", "text": ["Corner Bakery"], "submit": call("txn.categorize", ref={"t": 1}),
        "submit_label": "Save",
        "fields": [{"name": "note", "label": "Note", "type": "text", "value": "", "required": False},
                   {"name": "category", "label": "Category", "type": "choice", "value": "food", "required": True,
                    "options": [{"value": "food", "label": "Food"}, {"value": "fun", "label": "Fun"},
                                {"value": "fuel", "label": "Fuel"}]},
                   {"name": "all", "label": "All", "type": "toggle", "value": True, "required": True},
                   {"name": "amount", "label": "Amount", "type": "money", "value": "12.50", "required": True},
                   {"name": "month", "label": "Month", "type": "month", "value": "2026-03", "required": True},
                   {"name": "date", "label": "Date", "type": "date", "value": "", "required": True},
                   {"name": "file", "label": "File", "type": "file", "required": False}]}


# What the core of these tests answers, unless a test gives it another answer for the method.
ANSWERS: dict[str, Answer] = {
    "ui.home": {"nav": "push", "screen": HOME},
    "screen.detail": {"nav": "push", "screen": DETAIL},
    "screen.next": {"nav": "push", "screen": DETAIL | {"title": "Next"}},
    "rows.mark": {"nav": "reload", "message": {"level": "info", "text": "Marked."}},
    "demo.form": {"nav": "none", "form": FORM},
    "txn.categorize": {"nav": "reload"},
    "demo.export": {"nav": "none", "download": {"name": "invented.csv", "media_type": "text/csv",
                                                "data_b64": base64.b64encode(b"a,b\n").decode()}},
    "broken": TransportError("cannot reach https://core.invalid:8443 (connection refused)"),
}


def scripted(**answers: Answer) -> Core:
    return Core(**ANSWERS | answers)


class Base(unittest.TestCase):
    folder: str
    core: Core
    term: MemoryTerm
    app: App
    cursors: list[str | None]  # the row the cursor was on in each frame drawn

    def setUp(self) -> None:
        self.folder = self.enterContext(tempfile.TemporaryDirectory(prefix="budget-tui-app-"))

    def run_keys(self, keys: Sequence[Keystroke | Resize], core: Core | None = None, columns: int = COLUMNS,
                 rows: int = 24, healthy: bool = True) -> list[str]:
        self.core = core or scripted()
        self.term = MemoryTerm(columns, rows, keys)
        self.app = App(self.core, self.term, folder=self.folder)
        self.cursors = []
        draw = self.term.draw
        self.term.draw = lambda lines: (self.cursors.append(self.app.c.top and self.app.c.top.cursor), draw(lines))
        if healthy:  # a failure inside the client ends the test, however little of its message a frame shows
            self.app.guard = lambda step, *args, **kwargs: step(*args, **kwargs)
        self.app.run()
        for columns_drawn, frame in self.term.frames:
            for line in frame:
                self.assertEqual(width(line), columns_drawn)
        self.assertTrue(self.term.closed)
        return self.term.lines

    def cursor_line(self) -> str:
        return next(line[2:].strip() for line in self.term.lines if line.startswith(">"))

    def bodies(self) -> list[list[str]]:
        """The body lines of every frame drawn."""
        return [[line.rstrip() for line in frame[1:-2]] for _, frame in self.term.frames]

    def shops(self, body: Sequence[str]) -> list[str]:
        """The rows a body shows, by name."""
        return [line[2:].split("  ")[0] for line in body if line[2:].startswith("Shop ")]


class PeriodKeysTest(Base):
    """The keys of a period (03 §4.1) on golden screens of a year and of a month."""

    def test_the_bracket_keys_and_y_send_the_calls_the_core_wrote_and_replace_the_screen(self) -> None:
        pressed: dict[str, set[str]] = {}
        for name in ("screen.spending.by-year.regular", "screen.spending.by-year.one", "screen.spending.replace",
                     "screen.transactions.year.regular", "screen.transactions.regular"):
            screen: Screen = golden(f"{name}.response.json")["screen"]
            method = screen["source"]["method"]
            by_key = {a["key"]: a for a in screen["actions"] if a["key"] in "[]y"}
            with self.subTest(name):
                self.run_keys(["[", "]", "y"], scripted(**{"ui.home": {"nav": "push", "screen": screen},
                                                       method: {"nav": "replace", "screen": screen},
                                                       f"{method}.more": {"nav": "none", "rows": {"rows": []}}}))
                self.assertEqual([c for c in self.core.calls if c[0] == method],
                                 [(method, by_key[key]["call"]["params"] | {"client": CLIENT})
                                  for key in "[]y" if key in by_key])
                self.assertEqual([entry.screen["source"] for entry in self.app.c.stack], [screen["source"]])
            unit = "year" if "year" in name else "month"
            self.assertLessEqual({a["label"] for a in by_key.values()},
                                 {"Earlier", "Later", "By month" if unit == "year" else "By year"})
            pressed.setdefault(f"{method} by {unit}", set()).update(by_key)
        self.assertEqual(pressed, dict.fromkeys(("screen.spending by year", "screen.spending by month",
                                                 "screen.transactions by year", "screen.transactions by month"),
                                                {"[", "]", "y"}))


class LoopTest(Base):
    def test_starts_at_home_with_the_client_context(self) -> None:
        lines = self.run_keys([])
        self.assertEqual(self.core.calls, [("ui.home", {"client": {"protocol": 1, "kind": "tui", "size": "wide"}})])
        self.assertEqual(lines[0].strip(), "Home")
        self.assertEqual(self.cursor_line(), "Row a1")

    def test_moves_within_a_list_and_from_its_edge_into_the_next(self) -> None:
        self.run_keys(["down", "j", "down", "j", "down", "k", "up", "k", "k", "k"])
        rows = ["a1", "a2", "a3", "b1", "b2"]
        self.assertEqual(self.cursors, [rows[n] for n in (0, 1, 2, 3, 4, 4, 3, 2, 1, 0, 0)])
        self.run_keys(["pagedown", "J", "pagedown", "pagedown", "pageup", "K", "pageup", "pageup"])
        self.assertEqual(self.cursors, [rows[n] for n in (0, 2, 3, 4, 4, 3, 2, 0, 0)])
        self.run_keys(["end", "end", "up", "home", "home", "tab", "end", "end", "home", "home"])
        self.assertEqual(self.cursors, [rows[n] for n in (0, 2, 2, 1, 0, 0, 3, 4, 4, 3, 3)])

    def test_open_a_row_and_go_back_to_the_screen_as_it_is_now(self) -> None:
        self.run_keys(["down", "enter"])
        self.assertEqual(self.core.calls[-1], ("screen.detail", {"ref": {"r": "a2"}, "client": CLIENT}))
        self.assertEqual(self.term.lines[0].strip(), "Detail")
        for key in ("q", "esc"):
            homes = iter([HOME, HOME | {"title": "Home, since"}])
            self.run_keys(["down", "enter", key], scripted(**{"ui.home": lambda _: {"nav": "push", "screen": next(homes)}}))
            self.assertEqual(self.core.methods(), ["ui.home", "screen.detail", "ui.home"])
            self.assertEqual((self.term.lines[0].strip(), self.cursor_line()), ("Home, since", "Row a2"))

    def test_a_wrapped_message_stays_and_goes_as_one_of_a_line_does(self) -> None:
        """It is the message until a key makes a call or goes back; moving the cursor leaves it."""
        for said in ("Marked.", f"{LONG["text"]} {LONG["text"]}"):
            with self.subTest(said=said):
                core = scripted(**{"rows.mark": {"nav": "reload", "message": {"level": "info", "text": said}}})
                wrapped = wrap(said, COLUMNS)
                self.assertEqual(len(wrapped), 1 + (said != "Marked."))
                for keys in (["m"], ["m", "down"]):
                    lines = [line.rstrip() for line in self.run_keys(keys, core)]
                    self.assertEqual((len(lines), lines[-len(wrapped):]), (24, wrapped))
                    self.assertEqual(self.cursor_line(), f"Row a{len(keys)}")
                plain = self.run_keys([])
                for keys in (["m", "r"], ["m", "n", "q"]):
                    self.assertEqual(self.run_keys(keys, core), plain)

    def test_quit_from_the_first_screen(self) -> None:
        self.run_keys(["q", "down", "down"])
        self.assertEqual(len(self.term.frames), 1)
        self.assertEqual(self.term.keys, ["down", "down"])
        self.run_keys(["esc", "down"])
        self.assertEqual(self.term.keys, ["down"])

    def test_a_row_action_on_a_row_without_ref_does_nothing(self) -> None:
        self.run_keys(["down", "down", "enter"])
        self.assertEqual(self.core.methods(), ["ui.home"])

    def test_screen_action(self) -> None:
        self.run_keys(["n"])
        self.assertEqual(self.core.calls[-1], ("screen.next", {"client": CLIENT}))
        self.assertEqual(self.term.lines[0].strip(), "Next")

    def test_unknown_key_does_nothing(self) -> None:
        self.run_keys(["z", "Z", "left"])
        self.assertEqual(self.core.methods(), ["ui.home"])

    def test_help_overlay_and_any_key_closes_it(self) -> None:
        self.run_keys(["?"])
        self.assertIn("Keys on this screen", "\n".join(self.term.lines))
        self.run_keys(["?", "n"])
        self.assertNotIn("Keys on this screen", "\n".join(self.term.lines))
        self.assertEqual(self.core.methods(), ["ui.home"])

    def test_reload(self) -> None:
        self.run_keys(["down", "r"])
        self.assertEqual(self.core.methods(), ["ui.home", "ui.home"])
        self.assertEqual(self.cursor_line(), "Row a2")

    def test_marks_and_a_selection_action(self) -> None:
        self.run_keys([" ", "down", " ", "m"])
        self.assertEqual(self.core.calls[1], ("rows.mark", {"refs": [{"r": "a1"}, {"r": "a2"}],
                                                            "client": CLIENT}))
        self.assertEqual(self.term.lines[-1].strip(), "Marked.")
        self.run_keys([" ", "down", " "])
        self.assertEqual([line.rstrip() for line in self.term.lines[2:4]], [" *Row a1", ">*Row a2"])
        self.run_keys([" ", " ", "tab", " "])
        self.assertFalse(self.app.c.marked)

    def test_tab_moves_between_lists(self) -> None:
        self.run_keys(["down", "tab"])
        self.assertEqual(self.cursor_line(), "Row b1")
        self.run_keys(["tab", "down", "tab"])
        self.assertEqual(self.cursor_line(), "Row a1")

    def test_transport_error_is_shown_and_survived(self) -> None:
        self.run_keys(["x", "n"])
        self.assertEqual(self.term.frames[1][1][-1].strip(),
                         "cannot reach https://core.invalid:8443 (connection refused)")
        self.assertEqual(self.term.lines[0].strip(), "Next")

    def test_home_unreachable_then_retry(self) -> None:
        core = scripted(**{"ui.home": TransportError("connection refused")})
        self.run_keys(["down", "enter", "?", "a"], core)
        self.assertEqual(self.term.frames[0][1][-1].strip(), "connection refused")
        core.answers["ui.home"] = {"nav": "push", "screen": HOME}
        self.run_keys(["r"], core)
        self.assertEqual(self.term.lines[0].strip(), "Home")

    def test_a_resize_draws_at_the_size_there_is_now_and_calls_nothing(self) -> None:
        self.run_keys([("resize", 200, 24), ("resize", 150, 30), ("resize", 60, 10)])
        self.assertEqual(self.core.methods(), ["ui.home"])
        self.assertEqual([(columns, len(frame)) for columns, frame in self.term.frames],
                         [(140, 24), (200, 24), (150, 30), (60, 10)])

    def test_a_terminal_under_140_columns_is_told_once_what_the_client_is_made_for(self) -> None:
        def told() -> list[str]:
            return [frame[-1].rstrip() for _, frame in self.term.frames]

        said = "budget is made for a terminal of 140 columns or more; this one has %d."
        self.run_keys(["down", "r", ("resize", 90, 24), "down"], columns=100)
        self.assertEqual(told(), [said % 100, said % 100, "", "", ""])
        self.assertEqual(self.term.frames[0][1], self.run_keys([("resize", 100, 24)]))
        self.assertEqual((told(), self.term.cells[-1][0]), (["", said % 100], (said % 100, "warn")))
        # Whatever else there is to say comes first.
        answers = iter([TransportError("connection refused"), {"nav": "push", "screen": HOME}])
        self.run_keys(["r", "down"], scripted(**{"ui.home": lambda _: next(answers)}), columns=139)
        self.assertEqual(told(), ["connection refused", said % 139, said % 139])
        self.assertEqual(self.core.methods(), ["ui.home", "ui.home"])

    def test_download_is_saved_without_overwriting(self) -> None:
        self.run_keys(["d", "d"])
        self.assertEqual(sorted(os.listdir(self.folder)), ["invented (1).csv", "invented.csv"])
        self.assertEqual(Path(self.folder, "invented (1).csv").read_bytes(), b"a,b\n")
        self.assertIn("Saved to %s" % os.path.join(self.folder, "invented (1).csv"), self.app.c.message["text"])

    def test_a_saved_download_is_the_owners_alone_and_a_file_that_was_there_is_as_it_was(self) -> None:
        self.addCleanup(os.umask, os.umask(0))
        there = Path(self.folder, "invented.csv")
        there.write_bytes(b"mine")
        there.chmod(0o644)
        self.run_keys(["d"])
        self.assertEqual({p.name: (stat.S_IMODE(p.stat().st_mode), p.read_bytes())
                          for p in Path(self.folder).iterdir()},
                         {"invented.csv": (0o644, b"mine"), "invented (1).csv": (0o600, b"a,b\n")})

    def test_a_bad_download_is_an_error_message(self) -> None:
        core = scripted(**{"demo.export": {"nav": "none", "download": {"name": "../x.csv", "data_b64": "@@"}}})
        self.run_keys(["d"], core)
        self.assertEqual(self.app.c.message["level"], "error")
        self.assertEqual(os.listdir(self.folder), [])

    def test_robust_screens_never_fail(self) -> None:
        odd = dict(HOME, blocks=[{"type": "sparkle"}, listing(), dict(listing([row("z")]), colour=1),
                                 {"type": "stats"}, {"type": "detail", "groups": [{}]}, {"type": "text"}],
                   flavour="new")
        for columns, height in ((COLUMNS, 24), (80, 24), (10, 3), (1, 1), (0, 0)):
            with self.subTest(columns=columns):
                self.run_keys(["down", "tab", " ", "?", "x", "enter", "pagedown"],
                              scripted(**{"ui.home": {"nav": "push", "screen": odd}}), columns, height)

    def test_a_failure_inside_the_client_is_a_message(self) -> None:
        self.run_keys(["f", 0], healthy=False)
        self.assertIn("The client failed", self.app.c.message["text"])


class ListsTest(Base):
    """The cursor goes from one list into the next (07 §3), on the golden screens that have several lists."""

    SCREENS = ("screen.proposal.questions.regular", "ui.home.regular")

    def walk(self, name: str, keys: Sequence[Keystroke], rows: int = 24) -> tuple[Screen, list[list[str]]]:
        """Runs the keys on the golden screen. Returns it, and the ids of the cursor rows of each of its lists."""
        result = golden(f"{name}.response.json")
        self.run_keys(keys, scripted(**{"ui.home": result}), rows=rows)
        lists = [[row["id"] for row in rows] for block in result["screen"]["blocks"]
                 if (rows := cursor_rows({"blocks": [block]}))]
        self.assertGreater(len(lists), 1)
        return result["screen"], lists

    def test_a_row_at_a_time_the_cursor_is_on_every_row_of_every_list_down_and_back_up(self) -> None:
        for name in self.SCREENS:
            for down, up in (("down", "up"), ("j", "k")):
                with self.subTest(name, down=down):
                    count = len(cursor_rows(golden(f"{name}.response.json")["screen"]))
                    _, lists = self.walk(name, [down] * count + [up] * count)
                    ids = list(itertools.chain.from_iterable(lists))
                    self.assertEqual(self.cursors, [*ids, ids[-1], *reversed(ids[:-1]), ids[0]])

    def test_a_page_goes_to_the_edge_of_its_list_and_from_there_into_the_next(self) -> None:
        for name in self.SCREENS:
            for down, up in (("pagedown", "pageup"), ("J", "K")):
                with self.subTest(name, down=down):
                    _, lists = self.walk(name, [down] * 12 + [up] * 12)
                    edges = [edge for ids in lists for edge in dict.fromkeys((ids[0], ids[-1]))]
                    self.assertEqual([*dict.fromkeys(self.cursors[:13])], edges)
                    self.assertEqual([*dict.fromkeys(self.cursors[12:])], edges[::-1])

    def test_the_text_before_a_list_is_in_view_when_the_cursor_comes_down_into_it(self) -> None:
        for name in self.SCREENS:
            with self.subTest(name):
                screen, lists = self.walk(name, ["down"] * 40, rows=12)
                firsts = [ids[0] for ids in lists[1:]]
                blocks = screen["blocks"]
                before = [[cell_text(line) for line in blocks[n - 1]["lines"]] for n, block in enumerate(blocks)
                          if cursor_rows({"blocks": [block]})][1:]
                self.assertEqual(len(self.bodies()), len(self.cursors))
                for first, texts in zip(firsts, before, strict=True):
                    body = self.bodies()[self.cursors.index(first)]
                    for text in texts:
                        self.assertIn("  " + text, body)


class HelpTest(Base):
    """The help over the golden dashboard, which has more keys than a terminal of 24 lines shows at once. The
    terminal is as wide as the client is judged at, where what an action does is one line beside its label."""

    SCROLLS = "Movement keys scroll; any other key closes."
    CLOSES = "Any key closes this help."
    WIDE = 140

    def run_help(self, keys: Sequence[Keystroke | Resize]) -> list[list[str]]:
        """The inner lines of the help in every frame drawn from the first `?` on; none where it is closed."""
        home = golden("ui.home.regular.response.json")
        self.run_keys(["?", *keys], scripted(**{"ui.home": home}), columns=self.WIDE)
        return [[line.split("│")[1].strip() for line in frame if line.count("│") == 2]
                for _, frame in self.term.frames[1:]]

    def keys_listed(self) -> list[str]:
        """Every line of the help of the screen on top, as the box shows it."""
        actions = self.app.c.screen["actions"]
        inside = views.box_width(self.WIDE, views.Helped.of(actions).most()) - 4
        return ["".join(text for text, _ in line).strip() for line in views.help_lines(actions, inside) if line]

    def test_each_key_that_moves_scrolls_it_to_its_end_and_every_line_is_shown_on_the_way(self) -> None:
        for key, presses in (("down", 15), ("j", 15), ("pagedown", 3), ("shiftdown", 3), ("J", 3), ("end", 2),
                             ("G", 2)):
            with self.subTest(key):
                frames = self.run_help([key] * presses)
                listed = self.keys_listed()
                self.assertGreater(len(listed) + 2, 22, "it does not fit")
                self.assertEqual(self.core.methods(), ["ui.home"])
                self.assertEqual((frames[0][0], frames[0][-1]), ("Moving in a list", self.SCROLLS))
                self.assertEqual(sorted({line for frame in frames for line in frame} - {"", self.SCROLLS}),
                                 sorted(set(listed)))
                for at in ("A Accounts Lists the accounts:", "E Export Saves", "F Apply a file Loads settings",
                           "Keys everywhere", "q Esc", "?"):
                    self.assertTrue(any(" ".join(line.split()).startswith(at) for line in frames[-1]), at)
                # It stops at its last line, which is above the line that stays.
                self.assertEqual(frames[-1][-2:], [listed[-1], self.SCROLLS])
                self.assertEqual(frames[-1], frames[-2])
                for frame in frames:
                    self.assertEqual(len(frame), 22)

    def test_it_scrolls_back_and_opens_at_its_top_again(self) -> None:
        top, end, up, *rest = self.run_help(["G", "up", "K", "G", "g", "G", "home", "x", "?"])
        self.assertNotEqual(top, end)
        self.assertEqual(up[1:], end[:-2] + [self.SCROLLS])
        # A page up from there is more than there is above; x closes it, and is no key of the dashboard.
        self.assertEqual(rest, [top, end, top, end, top, [], top])
        self.assertEqual(self.core.methods(), ["ui.home"])

    def test_a_resize_keeps_it_open_and_within_what_the_new_size_shows(self) -> None:
        frames = self.run_help(["G", ("resize", self.WIDE, 30), ("resize", self.WIDE, 60),
                                ("resize", self.WIDE, 24)])
        listed = self.keys_listed()
        self.assertEqual(frames[2][-2:], [listed[-1], self.SCROLLS])
        self.assertEqual(len(frames[2]), 28)
        self.assertEqual(" ".join(frames[3]).split(), " ".join([*listed, self.CLOSES]).split())
        self.assertEqual(frames[4], frames[0])
        self.assertEqual(self.core.methods(), ["ui.home"])

    def test_on_a_help_that_fits_a_key_that_moves_changes_nothing_and_any_other_closes_it(self) -> None:
        self.run_keys(["?"])
        fits = self.term.lines
        self.assertIn(self.CLOSES, "\n".join(fits))
        self.assertNotIn(self.SCROLLS, "\n".join(fits))
        for key in (*app.STEPS, *app.PAGES):
            with self.subTest(key):
                self.assertEqual(self.run_keys(["?", key, key]), fits)
                self.assertNotIn(self.CLOSES, "\n".join(self.run_keys(["?", key, "z"])))
                self.assertEqual(self.core.methods(), ["ui.home"])


class ScrollTest(Base):
    """Screens taller than the terminal: what stays on screen and what the keys reach."""

    def run_long(self, keys: Sequence[Keystroke | Resize], *blocks: Block, columns: int = COLUMNS,
                 rows: int = 12, **extra: Json) -> list[str]:
        """Runs the keys on a screen of these blocks; returns the last frame's body lines."""
        home = dict(HOME, blocks=list(blocks or [ledger("a", 40)]), **extra)
        core = scripted(**{"ui.home": {"nav": "push", "screen": home}})
        return [line.rstrip() for line in self.run_keys(keys, core, columns, rows)[1:-2]]

    def test_down_to_the_last_row_shows_the_total(self) -> None:
        # The defect of gate G2: the cursor stopped on the last body line with the total out of reach below it.
        for keys in (["down"] * 39, ["down"] * 45, ["end"], ["j"] * 39 + ["end", "down"]):
            with self.subTest(keys=keys[-1], count=len(keys)):
                body = self.run_long(keys)
                self.assertEqual(self.cursor_line().split("  ")[0], "Shop a39")
                self.assertStartsWith(body[-1], "  Total a")
                self.assertEqual(self.app.c.top.cursor, "a39")

    def test_every_frame_has_the_total_last_the_header_first_and_the_cursor_between(self) -> None:
        keys = (["down"] * 41 + ["up"] * 41 + ["pagedown"] * 8 + ["pageup"] * 8
                + ["end", "home", "end", "pageup", "down", "home", "pagedown", "up", "end", "end", "home", "home"])
        self.run_long(keys)
        self.assertEqual(len(self.term.frames), len(keys) + 1)
        for n, body in enumerate(self.bodies()):
            with self.subTest(frame=n):
                self.assertStartsWith(body[0], "  Merchant")
                self.assertStartsWith(body[-1], "  Total a")
                self.assertEqual(len([line for line in body[1:-1] if line.startswith(">")]), 1)

    def test_three_totals_stay_on_the_last_three_lines_under_the_cursor_row(self) -> None:
        keys = ["down"] * 41 + ["pageup"] * 12 + ["pagedown"] * 12 + ["home", "end", "up", "home"]
        self.run_long(keys, three_totals("a", 40))
        for n, body in enumerate(self.bodies()):
            with self.subTest(frame=n):
                self.assertEqual([line.split()[0] for line in body[-3:]], list(TOTALS))
                self.assertLess(next(k for k, line in enumerate(body) if line.startswith(">")), len(body) - 3)
        self.run_long(["pagedown"] * 20, three_totals("a", 40))
        self.assertEqual(sorted({shop for body in self.bodies() for shop in self.shops(body)}),
                         sorted(f"Shop a{n}" for n in range(40)))

    def test_paging_shows_every_row(self) -> None:
        pages = 7
        self.run_long(["pagedown"] * pages + ["pageup"] * pages)
        down, up = self.bodies()[:pages + 1], self.bodies()[pages:]
        everything = [f"Shop a{n}" for n in range(40)]
        self.assertEqual(sorted({shop for body in down for shop in self.shops(body)}), sorted(everything))
        self.assertEqual(sorted({shop for body in up for shop in self.shops(body)}), sorted(everything))
        for before, after in zip(down, down[1:]):
            self.assertTrue(set(self.shops(before)) & set(self.shops(after)) or before == after)
        self.assertEqual(self.shops(down[-1])[-1], "Shop a39")
        self.assertEqual(self.shops(up[-1])[0], "Shop a0")

    def test_home_and_end_go_to_the_ends_of_the_list(self) -> None:
        body = self.run_long(["end"])
        self.assertEqual((self.shops(body)[0], self.cursor_line().split("  ")[0]), ("Shop a33", "Shop a39"))
        body = self.run_long(["end", "home"])
        self.assertEqual((self.shops(body)[-1], self.cursor_line().split("  ")[0]), ("Shop a6", "Shop a0"))

    def test_the_keys_a_laptop_has_move_as_the_keys_they_stand_for(self) -> None:
        # Shift with an arrow, and J and K, are PageDown and PageUp; g and G are Home and End, a second time too.
        keys = ["pagedown"] * 4 + ["pageup"] * 2 + ["end", "end", "pageup", "home", "home", "end", "pagedown"]
        head = {"type": "text", "lines": [f"Head {n}" for n in range(15)]}
        tail = {"type": "text", "lines": [f"Line {n}" for n in range(30)]}
        for name, blocks in (("one list", [ledger("a", 40)]), ("between texts", [head, ledger("a", 12), tail])):
            self.run_long(keys, *blocks)
            frames = self.term.frames
            self.assertGreater(len({tuple(frame) for _, frame in frames}), 5)
            for stand in ({"pagedown": "shiftdown", "pageup": "shiftup"},
                          {"pagedown": "J", "pageup": "K", "home": "g", "end": "G"}):
                with self.subTest(name, down=stand["pagedown"]):
                    self.run_long([stand.get(key, key) for key in keys], *blocks)
                    self.assertEqual(self.term.frames, frames)
                    self.assertEqual(self.core.methods(), ["ui.home"])

    def test_tab_changes_which_total_is_pinned(self) -> None:
        blocks = [ledger("a", 20, "multi"), ledger("b", 20)]
        self.assertStartsWith(self.run_long([], *blocks)[-1], "  Total a")
        body = self.run_long(["tab"], *blocks)
        self.assertEqual((body[-2].split("  ")[0], body[-1][:9]), ("> Shop b0", "  Total b"))
        self.assertIn("  Total a", [line[:9] for line in body])
        body = self.run_long(["tab", "down", "tab"], *blocks)
        self.assertEqual((body[1].split("  ")[0], body[-1][:9]), ("> Shop a0", "  Total a"))
        self.assertNotIn("  Total b", [line[:9] for line in body])

    def test_down_from_the_last_cursor_row_reaches_the_end_of_the_screen(self) -> None:
        tail = {"type": "text", "lines": [f"Line {n}" for n in range(30)]}
        body = self.run_long(["down"] * 2, ledger("a", 3), tail)
        self.assertEqual((self.cursor_line().split("  ")[0], body[-1]), ("Shop a2", "  Line 2"))
        self.run_long(["down"] * 2 + ["down"] * 27, ledger("a", 3), tail)
        ends = [body[-1] for body in self.bodies()[3:]]
        self.assertEqual(ends, [f"  Line {n}" for n in range(3, 30)])
        self.assertEqual(self.app.c.top.cursor, "a2")
        self.assertEqual(self.run_long(["down"] * 40, ledger("a", 3), tail)[-1], "  Line 29")
        self.assertEqual(self.run_long(["end", "end"], ledger("a", 3), tail)[-1], "  Line 29")
        self.assertEqual(self.run_long(["end", "pagedown", "pagedown"], ledger("a", 3), tail)[-1], "  Line 14")
        body = self.run_long(["end", "end", "up"], ledger("a", 3), tail)
        self.assertEqual((self.cursor_line().split("  ")[0], body[0][:10]), ("Shop a1", "  Merchant"))

    def test_a_second_list_without_a_cursor_can_be_scrolled_to_its_end(self) -> None:
        blocks = [ledger("a", 3), ledger("b", 30, "none")]
        body = self.run_long(["end"], *blocks)
        self.assertEqual((self.cursor_line().split("  ")[0], body[-1][:9]), ("Shop a2", "  Shop b1"))
        body = self.run_long(["end"] + ["down"] * 60, *blocks)
        self.assertEqual([line[:10].rstrip() for line in body[-2:]], ["  Shop b29", "  Total b"])
        self.assertEqual(self.app.c.top.cursor, "a2")

    def test_from_the_edge_of_a_list_the_cursor_goes_into_the_next_with_what_is_between_in_view(self) -> None:
        # The defect of WP-45: Down scrolled the screen at the last row, and the cursor never left its list.
        blocks = [ledger("a", 3), {"type": "text", "lines": [f"Line {n}" for n in range(30)]}, ledger("b", 3)]
        for down, up in (("down", "up"), ("pagedown", "pageup")):
            with self.subTest(down):
                body = self.run_long(["end", down], *blocks)
                self.assertEqual([line[:10].rstrip() for line in body],
                                 [*(f"  Line {n}" for n in range(25, 30)), "", "  Merchant", "> Shop b0", "  Total b"])
                body = self.run_long(["end", down, up], *blocks)
                self.assertEqual([line[:10].rstrip() for line in body],
                                 ["  Merchant", "> Shop a2", "  Total a", "", *(f"  Line {n}" for n in range(5))])
        self.run_long(["end"] + ["down"] * 40 + ["up"] * 40, *blocks)
        self.assertEqual(self.cursors[1:], ["a2", "b0", "b1", *["b2"] * 38, "b1", "b0", "a2", "a1", *["a0"] * 36])

    def test_up_from_the_first_row_scrolls_to_what_is_above_it(self) -> None:
        blocks = [{"type": "text", "lines": [f"Line {n}" for n in range(5)]}, ledger("a", 40)]
        body = self.run_long(["end", "home"], *blocks)
        self.assertEqual([line[:10].rstrip() for line in body[:2]], ["  Merchant", "> Shop a0"])
        body = self.run_long(["end", "home", "up", "up"], *blocks)
        self.assertEqual([line[:10].rstrip() for line in body[:4]], ["  Line 4", "", "  Merchant", "> Shop a0"])
        self.assertEqual(self.run_long(["end", "home", "home"], *blocks)[0], "  Line 0")

    def test_a_head_taller_than_the_terminal_opens_at_its_top(self) -> None:
        detail = {"type": "detail", "groups": [{"items": [{"label": f"Label {n}", "value": f"Value {n}"}
                                                          for n in range(30)]}]}
        text = {"type": "text", "lines": [f"Line {n}" for n in range(30)]}
        for head, first in ((detail, "  Label 0   Value 0"), (text, "  Line 0")):
            with self.subTest(first=first):
                body = self.run_long([], head, ledger("a", 40))
                self.assertEqual(body[0], first)
                self.assertStartsWith(body[-1], "  Total a")
                self.assertFalse([line for line in body if line.startswith((">", "  Merchant", "  Shop"))])
                self.assertEqual(self.app.c.top.cursor, "a0")
                self.run_long(["down"], head, ledger("a", 40))
                self.assertEqual(self.cursor_line().split("  ")[0], "Shop a1")

    def test_up_and_home_from_the_first_cursor_row_reach_the_start_of_the_screen(self) -> None:
        blocks = [{"type": "text", "lines": [f"Line {n}" for n in range(30)]}, ledger("a", 40)]
        body = self.run_long(["down", "up"], *blocks)
        self.assertEqual((self.cursor_line().split("  ")[0], body[0]), ("Shop a0", "  Line 26"))
        self.run_long(["down", "up"] + ["up"] * 26, *blocks)
        self.assertEqual([body[0] for body in self.bodies()[3:]], [f"  Line {n}" for n in reversed(range(26))])
        self.assertEqual(self.run_long(["down", "up"] + ["k"] * 40, *blocks)[0], "  Line 0")
        self.assertEqual(self.run_long(["down", "up", "home"], *blocks)[0], "  Line 0")
        self.assertEqual(self.run_long(["end", "home", "home"], *blocks)[0], "  Line 0")
        self.assertEqual(self.run_long(["down", "up", "pageup", "pageup"], *blocks)[0], "  Line 14")
        self.assertEqual(self.app.c.top.cursor, "a0")
        body = self.run_long(["end", "home", "home", "down"], *blocks)
        self.assertEqual((self.cursor_line().split("  ")[0], body[-1][:9]), ("Shop a1", "  Total a"))
        body = self.run_long(["end", "home", "home", "down", "up"], *blocks)
        self.assertEqual([line[:10].rstrip() for line in body[-3:]], ["> Shop a0", "  Shop a1", "  Total a"])

    def test_the_top_and_the_bottom_of_a_list_between_others_stay_in_it(self) -> None:
        blocks = [ledger("a", 3), {"type": "text", "lines": [f"Line {n}" for n in range(30)]}, ledger("b", 3),
                  ledger("c", 3)]
        self.run_long(["tab", "home", "home", "end", "end", "end"], *blocks)
        self.assertEqual(self.cursors[1:], ["b0", "b0", "b0", "b2", "b2", "b2"])
        self.assertEqual(self.cursor_line().split("  ")[0], "Shop b2")

    def test_without_cursor_rows_the_keys_scroll_under_the_pinned_lines(self) -> None:
        blocks = [ledger("a", 40, "none")]
        self.assertEqual(self.shops(self.run_long(["down", "j"], *blocks)), [f"Shop a{n}" for n in range(2, 9)])
        self.assertEqual(self.shops(self.run_long(["pagedown"], *blocks)), [f"Shop a{n}" for n in range(6, 13)])
        self.assertEqual(self.shops(self.run_long(["end"], *blocks)), [f"Shop a{n}" for n in range(33, 40)])
        self.assertEqual(self.shops(self.run_long(["end", "pageup", "k"], *blocks)),
                         [f"Shop a{n}" for n in range(26, 33)])
        for n, body in enumerate(self.bodies()):
            with self.subTest(frame=n):
                self.assertEqual((body[0][:10], body[-1][:9]), ("  Merchant", "  Total a"))

    def test_tiny_terminals_never_fail(self) -> None:
        keys = (["up", "home", "pageup"] + ["down"] * 12 + ["pagedown", "pagedown", "end", "end", "down", "tab", "end",
                                                    "pageup", "home", "up", "tab", "tab", "home", "home", "up", "?", "x"])
        blocks = [{"type": "text", "lines": [f"Line {n}" for n in range(12)]}, three_totals("a", 12),
                  {"type": "text", "lines": ["Between the lists"]}, ledger("b", 12, "multi"), ledger("c", 12, "none")]
        # A width too narrow for a column and one that has several, at the heights from no body line to room
        # for a row, three totals and a header, and at one that has rows between.
        for columns, rows in itertools.product((10, 80), (3, 4, 6, 8, 9)):
            self.run_long(keys, *blocks, columns=columns, rows=rows,
                          subtitle="March 2026 · Card · statement text · with hidden")
            self.assertEqual(len(self.term.frames), len(keys) + 1, f"{columns} x {rows}")
            self.assertEqual({len(frame) for _, frame in self.term.frames}, {rows}, f"{columns} x {rows}")


class PagingTest(Base):
    """A list that the core sends ten rows at a time, in a terminal whose body is nine lines: the header, seven
    rows and the total (07 §3)."""

    def run_paged(self, keys: Sequence[Keystroke | Resize], count: int = 30, failures: int = 0,
                  then: Sequence[Block] = ()) -> list[str]:
        """Runs the keys on a screen of one list of so many rows, and after it the blocks of `then`; the first
        so many `more` calls fail. Returns the last frame's body lines."""
        first, page = pages(ledger("a", count), 10)
        failing = [TransportError("cannot reach the core")] * failures
        home = dict(HOME, blocks=[first, *then], status=f"{count} rows")
        core = scripted(**{"ui.home": {"nav": "push", "screen": home},
                       "ui.home.more": lambda params: failing.pop() if failing else page(params)})
        return [line.rstrip() for line in self.run_keys(keys, core, rows=12)[1:-2]]

    def loaded(self) -> list[str]:
        return [row["cells"][0] for row in self.app.c.screen["blocks"][0]["rows"]]

    def status(self) -> str:
        return self.term.lines[-1].rstrip()

    def test_a_page_is_fetched_when_the_window_comes_within_its_own_height_of_the_last_row(self) -> None:
        # The first page with its header and total is twelve lines, three more than the window: the second is
        # fetched before anything is drawn. The third comes once the window has scrolled four lines, which the
        # tenth Down makes it do.
        for downs, calls, status in ((0, 2, "20 loaded so far · 30 rows"), (9, 2, "20 loaded so far · 30 rows"),
                                     (10, 3, "30 rows"), (29, 3, "30 rows"), (40, 3, "30 rows")):
            with self.subTest(downs=downs):
                self.run_paged(["down"] * downs)
                self.assertEqual(self.core.methods(), ["ui.home"] + ["ui.home.more"] * (calls - 1))
                self.assertEqual([params.get("after") for _, params in self.core.calls], [None, 10, 20][:calls])
                self.assertEqual(self.status(), status)
                self.assertEqual(self.loaded(), [f"Shop a{n}" for n in range(calls * 10)] + ["Total a"])
                self.assertEqual(self.cursor_line().split("  ")[0], f"Shop a{min(downs, 29)}")

    def test_the_header_and_the_total_stay_where_they_are_while_rows_arrive(self) -> None:
        downs = 8
        self.run_paged(["pagedown"] * downs + ["pageup"] * 3 + ["end", "home"], count=45)
        self.assertEqual(self.core.methods(), ["ui.home"] + ["ui.home.more"] * 4)
        for n, body in enumerate(self.bodies()):
            with self.subTest(frame=n):
                self.assertStartsWith(body[0], "  Merchant")
                self.assertStartsWith(body[-1], "  Total a")
                self.assertEqual(len([line for line in body if line.startswith(">")]), 1)
        seen = [shop for body in self.bodies()[:downs + 1] for shop in self.shops(body)]
        self.assertEqual(sorted(set(seen), key=seen.index), [f"Shop a{n}" for n in range(45)])

    def test_end_fetches_what_is_left_and_goes_to_the_last_row(self) -> None:
        for key in ("end", "G"):
            with self.subTest(key):
                body = self.run_paged([key], count=45)
                self.assertEqual(self.core.methods(), ["ui.home"] + ["ui.home.more"] * 4)
                self.assertEqual([params.get("after") for _, params in self.core.calls], [None, 10, 20, 30, 40])
                self.assertEqual((self.cursor_line().split("  ")[0], body[-1][:9], self.status()),
                                 ("Shop a44", "  Total a", "45 rows"))
                self.assertEqual(self.loaded(), [f"Shop a{n}" for n in range(45)] + ["Total a"])

    def test_a_page_key_fetches_rows_as_page_down_does(self) -> None:
        for key in ("pagedown", "shiftdown", "J"):
            with self.subTest(key):
                self.run_paged([key] * 3, count=45)
                self.assertEqual(self.core.methods(), ["ui.home"] + ["ui.home.more"] * 3)
                self.assertEqual(self.cursor_line().split("  ")[0], "Shop a18")

    def test_the_cursor_leaves_a_list_for_the_next_only_from_its_last_row_fetched_as_without_one(self) -> None:
        for downs, calls, cursor in ((9, 2, "a9"), (10, 3, "a10"), (29, 3, "a29"), (30, 3, "b0"), (31, 3, "b1")):
            with self.subTest(downs=downs):
                self.run_paged(["down"] * downs, then=[ledger("b", 3)])
                self.assertEqual(self.core.methods(), ["ui.home"] + ["ui.home.more"] * (calls - 1))
                self.assertEqual((self.cursors[-1], self.loaded()[calls * 10 - 1]), (cursor, f"Shop a{calls * 10 - 1}"))
        self.run_paged(["down"] * 12 + ["pagedown"] * 3, failures=40, then=[ledger("b", 3)])
        self.assertEqual((self.cursors[-1], len(self.loaded())), ("a9", 11))
        self.assertStartsWith(self.status(), "cannot reach the core ")

    def test_a_reload_on_the_third_page_brings_back_the_row_the_cursor_was_on(self) -> None:
        self.run_paged(["down"] * 25 + ["r"], count=45)
        self.assertEqual(self.core.methods(), ["ui.home"] + ["ui.home.more"] * 3 + ["ui.home"] + ["ui.home.more"] * 3)
        self.assertEqual(self.cursor_line().split("  ")[0], "Shop a25")
        self.assertEqual(self.status(), "40 loaded so far · 45 rows")

    def test_a_more_that_fails_leaves_the_rows_shows_the_error_and_is_made_again_at_the_next_key(self) -> None:
        self.run_paged([], failures=1)
        self.assertEqual((self.core.methods(), self.status().split("   ")[0], self.status().split("   ")[-1].strip()),
                         (["ui.home", "ui.home.more"], "cannot reach the core", "10 loaded so far · 30 rows"))
        self.assertEqual(self.loaded(), [f"Shop a{n}" for n in range(10)] + ["Total a"])
        self.run_paged(["down"], failures=2)
        self.assertEqual(self.core.methods(), ["ui.home"] + ["ui.home.more"] * 2)
        self.assertStartsWith(self.status(), "cannot reach the core ")
        self.assertEqual(self.cursor_line().split("  ")[0], "Shop a1")
        self.run_paged(["down", "down"], failures=2)
        self.assertEqual(([params.get("after") for _, params in self.core.calls], self.status()),
                         ([None, 10, 10, 10], "20 loaded so far · 30 rows"))
        self.assertEqual(self.loaded(), [f"Shop a{n}" for n in range(20)] + ["Total a"])

    def test_end_on_a_list_whose_more_fails_goes_to_the_last_row_that_is_here(self) -> None:
        self.run_paged(["end"], failures=3)
        self.assertEqual(self.core.methods(), ["ui.home"] + ["ui.home.more"] * 3)
        self.assertEqual(self.cursor_line().split("  ")[0], "Shop a9")
        self.assertStartsWith(self.status(), "cannot reach the core ")

    def test_nothing_is_fetched_under_a_form_or_the_help(self) -> None:
        self.run_paged(["?", "x", "f"], failures=3)
        self.assertEqual(self.core.methods(), ["ui.home", "ui.home.more", "ui.home.more", "demo.form"])


class RefreshTest(Base):
    """`Screen.refresh` (05 §5), by the terminal's clock: a float among the keys is seconds in which nothing is
    typed, and nothing else moves it."""

    ASKING: Screen = HOME | {"refresh": {"after": 2, "call": call("assist.poll")}}

    def asking(self, keys: Sequence[Keystroke | float], poll: Answer, **answers: Answer) -> list[str]:
        """The methods called after the keys, on a dashboard that is refreshed every two seconds."""
        self.run_keys(keys, scripted(**{"ui.home": push(self.ASKING), "assist.poll": poll} | answers))
        return self.core.methods()

    def test_the_call_is_made_each_time_its_seconds_have_passed_whatever_is_typed_meanwhile(self) -> None:
        self.assertEqual(self.asking([1.5, "j", 0.25, "q"], {"nav": "none"}), ["ui.home"], "not before it is due")
        methods = self.asking([1.5, "j", 0.5, 1.75, "j", 0.25, 1.0, "q"], {"nav": "none"})
        self.assertEqual(methods, ["ui.home", "assist.poll", "assist.poll"])
        self.assertEqual([self.term.now(), self.cursor_line()], [5.0, "Row a3"])
        self.assertEqual(self.core.calls[1], ("assist.poll", {"client": CLIENT}))

    def test_an_answer_that_changes_nothing_leaves_the_message_that_is_shown(self) -> None:
        said = {"level": "info", "text": "Imported."}
        self.asking([2.0, "q"], {"nav": "none"}, **{"ui.home": push(self.ASKING, message=said)})
        self.assertEqual(self.core.methods(), ["ui.home", "assist.poll"])
        self.assertStartsWith(self.term.lines[-1], "Imported.")

    def test_what_the_call_answers_is_applied_as_any_other_and_a_screen_without_a_refresh_is_left_alone(self) -> None:
        methods = self.asking([2.0, 60.0, "esc", 1.75, "q"], push(DETAIL))
        self.assertEqual(methods, ["ui.home", "assist.poll", "ui.home"], "the screen it goes back to starts anew")
        self.assertEqual([frame[0].rstrip() for _, frame in self.term.frames], ["Home", "Detail", "Home"])

        failed = {"nav": "reload", "message": {"level": "warn", "text": "It failed."}}
        self.run_keys([2.0, 60.0, "q"], Core(push(self.ASKING), failed, push(HOME)))
        self.assertEqual(self.core.methods(), ["ui.home", "assist.poll", "ui.home"])
        self.assertStartsWith(self.term.lines[-1], "It failed.")

    def test_nothing_is_called_under_a_form_or_the_help_and_what_is_typed_into_the_form_is_kept(self) -> None:
        keys = [1.75, "f", "a", 60.0, "b", "esc", 1.75, "?", 60.0, "?", 1.75, 0.25, "q"]
        self.assertEqual(self.asking(keys, {"nav": "none"}), ["ui.home", "demo.form", "assist.poll"])
        self.assertEqual(self.term.now(), 1.75 + 60 + 1.75 + 60 + 2)
        self.assertTrue(any("ab" in line for _, frame in self.term.frames for line in frame))

    def test_a_call_that_fails_is_said_and_not_made_again_until_the_screen_is_loaded_again(self) -> None:
        down = TransportError("cannot reach https://core.invalid:8443 (connection refused)")
        methods = self.asking([2.0, 60.0, "r", 2.0, "q"], down)
        self.assertEqual(methods, ["ui.home", "assist.poll", "ui.home", "assist.poll"])
        self.assertStartsWith(self.term.lines[-1], "cannot reach")


class FormTest(Base):
    def submit(self) -> Params:
        """The values of the last submit of the form."""
        params = [p for m, p in self.core.calls if m == "txn.categorize"][-1]
        self.assertEqual(params["ref"], {"t": 1})
        return params["values"]

    def test_each_field_type_edited_and_submitted(self) -> None:
        keys = (["f", "H", "i", "!", "backspace", "left", "x", "tab", "right", "tab", " ", "tab"]
                + ["backspace"] * 5 + list("9.99") + ["down"] + ["backspace", "4", "tab"] + list("2026-03-09")
                + ["enter"])
        self.run_keys(keys)
        self.assertEqual(self.submit(), {"note": "Hxi", "category": "fun", "all": False, "amount": "9.99",
                                         "month": "2026-04", "date": "2026-03-09"})
        self.assertIsNone(self.app.c.form)

    def test_the_box_shows_fields_hints_and_submit(self) -> None:
        self.run_keys(["f"])
        box = "\n".join(self.term.lines)
        for words in ("Categorize", "Corner Bakery", "Note", "Category", "Food", "yes", "12.50  0.00",
                      "2026-03  YYYY-MM", "YYYY-MM-DD", "Tab completes", "Save", "Enter submits"):
            self.assertIn(words, box)

    def test_choice_narrows_as_you_type(self) -> None:
        self.run_keys(["f", "tab", "f", "u"])
        box = "\n".join(self.term.lines)
        self.assertIn("Fun", box)
        self.assertIn("Fuel", box)
        self.assertNotIn("Food", box)
        self.run_keys(["f", "tab", "f", "u", "e", "enter"])
        self.assertEqual(self.submit()["category"], "fuel")
        self.run_keys(["f", "tab", "z", "enter"])
        self.assertEqual(self.submit()["category"], "food")
        self.run_keys(["f", "tab", "right", "right", "left", "enter"])
        self.assertEqual(self.submit()["category"], "fun")

    def test_walking_down_the_budget_form_and_saving_sends_the_values_it_opened_with(self) -> None:
        """The form of an amount a month: Down on `For each` once made it an amount a year, saved as a twelfth."""
        form = golden("budget.form.regular.response.json")["form"]
        opened = {f["name"]: f["value"] for f in form["fields"]}
        self.assertEqual(opened["per"], "month")
        for keys in (["down"] * len(form["fields"]), ["down"] * 3 + ["up"] * 2 + ["down"] * 9, ["tab"] * 9):
            core = scripted(**{"demo.form": {"nav": "none", "form": form}, "budget.set": {"nav": "reload"}})
            self.run_keys(["f", *keys, "enter"], core)
            self.assertEqual(self.core.calls[-2], ("budget.set", form["submit"]["params"]
                                                   | {"values": opened, "client": CLIENT}))

    def test_toggle_keys(self) -> None:
        self.run_keys(["f", "tab", "tab", "n", "enter"])
        self.assertIs(self.submit()["all"], False)
        self.run_keys(["f", "tab", "tab", "n", "y", "enter"])
        self.assertIs(self.submit()["all"], True)

    def test_validation_errors_are_shown_and_values_kept(self) -> None:
        def answer(params: Params) -> UiResult:
            fields = [dict(f, value=params["values"].get(f["name"], f.get("value"))) for f in FORM["fields"]]
            fields[5]["error"] = "Not a date."
            return {"nav": "none", "form": dict(FORM, fields=fields)}
        core = scripted(**{"txn.categorize": answer})
        self.run_keys(["f", "tab", "tab", "tab", "tab", "tab"] + list("2026-02-30") + ["enter"], core)
        box = "\n".join(self.term.lines)
        self.assertIn("Not a date.", box)
        self.assertIn("2026-02-30", box)
        self.assertIsNotNone(self.app.c.form)

    TALL: Form = {"title": "Tall", "submit": call("tall.save"), "submit_label": "Save",
                  "fields": [{"name": f"f{n}", "label": f"Field {n}", "type": "text", "value": ""}
                             for n in range(15)]}

    def refusing(self, *wrong: int, message: str | None = None) -> Core:
        """A core whose tall form comes back with what was typed, an error on these fields and this message."""
        def answer(params: Params) -> UiResult:
            fields = [dict(f, value=params["values"][f["name"]]) for f in self.TALL["fields"]]
            for n in wrong:
                fields[n]["error"] = f"Field {n} is wrong."
            said = {"message": {"level": "error", "text": message}} if message else {}
            return {"nav": "none", "form": dict(self.TALL, fields=fields)} | said
        return scripted(**{"demo.form": {"nav": "none", "form": self.TALL}, "tall.save": answer})

    def test_a_tall_form_refused_on_its_last_field_shows_the_field_and_its_error(self) -> None:
        box = "\n".join(self.run_keys(["f", "tab", "enter"], self.refusing(14), rows=12))
        self.assertEqual(self.app.form.focus, 14)
        for words in ("> Field 14", "Field 14 is wrong.", "Enter submits"):
            self.assertIn(words, box)
        self.assertNotIn("Field 1 ", box)
        self.run_keys(["f", "tab", "enter", "x", "enter"], self.refusing(14), rows=12)
        self.assertEqual(self.core.calls[-1][1]["values"] | {"f14": ""}, {f"f{n}": "" for n in range(15)})
        self.assertEqual(self.core.calls[-1][1]["values"]["f14"], "x")

    def test_a_form_refused_on_two_fields_has_the_focus_on_the_first(self) -> None:
        box = "\n".join(self.run_keys(["f"] + ["tab"] * 12 + ["enter"], self.refusing(9, 3), rows=12))
        self.assertEqual(self.app.form.focus, 3)
        self.assertIn("> Field 3", box)
        self.assertIn("Field 3 is wrong.", box)

    def test_a_refusal_without_a_field_error_keeps_the_focus(self) -> None:
        keys = ["f"] + ["tab"] * 12 + ["enter"]
        box = "\n".join(self.run_keys(keys, self.refusing(message="It cannot be saved."), rows=12))
        self.assertEqual((self.app.form.focus, self.app.c.message["text"]), (12, "It cannot be saved."))
        self.assertIn("> Field 12", box)
        self.assertEqual(self.core.methods(), ["ui.home", "demo.form", "tall.save"])
        self.run_keys(["f"], self.refusing(), rows=12)
        self.assertEqual(self.app.form.focus, 0)

    def test_a_refused_form_in_a_short_terminal_never_fails(self) -> None:
        for columns in (10, 24, 50):
            for rows in range(1, 9):
                with self.subTest(columns=columns, rows=rows):
                    self.run_keys(["f", "tab", "enter", "x", "tab", "enter", "up"], self.refusing(14, 2), columns, rows)
                    self.assertEqual(self.app.form.focus, 1)

    def test_cancel(self) -> None:
        self.run_keys(["f", "x", "esc"])
        self.assertIsNone(self.app.c.form)
        self.assertEqual(self.core.methods(), ["ui.home", "demo.form"])
        self.assertEqual(self.term.lines[0].strip(), "Home")

    def test_a_confirmation(self) -> None:
        confirm = {"title": "Withdraw it?", "text": ["It goes away."], "fields": [], "submit": call("withdraw"),
                   "submit_label": "Withdraw", "destructive": True}
        answers = {"demo.form": {"nav": "none", "form": confirm}, "withdraw": {"nav": "pop"}}
        self.run_keys(["f"], scripted(**answers))
        self.assertIn("Enter confirms, Esc cancels.", "\n".join(self.term.lines))
        self.assertIn(("│ ", "bad"), self.term.cells[10])
        self.run_keys(["f", "j", "enter"], scripted(**answers))
        self.assertEqual(self.core.calls[2], ("withdraw", {"values": {}, "client": CLIENT}))
        self.run_keys(["f", "esc"], scripted(**answers))
        self.assertNotIn("withdraw", self.core.methods())

    def file_keys(self, *keys: Keystroke) -> list[Keystroke]:
        """Keys that open the form, go to its file field and type these."""
        return ["f"] + ["tab"] * 6 + list(keys)

    def test_file_completion_and_reading(self) -> None:
        exports = Path(self.folder, "exports")
        exports.mkdir()
        (exports / "invented-march.csv").write_bytes(b"date,amount\n")
        (exports / "invented-april.csv").write_bytes(b"x")
        self.run_keys(self.file_keys(*(self.folder + os.sep + "ex")) + ["tab", "tab"])
        self.assertIn("invented-april.csv  invented-march.csv", "\n".join(self.term.lines))
        self.run_keys(self.file_keys(*(self.folder + os.sep + "ex")) + ["tab"] + list("invented-m") + ["tab", "enter"])
        self.assertEqual(self.submit()["file"], {"name": "invented-march.csv",
                                                 "data_b64": base64.b64encode(b"date,amount\n").decode()})

    def test_a_missing_file_is_a_field_error(self) -> None:
        self.run_keys(self.file_keys(*(self.folder + os.sep + "nope.csv")) + ["tab"])
        self.assertIn("No file matches.", "\n".join(self.term.lines))
        self.run_keys(self.file_keys(*(self.folder + os.sep + "nope.csv")) + ["enter"])
        self.assertEqual(self.core.methods(), ["ui.home", "demo.form"])
        self.assertIn("No such file", "\n".join(self.term.lines))
        self.assertIsNotNone(self.app.c.form)

    def test_an_empty_file_field_is_left_out(self) -> None:
        self.run_keys(["f", "enter"])
        self.assertNotIn("file", self.submit())


if __name__ == "__main__":
    unittest.main()
