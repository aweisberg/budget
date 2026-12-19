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
import tempfile
import unittest
from collections.abc import Iterable, Iterator, Sequence
from pathlib import Path

from budget_tui import layout, views
from budget_tui.layout import STROKE, struck, width
from budget_tui.protocol import Block, FileValue, Form, FormField, Json, ListBlock, Screen, Style, UiResult
from budget_tui.term import COLUMNS, STYLES, Key, Line
from tests import support
from tests.support import LIST, LONG, WRAPPED, drawable, golden, ledger, three_totals


def text(lines: Iterable[Line]) -> list[str]:
    return ["".join(t for t, _ in line) for line in lines]


def screen(*blocks: Block, **extra: Json) -> Screen:
    """An invented screen of these blocks, and whatever else it is given."""
    return support.screen("x", *blocks) | {"title": "Invented"} | extra


class LooksTest(unittest.TestCase):
    """The one table of looks (07 §3): every style of the protocol has one, and one it does not know is normal."""

    def test_every_style_has_a_look(self) -> None:
        self.assertEqual(set(STYLES), set(Style))

    def test_the_kinds_of_a_transaction_are_colours_and_plain_without_them(self) -> None:
        kinds = (Style.PAYMENT, Style.TRANSFER, Style.MONEY_IN, Style.EXCLUDED)
        self.assertEqual({style.value: STYLES[style].drawn(True) for style in kinds},
                         {"payment": ("cyan", ()), "transfer": ("magenta", ()), "money_in": ("blue", ("bold",)),
                          "excluded": ("yellow", ())})
        self.assertEqual({STYLES[style].drawn(False) for style in kinds}, {(None, ())})
        # A refund is the style there was, and a spend has none.
        self.assertEqual(STYLES[Style.GOOD].drawn(True), ("green", ()))

    def test_the_other_styles_keep_their_attributes_for_a_terminal_without_colours(self) -> None:
        self.assertEqual({style.value: STYLES[style].drawn(False) for style in Style},
                         {"normal": (None, ()), "muted": (None, ("dim",)), "strong": (None, ("bold",)),
                          "accent": (None, ("bold",)), "good": (None, ()), "warn": (None, ("bold",)),
                          "bad": (None, ("reverse",)), "payment": (None, ()), "transfer": (None, ()),
                          "money_in": (None, ()), "excluded": (None, ()), "struck": (None, ("dim",)),
                          "cursor": (None, ("reverse",)), "header": (None, ("underline",))})
        self.assertEqual({style.value: STYLES[style].drawn(True) for style in Style if not STYLES[style].colour},
                         {"normal": (None, ()), "muted": (None, ("dim",)), "strong": (None, ("bold",)),
                          "struck": (None, ("dim",)), "cursor": (None, ("reverse",)),
                          "header": (None, ("underline",))})

    def test_a_style_the_client_does_not_know_is_drawn_as_normal(self) -> None:
        self.assertEqual(views.style_of({"text": "$5.00", "style": "sparkling"}), Style.NORMAL)
        self.assertEqual(views.style_of({"text": "$5.00", "style": "money_in"}), Style.MONEY_IN)
        self.assertEqual(views.style_of("$5.00"), Style.NORMAL)
        rows = [{"id": "r1", "kind": "data", "cells": ["Paycheck", {"text": "$5.00", "style": style}]}
                for style in ("sparkling", "money_in")]
        drawn = [[style for text, style in line if "$5.00" in text]
                 for line in views.render(screen(dict(LIST, rows=rows)), 80, 6)[0]]
        self.assertEqual([styles for styles in drawn if styles], [[Style.NORMAL], [Style.MONEY_IN]])


class StruckTest(unittest.TestCase):
    """A row whose cells are struck through is drawn where the row would be without it, at every size."""

    PLAIN = dict(LIST, rows=[*ledger("a", 6, total=False)["rows"], LIST["rows"][1], *ledger("b", 6)["rows"]])
    STRUCK = dict(PLAIN, rows=[dict(row, cells=[{"text": views.text_of(cell), "style": "struck"}
                                                for cell in row["cells"]]) if row.get("id") == "r1" else row
                               for row in PLAIN["rows"]])

    def test_at_every_size_the_screen_is_the_one_without_the_strokes_and_each_stroke_is_on_a_character(self) -> None:
        for w, h, cursor in itertools.product((20, 80, 140, 160), (6, 12, 30), ("a0", "r1")):
            with self.subTest(w=w, h=h, cursor=cursor):
                plain = text(views.render(screen(self.PLAIN), w, h, cursor=cursor)[0])
                lines = text(views.render(screen(self.STRUCK), w, h, cursor=cursor)[0])
                self.assertEqual([line.replace(STROKE, "") for line in lines], plain)
                self.assertEqual([width(line) for line in lines], [w] * h)
                self.assertNotRegex("\n".join(lines), f"(^|[ {layout.ELLIPSIS}]){STROKE}")

    def test_the_row_is_muted_and_under_the_cursor_it_is_the_cursor_row_still_struck(self) -> None:
        for cursor, styles in (("a0", {"struck"}), ("r1", {"cursor"})):
            row = next(line for line in views.render(screen(self.STRUCK), 80, 30, cursor=cursor)[0]
                       if STROKE in text([line])[0])
            self.assertEqual(({style for t, style in row if STROKE in t}, text([row])[0].split()[-8:]),
                             (styles, [struck(word) for word in "Corner Bakery -$12.50 Food Mar 9 a note".split()]))
        self.assertEqual(STYLES[Style.STRUCK], STYLES[Style.MUTED])

    def test_a_box_over_a_struck_row_leaves_each_stroke_with_its_character(self) -> None:
        """What a box covers goes with its strokes, and the first character beside the box has none of them."""
        line = [("  ", "normal"), (struck("Corner Bakery"), "struck"), (struck("-$12.50"), "struck")]
        for a, b in itertools.product(range(0, 23), repeat=2):
            with self.subTest(a=a, b=b):
                part = "".join(t for t, _ in views.cut(line, a, b))
                self.assertEqual(part, struck(("  Corner Bakery-$12.50")[a:b]))
        form = views.FormState({"title": "Invented form", "submit": {"method": "x", "params": {}}, "fields": []})
        for w in (30, 50, 80):
            lines = text(views.render(screen(self.STRUCK), w, 30, form=form)[0])
            self.assertEqual([width(line) for line in lines], [w] * 30)
            self.assertNotRegex("\n".join(lines), f"(^|[ │─┌┐└┘]){STROKE}")


class StatusTest(unittest.TestCase):
    """The last line: what the screen says of itself, and before it how much of an unfinished list is here."""

    def status(self, *blocks: ListBlock, status: str | None = "1,214 transactions", w: int = 60) -> str:
        screen = {"blocks": list(blocks)} | ({"status": status} if status else {})
        return "".join(text for text, _ in views.render(screen, w, 6)[0][-1]).rstrip()

    def test_a_list_with_more_to_come_says_how_many_rows_are_here(self) -> None:
        more = {"more": {"method": "screen.transactions.more", "params": {"after": 1200}}}
        unfinished = dict(ledger("a", 1200), **more)
        self.assertEqual(self.status(ledger("a", 3)), "1,214 transactions")
        self.assertEqual(self.status(unfinished), "1,200 loaded so far · 1,214 transactions")
        self.assertEqual(self.status(unfinished, status=None), "1,200 loaded so far")
        self.assertEqual(self.status(ledger("b", 2), unfinished, dict(ledger("c", 5), **more)),
                         "1,200 loaded so far · 1,214 transactions")
        self.assertEqual(self.status(unfinished, w=30), "1,200 loaded so far · 1,214 t…")

    def test_the_total_rows_are_not_counted_and_a_list_without_rows_counts_none(self) -> None:
        more = {"more": {"method": "x.more", "params": {}}}
        self.assertEqual(self.status(dict(three_totals("a", 4), **more), status=None), "4 loaded so far")
        self.assertEqual(self.status(dict(ledger("a", 0, total=False), **more), status=None), "0 loaded so far")


class ShapeTest(unittest.TestCase):
    """Whatever is drawn is a line for each row of the terminal, each exactly as wide as the terminal, with and
    without help over it. Every golden result is drawn at the width the client is made for. At the other sizes
    only what decides the lines is drawn for every one: a body is cut to its space line by line whatever is
    in it, so the body of one screen of each method stands for the rest, and a form of each make for the
    others of it. The help says a screen's actions and nothing else of it, so one screen stands for those with
    the same."""

    CLIENT = ((COLUMNS, 24),)
    # A terminal narrower than the client is made for gets nothing of its own, and nothing fails in one: the
    # least there is and one of 80 columns. One line is all there is under three rows, three rows leave the
    # body none, most bodies are taller than ten and few than 24.
    ANY = tuple(itertools.product((1, 80, COLUMNS), (1, 3, 10, 24)))

    def assert_fills(self, name: str, result: UiResult, sizes: Iterable[tuple[int, int]],
                     helps: Sequence[int | None] = (None, 0)) -> None:
        """`helps` is each way to draw it: without the help, or with the help scrolled so many lines. No help is
        drawn over a form."""
        form = views.FormState(result["form"]) if "form" in result else None
        for w, h in sizes:
            for helped in helps if form is None else (None,):
                lines, _ = views.render(result.get("screen"), w, h, message=result.get("message"), form=form,
                                        help=None if helped is None else views.Help(scroll=helped))
                self.assertEqual([width(line) for line in text(lines)], [w] * (h if h >= 3 else 1),
                                 f"{name} at {w} x {h}, help {helped}")

    def test_every_golden_result_fills_the_terminal_the_client_is_made_for(self) -> None:
        helped: set[str] = set()
        for name, result in drawable():
            self.assert_fills(name, result, self.CLIENT, helps=(None,))
            if "screen" in result and (actions := json.dumps(result["screen"]["actions"])) not in helped:
                helped.add(actions)
                self.assert_fills(name, result, self.CLIENT, helps=(0,))
        self.assertGreater(len(helped), 40)

    def test_what_is_around_the_body_of_every_golden_screen_fills_a_terminal_of_any_size(self) -> None:
        """The title and the subtitle, which take a line or two by their text, the footer, the status and the
        message: each screen without its blocks, under the status it has with them, once for those that are
        then the same."""
        bare: dict[str, tuple[str, UiResult]] = {}
        for name, result in drawable():
            if (shown := result.get("screen")) is not None:
                around = result | {"screen": shown | {"blocks": [], "source": {}, "status": views.status_of(shown)}}
                bare.setdefault(json.dumps(around, sort_keys=True), (name, around))
        self.assertGreater(len(bare), 40)
        for name, result in bare.values():
            self.assert_fills(name, result, self.ANY, helps=(None,))

    def test_the_help_of_the_dashboard_scrolled_fills_a_terminal_of_any_size(self) -> None:
        home = golden("ui.home.regular.response.json")
        self.assert_fills("ui.home.regular", home, self.ANY, helps=(1, 7, 10 ** 9))

    def test_the_longest_screen_of_each_method_fills_a_terminal_of_any_size(self) -> None:
        def rows(result: UiResult) -> int:
            return sum(len(block.get("rows", [])) for block in result["screen"]["blocks"])

        longest: dict[str, tuple[str, UiResult]] = {}
        for name, result in drawable():
            if "screen" in result:
                method = result["screen"]["source"]["method"]
                if method not in longest or rows(result) > rows(longest[method][1]):
                    longest[method] = name, result
        self.assertGreater(len(longest), 12)
        for name, result in longest.values():
            self.assert_fills(name, result, self.ANY)

    def test_a_form_of_each_title_fields_and_errors_fills_a_terminal_of_any_size(self) -> None:
        makes: dict[Json, tuple[str, UiResult]] = {}
        for name, result in drawable():
            if (form := result.get("form")) is not None:
                make = form["title"], *((field["type"], "error" in field) for field in form["fields"])
                makes.setdefault(make, (name, result))
        self.assertGreater(len(makes), 40)
        for name, result in makes.values():
            self.assert_fills(name, result, self.ANY)

    def test_every_style_drawn_is_in_the_table(self) -> None:
        for name, result in drawable():
            form = views.FormState(result["form"]) if "form" in result else None
            lines, _ = views.render(result.get("screen"), 80, 24, message={"level": "warn", "text": "x"}, form=form)
            self.assertLessEqual({s for line in lines for _, s in line}, set(STYLES), name)

    def test_zero_size(self) -> None:
        self.assertEqual(views.render(screen(LIST), 0, 0), ([], 0))
        self.assertEqual(views.render(screen(LIST), 80, 0)[0], [])
        self.assertEqual(views.render(screen(LIST), 0, 24)[0], [])


class BlockTest(unittest.TestCase):
    def draw(self, *blocks: Block, w: int = 80, h: int = 24, **state: Json) -> list[str]:
        return text(views.render(screen(*blocks), w, h, **state)[0])

    def test_columns_with_header_group_total_cursor_and_marks(self) -> None:
        lines = self.draw(LIST, cursor="r1", marked={"r2"})
        row = "%s%s%-42s  %9s  %-8s  %-5s  %s"
        self.assertEqual([line.rstrip() for line in lines[1:6]], [
            row % (" ", " ", "Merchant", "Amount", "Category", "Date", "Note"),
            "  March",
            row % (">", " ", "Corner Bakery", "-$12.50", "Food", "Mar 9", "a note"),
            (row % (" ", "*", "Paycheck", "$2,500.00", "Money in", "Mar 9", "")).rstrip(),
            "  %-42s  %9s" % ("Total", "$2,487.50")])

    def test_the_sorted_column_says_which_way_in_the_header_and_is_wide_enough_to(self) -> None:
        def header(name: str, way: str) -> str:
            fields = [dict(f, sorted=way) if f["name"] == name else f for f in LIST["fields"]]
            return self.draw(dict(LIST, fields=fields))[1].rstrip()

        self.assertEqual(header("d", "descending"),
                         "  %-41s  %9s  %-8s  %-6s  %s" % ("Merchant", "Amount", "Category", "Date ▼", "Note"))
        self.assertEqual(header("a", "ascending"),
                         "  %-42s  %9s  %-8s  %-5s  %s" % ("Merchant", "▲ Amount", "Category", "Date", "Note"))
        self.assertEqual(header("m", "ascending"),
                         "  %-42s  %9s  %-8s  %-5s  %s" % ("Merchant ▲", "Amount", "Category", "Date", "Note"))

    def test_cursor_and_kinds_are_styled(self) -> None:
        lines = views.render(screen(LIST), 80, 24, cursor="r2")[0]
        self.assertEqual({s for _, s in lines[4]}, {"cursor"})
        self.assertEqual({s for t, s in lines[2] if t.strip()}, {"strong"})
        self.assertIn(("-$12.50", "bad"), [(t.strip(), s) for t, s in lines[3]])
        self.assertEqual({s for t, s in lines[5] if t.strip()}, {"strong"})

    def test_empty_list(self) -> None:
        self.assertEqual(self.draw(dict(LIST, rows=[]))[1].strip(), "Nothing yet.")
        self.assertEqual(self.draw({"type": "list", "fields": [], "rows": []})[1].strip(), "Nothing here.")

    def test_unknown_fields_and_short_rows_are_ignored(self) -> None:
        block = dict(LIST, sparkle=True, rows=[{"id": "x", "cells": ["Only a title"], "colour": "red"}])
        self.assertEqual(self.draw(block)[2].strip(), "Only a title")

    def test_detail_aligns_labels_per_group(self) -> None:
        lines = self.draw({"type": "detail", "groups": [
            {"items": [{"label": "A", "value": "one"}, {"label": "Longer", "value": "two"}]},
            {"title": "More", "items": [{"label": "B", "value": {"text": "x", "style": "good"}}]}]})
        self.assertEqual([line.rstrip() for line in lines[1:7]],
                         ["  A       one", "  Longer  two", "", "  More", "  B  x", ""])

    def test_long_detail_values_wrap(self) -> None:
        lines = self.draw({"type": "detail", "groups": [{"items": [{"label": "L", "value": "word " * 20}]}]}, w=30)
        self.assertEqual(lines[1].rstrip(), "  L  word word word word word")
        self.assertEqual(lines[2].rstrip(), "     word word word word word")

    def test_a_long_detail_title_wraps_and_a_value_keeps_its_spaces(self) -> None:
        lines = self.draw({"type": "detail", "groups": [{"title": "check (error, line 2): a date that is none",
                                                         "items": [{"label": "  1", "value": "a,b"},
                                                                   {"label": "> 2", "value": "c   d,e"}]}]}, w=30)
        self.assertEqual([line.rstrip() for line in lines[1:5]],
                         ["  check (error, line 2): a", "  date that is none", "    1  a,b", "  > 2  c   d,e"])

    def test_stats_on_one_line_and_wrapped_when_narrow(self) -> None:
        block = {"type": "stats", "items": [{"label": "Budgeted", "value": "$600.00"},
                                            {"label": "Spent", "value": {"text": "73%", "meter": 0.73},
                                             "note": "$438.00"},
                                            {"label": "Over", "value": {"text": "140%", "meter": 1.4}}]}
        self.assertEqual(self.draw(block)[1].rstrip(),
                         "  Budgeted $600.00   Spent 73% ███████░░░ ($438.00)   Over 140% █████████!")
        self.assertEqual([line.rstrip() for line in self.draw(block, w=40)[1:4]],
                         ["  Budgeted $600.00", "  Spent 73% ███████░░░ ($438.00)", "  Over 140% █████████!"])
        over = views.render(screen(block), 80, 24)[0][1]
        self.assertIn(("█████████!", "bad"), over)

    def test_text_wraps(self) -> None:
        lines = self.draw({"type": "text", "lines": ["one two three", {"text": "four", "style": "strong"}]}, w=11)
        self.assertEqual([line.rstrip() for line in lines[1:4]], ["  one two", "  three", "  four"])

    def test_unknown_block_draws_a_notice(self) -> None:
        self.assertIn("(sparkle) cannot be shown", self.draw({"type": "sparkle"})[1])
        self.assertEqual(self.draw("not a block", {"type": "text", "lines": ["after"]})[1].strip(), "after")

    def test_a_heading_sits_on_its_list(self) -> None:
        lines = self.draw({"type": "text", "lines": ["Heading"]}, dict(LIST, rows=[]))
        self.assertEqual([line.strip() for line in lines[1:3]], ["Heading", "Nothing yet."])


def grouped(count: int = 2) -> ListBlock:
    """An invented list with the fields of LIST whose group rows carry cells: two groups of so many rows, the
    second without a category or a date, then a total."""
    def rows(prefix: str) -> list[Json]:
        return [{"id": f"{prefix}{n}", "kind": "data", "cells": [f"Shop {prefix}{n}", f"-${n}.00", "Food", "Mar 9", ""]}
                for n in range(count)]

    return dict(LIST, select="row", rows=[
        {"id": "g", "kind": "group", "cells": ["March", "-$12,345.00", "2 shops", "Mar 31", "a long note"]},
        *rows("a"),
        {"kind": "group", "cells": ["April", "-$3.00", "", "", ""]},
        *rows("b"),
        {"kind": "total", "cells": ["Total", "-$12,348.00"]}])


class GroupTest(unittest.TestCase):
    """A group row that carries cells is drawn under the columns; a bare heading spans the line."""

    ROW = "  %-34s  %11s  %-8s  %-6s  %s"

    def draw(self, block: ListBlock, w: int = 80, h: int = 24, **state: Json) -> list[str]:
        return [line.rstrip() for line in text(views.render(screen(block), w, h, **state)[0])[1:-2]]

    def test_the_cells_of_a_group_row_are_under_their_columns(self) -> None:
        lines = self.draw(grouped(), cursor="a0")
        self.assertEqual(lines[:8], [
            self.ROW % ("Merchant", "Amount", "Category", "Date", "Note"),
            self.ROW % ("March", "-$12,345.00", "2 shops", "Mar 31", "a long note"),
            (">" + self.ROW[1:] % ("Shop a0", "-$0.00", "Food", "Mar 9", "")).rstrip(),
            (self.ROW % ("Shop a1", "-$1.00", "Food", "Mar 9", "")).rstrip(),
            (self.ROW % ("April", "-$3.00", "", "", "")).rstrip(),
            (self.ROW % ("Shop b0", "-$0.00", "Food", "Mar 9", "")).rstrip(),
            (self.ROW % ("Shop b1", "-$1.00", "Food", "Mar 9", "")).rstrip(),
            (self.ROW % ("Total", "-$12,348.00", "", "", "")).rstrip()])

    def test_a_group_row_shows_the_columns_the_list_shows_and_no_others(self) -> None:
        months = [f"M{n}" for n in range(1, 9)]
        fields = [{"name": "c", "title": "Category", "role": "title", "priority": 1},
                  *({"name": m, "title": m, "role": "value" if m == "M8" else "meta", "align": "right",
                     "priority": 2 if m == "M8" else 12 - n} for n, m in enumerate(months)),
                  {"name": "t", "title": "Sum", "role": "meta", "priority": 3, "align": "right"}]
        block = {"type": "list", "select": "row", "fields": fields, "rows": [
            {"kind": "group", "cells": ["Food", *(f"$9,{n}00.00" for n in range(1, 9)), "$99,999.00"]},
            {"id": "r", "kind": "data", "cells": ["Groceries", *(f"${n}00.00" for n in range(1, 9)), "$3,600.00"]}]}
        for w, shown in ((60, months[5:]), (80, months[3:]), (140, months)):
            with self.subTest(w=w):
                header, group, row = self.draw(block, w=w)[:3]
                self.assertEqual(header.split(), ["Category", *shown, "Sum"])
                self.assertEqual(group.split(), ["Food", *(f"$9,{m[1]}00.00" for m in shown), "$99,999.00"])
                self.assertEqual(row.split(), ["Groceries", *(f"${m[1]}00.00" for m in shown), "$3,600.00"])
                for title, cell in zip(header.split()[1:], group.split()[1:]):
                    self.assertEqual(group.index(cell) + len(cell), header.index(title) + len(title), title)

    def test_a_group_row_keeps_its_style_and_is_never_the_cursor_row(self) -> None:
        lines = views.render(screen(grouped()), 80, 24, cursor="g")[0]
        for n in (2, 5):
            self.assertEqual({style for t, style in lines[n] if t.strip()}, {"strong"})
        self.assertFalse([line for line in text(lines) if line.startswith(">")])
        self.assertEqual([views.Body.of(screen(grouped()), 80, cursor).cursor for cursor in ("g", "a0")], [None, 2])

    def test_a_bare_heading_spans_the_line(self) -> None:
        long = "A heading that says a good deal more than the title of any row beneath it does"
        for cells in ([long], [long, "", "", "", ""], ["", "", long, "", ""], [long, "-$5.00"]):
            with self.subTest(cells=cells):
                block = ledger("a", 3)
                plain = self.draw(block)
                block["rows"].insert(1, {"kind": "group", "cells": cells})
                drawn = self.draw(block)
                heading = "  ".join(c for c in cells if c)
                self.assertEqual(drawn[2], "  " + layout.truncate(heading, 78))
                self.assertEqual(drawn[:2] + drawn[3:], plain[:-1])

    def test_a_group_row_is_never_pinned_and_changes_no_page(self) -> None:
        block = ledger("a", 40)
        block["rows"][10:10] = [{"kind": "group", "cells": ["Later", "-$7.00", "", "", ""]}]
        block["rows"][-1:-1] = [{"kind": "group", "cells": ["Last", "-$8.00", "", "", ""]}]
        s = screen(block)
        for n in (0, 9, 10, 25, 39):
            with self.subTest(row=n):
                whole = text(views.render(s, 80, 100, cursor=f"a{n}")[0])[1:45]
                drawn, scroll = views.render(s, 80, 12, cursor=f"a{n}")
                body = text(drawn)[1:-2]
                self.assertEqual((body[0], body[-1]), (whole[0], whole[-1]))
                self.assertEqual(body[1:-1], whole[scroll + 1:scroll + 8])
        self.assertEqual(views.page(s, 80, 12, "a0"), views.page(screen(ledger("a", 40)), 80, 12, "a0"))


class ColumnTest(unittest.TestCase):
    """The columns that the lists of the golden screens get at 140 columns and more."""

    def lists(self, prefix: str = "") -> Iterator[tuple[str, ListBlock]]:
        for name, result in drawable():
            for block in result.get("screen", {}).get("blocks", []) if name.startswith(prefix) else []:
                if block.get("type") == "list" and block.get("rows"):
                    yield name, block

    def header(self, block: ListBlock, w: int) -> list[str]:
        """The titles of the columns the list is drawn with."""
        return [t.strip() for t, style in views.list_lines(block, w, None, ())[0].spans if style == "header"]

    def test_at_140_columns_a_transactions_list_shows_its_merchants_whole_and_leaves_the_description_out(self) -> None:
        (_, block), = self.lists("screen.transactions.wide.")
        self.assertEqual(self.header(block, COLUMNS), ["Merchant", "Amount", "Kind", "Category", "Date ▼", "Account"])
        drawn = "\n".join(text(line.spans for line in views.list_lines(block, COLUMNS, None, ())))
        merchants = [views.text_of(row["cells"][0]) for row in block["rows"] if row["kind"] == "data"]
        for merchant in merchants:
            self.assertIn(merchant, drawn)
        # Beside short merchants the description has room.
        short = dict(block, rows=[dict(row, cells=["Shop", *row["cells"][1:]]) for row in block["rows"]])
        self.assertEqual(self.header(short, COLUMNS)[-2:], ["Account", "Description"])

    def test_at_160_columns_every_field_that_fits_beside_a_short_title_is_shown(self) -> None:
        for name, block in self.lists():
            with self.subTest(name):
                fields = block["fields"]
                natural = layout.natural_widths(fields, block["rows"], views.text_of)
                title = next(i for i, f in enumerate(fields) if f.get("role") == "title")
                room = 160 - views.INDENT - min(natural[title], layout.TITLE_MIN)
                fitting = {title}
                for i in sorted(set(range(len(fields))) - {title}, key=lambda i: fields[i]["priority"]):
                    room -= layout.GAP + min(natural[i], layout.FIELD_MAX)
                    if room < 0:
                        break
                    fitting.add(i)
                self.assertEqual(self.header(block, 160),
                                 [layout.header(f) for i, f in enumerate(fields) if i in fitting])


class ChromeTest(unittest.TestCase):
    ACTIONS = [{"id": "o", "label": "Open", "key": "enter", "scope": "row"},
               {"id": "c", "label": "Categorize", "key": "c", "scope": "row"},
               {"id": "a", "label": "Categorize all", "key": "a", "scope": "selection"},
               {"id": "n", "label": "Next month", "key": "]", "scope": "screen"}]

    def test_title_footer_status_and_message(self) -> None:
        s = screen(LIST, subtitle="March", status="2 uncategorized", actions=self.ACTIONS)
        lines = text(views.render(s, 80, 10, message={"level": "error", "text": "It failed."})[0])
        self.assertEqual(lines[0].rstrip(), "Invented  March")
        self.assertEqual(lines[-2].rstrip(), "enter Open  c Categorize  a Categorize all  ] Next month  ? help")
        self.assertEqual(lines[-1], "It failed." + " " * 55 + "2 uncategorized")
        styled = views.render(s, 80, 10, message={"level": "error", "text": "It failed."})[0][-1]
        self.assertEqual(styled[0], ("It failed.", "bad"))

    SUBTITLE = "March 2026 · Card · statement text"

    def head(self, w: int, h: int = 12) -> list[str]:
        """The lines above a long list under a title and SUBTITLE."""
        lines = text(views.render(screen(ledger("a", 40), subtitle=self.SUBTITLE), w, h, cursor="a0")[0])
        return [line.rstrip() for line in lines[:next(n for n, line in enumerate(lines) if line[:2] == "  ")]]

    def test_a_subtitle_that_does_not_fit_beside_the_title_goes_under_it(self) -> None:
        s = screen(ledger("a", 40), subtitle=self.SUBTITLE)
        self.assertEqual(self.head(44), ["Invented  " + self.SUBTITLE])
        self.assertEqual(self.head(43), ["Invented", self.SUBTITLE])
        self.assertEqual(self.head(34), ["Invented", self.SUBTITLE])
        lines = views.render(s, 43, 12)[0]
        self.assertEqual([{style for t, style in line if t.strip()} for line in lines[:2]], [{"strong"}, {"muted"}])
        self.assertEqual(len(lines), 12)

    def test_the_body_gives_up_a_line_only_to_a_subtitle_that_needs_it(self) -> None:
        s = screen(ledger("a", 40), subtitle=self.SUBTITLE)
        for w, rows, page in ((44, 7, 6), (43, 6, 5)):
            with self.subTest(w=w):
                lines = text(views.render(s, w, 12, cursor="a0")[0])
                self.assertEqual(sum(line[2:].startswith("Shop a") for line in lines), rows)
                self.assertStartsWith(lines[-3], "  Total a")
                self.assertEqual(views.page(s, w, 12, "a0"), page)

    def test_a_subtitle_too_long_for_its_line_is_cut_in_the_middle(self) -> None:
        self.assertEqual(self.head(33), ["Invented", "March 2026 · Car…· statement text"])
        self.assertEqual(self.head(20), ["Invented", "March 2026…ment text"])

    def test_a_short_terminal_keeps_the_subtitle_beside_the_title(self) -> None:
        s = screen(ledger("a", 40), subtitle=self.SUBTITLE)
        self.assertEqual(self.head(43, 5), ["Invented", self.SUBTITLE])
        for h in (4, 3):
            with self.subTest(h=h):
                lines = text(views.render(s, 43, h, cursor="a0")[0])
                self.assertEqual(len(lines), h)
                self.assertEqual(lines[0], "Invented  March 2026 · Car…· statement text")
        for w in (1, 5, 8, 9, 10, 11, 12, 20):
            for h in (1, 2, 3, 4, 5, 6):
                with self.subTest(w=w, h=h):
                    lines = text(views.render(s, w, h, cursor="a3", scroll=5)[0])
                    self.assertEqual([width(line) for line in lines], [w] * (h if h >= 3 else 1))

    def test_footer_keeps_as_many_actions_as_fit(self) -> None:
        lines = text(views.render(screen(actions=self.ACTIONS), 40, 5)[0])
        self.assertEqual(lines[-2].rstrip(), "enter Open  c Categorize  ? help")

    def test_the_footer_of_every_golden_screen_of_a_period_says_its_period_keys(self) -> None:
        """A screen of a period has the period form, and each move while there is somewhere to move to: the
        core sends them first after the action the screen leads with, so that a footer of 80 columns has room
        for them, and labels them shortly, so that it has room for the first of the budget's and of the
        list's own. The list of transactions has the search next, and a search the key that clears it: only
        then, with a move both ways, is there no room for the list's own. Nor is there where what can be done
        about Claude now leads them all (03 §7.1), or where asking Claude follows the screen's first action:
        the period's keys still fit after it.

        The dashboard leads with the three actions a phone shows (10 §5) and has its search after two more,
        so its footer is looked at in the 140 columns the client is made for (07). Where something of Claude's
        leads it and asking Claude stands after Uncategorized, the two take the room the search had, whose key
        the help still lists."""
        own = {"ui.home": "enter Open", "screen.budget": "e Set budget", "screen.spending": None,
               "screen.transactions": "c Categorize"}
        of_a_period, searching, full = set(), set(), 0
        for name, result in drawable():
            actions = {a["id"]: a for a in result.get("screen", {}).get("actions", [])}
            if "range" in actions:
                with self.subTest(name):
                    method = result["screen"]["source"]["method"]
                    said = text([views.footer(actions.values(), COLUMNS if method == "ui.home" else 80)])[0]
                    first = ("range", "previous", "next", "search", "clear_search")
                    of_claude = next(iter(actions)) in ("stop", "dismiss", "suggestions")
                    squeezed = method == "ui.home" and of_claude and "ask" in actions
                    for action in (actions[i] for i in first if i in actions and not (squeezed and i == "search")):
                        self.assertIn(f" {action["key"]} {action["label"]}  ", said)
                    crowded = set(first) <= set(actions)
                    if own.get(method) and not crowded and not of_claude and "ask" not in actions:
                        self.assertIn(f"  {own[method]}  ", said)
                    of_a_period.add(method)
                    full += crowded
                    if "search" in actions and not squeezed:
                        self.assertIn("  / Search  ", said)
                        searching.add(method)
        self.assertEqual(of_a_period, set(own))
        self.assertEqual(searching, {"ui.home", "screen.transactions"})
        self.assertGreater(full, 0)

    def test_a_message_wider_than_the_terminal_takes_the_lines_it_needs_from_the_body(self) -> None:
        s = screen(ledger("a", 40), status="40 transactions", actions=self.ACTIONS)
        self.assertEqual(width(LONG["text"]), 132)
        for w, wrapped in WRAPPED.items():
            with self.subTest(w=w):
                more = len(wrapped) - 1
                plain = text(views.render(s, w, 16, cursor="a30")[0])
                styled = views.render(s, w, 16, cursor="a30", message=LONG)[0]
                lines = [line.rstrip() for line in text(styled)]
                self.assertEqual((len(lines), lines[-len(wrapped):]), (16, wrapped))
                self.assertEqual([spans[0][1] for spans in styled[-len(wrapped):]], ["accent"] * len(wrapped))
                self.assertEqual((lines[0], lines[-len(wrapped) - 1]), (plain[0].rstrip(), plain[-2].rstrip()))
                self.assertEqual(views.body_height(s, w, 16, LONG), views.body_height(s, w, 16) - more)
                body = lines[1:-len(wrapped) - 1]
                self.assertEqual((len(body), body[-1][:9]), (13 - more, "  Total a"))
                self.assertEqual(sum(line.startswith("> Shop a30") for line in body), 1)
                self.assertLess(views.page(s, w, 16, "a30", LONG), views.page(s, w, 16, "a30"))

    def test_a_message_that_fits_its_line_leaves_the_screen_as_it_is_without_one(self) -> None:
        s = screen(ledger("a", 40), status="40 transactions", actions=self.ACTIONS)
        for w, said in ((80, "Nothing changed."), (50, "Nothing changed."), (50, WRAPPED[80][0][:50])):
            with self.subTest(w=w, said=said):
                plain = text(views.render(s, w, 16, cursor="a30")[0])
                lines = text(views.render(s, w, 16, cursor="a30", message={"level": "info", "text": said})[0])
                beside = " " * (w - width(said) - 15) + "40 transactions" if width(said) + 15 + 2 <= w else ""
                self.assertEqual((lines[:-1], lines[-1].rstrip()), (plain[:-1], said + beside))

    def test_a_terminal_too_short_for_a_message_shows_its_first_lines_over_one_line_of_the_body(self) -> None:
        s = screen(ledger("a", 40), status="40 transactions", actions=self.ACTIONS)
        lines = [line.rstrip() for line in text(views.render(s, 50, 5, cursor="a30", message=LONG)[0])]
        self.assertEqual((lines[0], lines[2], lines[3:]),
                         ("Invented", "enter Open  c Categorize  a Categorize all  ? help", WRAPPED[50][:2]))
        for w in (1, 5, 12, 50):
            for h in range(1, 8):
                with self.subTest(w=w, h=h):
                    lines = text(views.render(s, w, h, cursor="a30", message=LONG)[0])
                    self.assertEqual([width(line) for line in lines], [w] * (h if h >= 3 else 1))

    def test_a_form_is_drawn_above_a_message_of_several_lines(self) -> None:
        form = views.FormState({"title": "Invented form", "submit": {"method": "x", "params": {}}, "fields": [
            {"name": f"f{n}", "label": f"Field {n}", "type": "text", "value": ""} for n in range(30)]})
        lines = [line.rstrip() for line in text(views.render(screen(ledger("a", 3)), 50, 16, message=LONG,
                                                             form=form)[0])]
        self.assertEqual((lines[0][1], lines[12][1], lines[13:]), ("┌", "└", WRAPPED[50]))

    def test_message_wins_over_status_when_narrow(self) -> None:
        lines = text(views.render(screen(status="status words"), 20, 5, message={"text": "a long message"})[0])
        self.assertEqual(lines[-1].rstrip(), "a long message")

    def test_scrolling_keeps_the_cursor_visible(self) -> None:
        rows = [{"id": f"r{n}", "kind": "data", "cells": [f"Row {n}"]} for n in range(30)]
        block = {"type": "list", "select": "row", "fields": [{"name": "t", "title": "T", "role": "title"}],
                 "rows": rows}
        lines, scroll = views.render(screen(block), 70, 10, cursor="r20")
        self.assertEqual(scroll, 15)
        self.assertEqual(text(lines)[7].rstrip(), "> Row 20")
        lines, scroll = views.render(screen(block), 70, 10, cursor="r3", scroll=15)
        self.assertEqual((scroll, [line.rstrip() for line in text(lines)[1:3]]), (3, ["  T", "> Row 3"]))
        self.assertEqual(views.render(screen(block), 70, 10, scroll=999)[1], 24)

    def test_help_lists_every_action_and_the_client_keys(self) -> None:
        lines = "\n".join(text(views.render(screen(actions=self.ACTIONS), 80, 24, help=views.Help())[0]))
        for words in ("enter", "Open (row)", "Categorize all (marked rows)", "Next month", "Tab", "next list",
                      "space", "mark a row", "reload", "q Esc", "this help"):
            self.assertIn(words, lines)

    def test_help_says_what_an_action_does_beside_its_label_or_under_it_where_that_is_too_narrow(self) -> None:
        does = "Gives the transaction a category you choose, which then wins over the rules."
        actions = [self.ACTIONS[0], self.ACTIONS[1] | {"hint": does}, self.ACTIONS[2] | {"hint": "Does it to each."}]

        def own(w: int) -> list[str]:
            lines = [line[2:-2].rstrip() for line in text(views.Help().box(actions, w, 40))]
            return lines[lines.index("Keys on this screen") + 1:lines.index("Keys everywhere") - 1]

        keys = " " * 25
        # As wide as its longest line needs and no wider; the hint is muted.
        self.assertEqual(own(140), [
            "enter                    Open (row)",
            f"c                        Categorize (row)              {does}",
            "a                        Categorize all (marked rows)  Does it to each."])
        box = views.Help().box(actions, 140, 40)
        self.assertEqual({width("".join(part for part, _ in line)) for line in box}, {25 + 28 + 2 + width(does) + 4})
        self.assertIn(("  " + does, Style.MUTED), [span for line in box for span in line])
        # Narrower, it wraps within its column.
        self.assertEqual(own(100), [
            "enter                    Open (row)",
            "c                        Categorize (row)              Gives the transaction a category you",
            f"{keys}                              choose, which then wins over the rules.",
            "a                        Categorize all (marked rows)  Does it to each."])
        # Where the column would be narrower than can be read, it is under the label.
        self.assertEqual(own(80), [
            "enter                    Open (row)",
            "c                        Categorize (row)",
            f"{keys}Gives the transaction a category you choose,",
            f"{keys}which then wins over the rules.",
            "a                        Categorize all (marked rows)",
            f"{keys}Does it to each."])
        # Without a hint among the actions the box is as wide as a form's.
        self.assertEqual({len(line) for line in text(views.Help().box(self.ACTIONS, 140, 40))}, {views.BOX_MAX})

    def test_help_has_every_key_that_moves_in_one_group_which_a_screen_of_many_actions_leaves_in_view(self) -> None:
        many = [{"id": f"a{n}", "label": f"Action {n}", "key": chr(ord("a") + n), "scope": "screen"}
                for n in range(20)]
        for actions in (self.ACTIONS, many):
            drawn = views.render(screen(actions=actions), 80, 24, help=views.Help())[0]
            lines = [line.strip("│ ") for line in text(drawn)]
            at = lines.index("Moving in a list")
            self.assertEqual(lines[at + 1:at + 7], [
                "up down k j              a row", "Shift-up Shift-down K J  a page", "PgUp PgDn                a page",
                "g G Home End             top and bottom of the list", "Tab                      next list", ""])
            self.assertEqual(lines[at + 7], "Keys on this screen")


class PinTest(unittest.TestCase):
    """A body taller than its space: the total and the column header of one list stay on screen."""

    HEADER = "  Merchant"

    def body(self, s: Screen, w: int = 80, h: int = 12, **state: Json) -> tuple[list[str], int]:
        """The body lines drawn, without the title and the two footer lines, and the scroll used."""
        lines, scroll = views.render(s, w, h, **state)
        return [line.rstrip() for line in text(lines)[1:-2]], scroll

    def test_a_long_list_keeps_its_total_last_and_its_header_first(self) -> None:
        s = screen(ledger("a", 40))
        scroll = 0
        for n in [*range(40), *reversed(range(40))]:
            with self.subTest(row=n):
                body, scroll = self.body(s, cursor=f"a{n}", scroll=scroll)
                self.assertStartsWith(body[0], self.HEADER)
                self.assertStartsWith(body[-1], "  Total a")
                self.assertEqual([line.split("  ")[0] for line in body if line.startswith(">")], [f"> Shop a{n}"])
        row, total = self.body(s, cursor="a39")[0][-2:]
        self.assertStartsWith(row, "> Shop a39 ")
        self.assertEqual(total.index("-$9.00") + len("-$9.00"), row.index("-$39.00") + len("-$39.00"))

    def test_the_scroll_moves_only_as_far_as_the_cursor_needs(self) -> None:
        s = screen(ledger("a", 40))
        self.assertEqual(self.body(s, cursor="a0", scroll=30)[1], 0)
        self.assertEqual(self.body(s, cursor="a7")[1], 1)
        body, scroll = self.body(s, cursor="a20", scroll=15)
        self.assertEqual((scroll, body[1], body[-2]), (15, "  Shop a15" + body[1][10:], "  Shop a21" + body[-2][10:]))
        self.assertEqual(self.body(s, cursor="a10", scroll=15)[1], 10)
        self.assertEqual(self.body(s, cursor="a39")[1], 42 - 9)

    def test_the_pinned_lines_are_drawn_as_they_are_in_place(self) -> None:
        s = screen(ledger("a", 40))
        whole = views.render(s, 80, 100)[0]
        lines = views.render(s, 80, 12, cursor="a20")[0]
        self.assertEqual(lines[1], whole[1])
        self.assertEqual(lines[-3], whole[42])
        self.assertEqual({style for t, style in lines[-3] if t.strip()}, {"strong"})
        self.assertEqual({style for t, style in lines[1] if t.strip()}, {"header"})

    def test_a_list_that_fits_is_drawn_in_order_with_nothing_pinned(self) -> None:
        s = screen(ledger("a", 5), {"type": "text", "lines": ["After"]})
        natural = ["  Merchant", "> Shop a0", "  Shop a1", "  Shop a2", "  Shop a3", "  Shop a4", "  Total a", "",
                   "  After"]
        for h in (12, 13, 24):
            with self.subTest(h=h):
                body, scroll = self.body(s, h=h, cursor="a0", scroll=7)
                self.assertEqual(scroll, 0)
                self.assertEqual([line.split("  ")[0] if line.startswith(">") else line[:10].rstrip()
                                  for line in body], natural + [""] * (h - 12))
        body, _ = self.body(s, h=11, cursor="a0")
        self.assertEqual([line[:10].rstrip() for line in body[-3:]], ["  Shop a4", "  Total a", ""])

    def test_the_pinned_total_is_that_of_the_list_holding_the_cursor(self) -> None:
        s = screen(ledger("a", 20), ledger("b", 20))
        for cursor, total in (("a0", "a"), ("a19", "a"), ("b0", "b"), ("b12", "b"), ("b19", "b")):
            with self.subTest(cursor=cursor):
                body, _ = self.body(s, cursor=cursor)
                self.assertStartsWith(body[-1], f"  Total {total}")
        body, _ = self.body(s, cursor="b0")
        self.assertEqual([line[:9] for line in body[-5:]], ["  Total a", "", self.HEADER[:9], "> Shop b0", "  Total b"])

    def test_without_a_cursor_the_last_list_with_a_total_is_pinned(self) -> None:
        s = screen(ledger("a", 20, "none"), ledger("b", 20, "none"), ledger("c", 20, "none", total=False))
        body, _ = self.body(s)
        self.assertEqual((body[0][:10], body[1][:9], body[-1][:9]), (self.HEADER, "  Shop a0", "  Total b"))
        body, _ = self.body(s, scroll=30)
        self.assertEqual((body[0][:10], body[1][:10], body[-1][:9]), (self.HEADER, "  Shop b7 ", "  Total b"))
        body, scroll = self.body(s, scroll=999)
        self.assertEqual((scroll, body[0][:10], body[-1][:10]), (67 - 9, "  Shop c11", "  Shop c19"))

    def test_a_header_leaves_with_its_list(self) -> None:
        s = screen(ledger("a", 20, "none"), {"type": "text", "lines": [f"Line {n}" for n in range(20)]})
        self.assertEqual([line[:10].rstrip() for line in self.body(s, scroll=19)[0][:3]],
                         [self.HEADER, "  Shop a19", "  Total a"])
        self.assertEqual([line[:10].rstrip() for line in self.body(s, scroll=20)[0][:3]],
                         [self.HEADER, "  Total a", ""])
        self.assertEqual([line[:10].rstrip() for line in self.body(s, scroll=21)[0][:3]],
                         ["  Total a", "", "  Line 0"])

    def test_a_short_terminal_pins_the_total_alone_then_nothing(self) -> None:
        s = screen(ledger("a", 40))

        def starts(w: int, h: int) -> list[str]:
            return [line[:10].rstrip() for line in self.body(s, w=w, h=h, cursor="a9")[0]]

        self.assertEqual(starts(80, 6), [self.HEADER, "> Shop a9", "  Total a"])
        self.assertEqual(starts(80, 5), ["> Shop a9", "  Total a"])
        self.assertEqual(starts(80, 4), ["> Shop a9"])
        self.assertEqual(starts(80, 3), [])

    def test_what_follows_the_last_cursor_row_can_be_scrolled_to(self) -> None:
        s = screen(ledger("a", 3), {"type": "text", "lines": [f"Line {n}" for n in range(30)]})
        body, scroll = self.body(s, cursor="a2", scroll=999)
        self.assertEqual((scroll, body[0], body[-1]), (36 - 9, "  Line 21", "  Line 29"))
        body, scroll = self.body(s, cursor="a1", scroll=999)
        self.assertEqual((scroll, body[0][:10], body[1][:9]), (1, self.HEADER, "> Shop a1"))

    def test_what_precedes_the_first_cursor_row_can_be_scrolled_to(self) -> None:
        s = screen({"type": "text", "lines": [f"Line {n}" for n in range(30)]}, ledger("a", 40))
        body, scroll = self.body(s, cursor="a0")
        self.assertEqual((scroll, body[:-1], body[-1][:9]), (0, [f"  Line {n}" for n in range(8)], "  Total a"))
        body, scroll = self.body(s, cursor="a0", scroll=27)
        self.assertEqual((scroll, [line[:10].rstrip() for line in body]),
                         (27, ["  Line 27", "  Line 28", "  Line 29", "", self.HEADER, "> Shop a0", "  Shop a1",
                               "  Shop a2", "  Total a"]))
        body, scroll = self.body(s, cursor="a0", scroll=999)
        self.assertEqual((scroll, body[0][:10], body[1][:9]), (31, self.HEADER, "> Shop a0"))
        body, scroll = self.body(s, cursor="a1")
        self.assertEqual((scroll, body[-2][:9], body[-1][:9]), (34 - 8, "> Shop a1", "  Total a"))
        for at in range(0, 72):
            with self.subTest(scroll=at):
                body, _ = self.body(s, cursor="a0", scroll=at)
                self.assertLessEqual(sum(line.startswith(self.HEADER) for line in body), 1)
                self.assertNotEqual((body[0][:10], body[1][:6]), (self.HEADER, "  Line"))

    def test_any_size_and_scroll_draws_lines_of_the_terminal_width(self) -> None:
        screens = [screen(ledger("a", 40)), screen(ledger("a", 9), ledger("b", 9, "none"), ledger("c", 9)),
                   screen({"type": "text", "lines": ["Before"] * 5}, ledger("a", 9), {"type": "text", "lines": ["x"] * 9})]
        # A width too narrow for a column, and the least the client is made for. The heights that leave the
        # body no line, then room for a row, its total and its header one after the other, and room to scroll.
        # A cursor on the first row, on a later one, in another list, on none and on a row that is not there; a
        # scroll of nothing, of a line, past the short lists and past everything.
        for n, s in enumerate(screens):
            for w, h, cursor, scroll in itertools.product((10, COLUMNS), (3, 4, 5, 6, 9),
                                                          (None, "a0", "a8", "c8", "gone"), (0, 1, 12, 999)):
                lines, used = views.render(s, w, h, cursor=cursor, scroll=scroll)
                self.assertEqual([width(line) for line in text(lines)], [w] * h,
                                 f"screen {n} at {w} x {h}, cursor {cursor}, scroll {scroll}")
                self.assertGreaterEqual(used, 0)

    def test_a_page_is_the_rows_between_the_pinned_lines_less_one(self) -> None:
        s = screen(ledger("a", 40))
        self.assertEqual(views.page(s, 80, 12, "a0"), 6)
        self.assertEqual(views.page(screen(three_totals("a", 40)), 80, 12, "a0"), 4)
        self.assertEqual(views.page(s, 80, 4, "a0"), 1)
        self.assertEqual(views.page(screen(ledger("a", 5)), 80, 12, "a0"), 8)
        self.assertEqual(views.page(screen({"type": "text", "lines": ["x"] * 40}), 80, 12, None), 8)


class BoxTest(unittest.TestCase):
    """A form in its box: taller than the terminal, and with options wider than their column."""

    OPTIONS = [{"value": "d", "label": "description", "hint": "the statement's text"},
               {"value": "m", "label": "merchant", "hint": "the source's merchant text"},
               {"value": "a", "label": "account"},
               {"value": "n", "label": "No decision (leave it to the rules)", "hint": "no rule gives it a category"}]
    FIELDS: list[FormField] = [
        *({"name": f"f{n}", "label": f"Field {n}", "type": "text", "value": f"value {n}"} for n in range(4)),
        {"name": "f4", "label": "Field 4", "type": "choice", "value": "m", "options": OPTIONS},
        *({"name": f"f{n}", "label": f"Field {n}", "type": "text", "value": f"value {n}"} for n in range(5, 9)),
        {"name": "f9", "label": "Field 9", "type": "date", "value": "", "error": "Not a date."}]
    FORM: Form = {"title": "Invented form", "text": ["A line about it."], "submit": {"method": "x", "params": {}},
                  "submit_label": "Save", "fields": FIELDS}

    def box(self, focus: int = 0, w: int = 80, h: int = 12, **form: Json) -> list[str]:
        """What the box shows inside its border with the focus on that field."""
        state = views.FormState(self.FORM | form)
        state.focus = focus
        lines = text(state.box(w, h))
        self.assertLessEqual(len(lines), h)
        return [line[2:-2].rstrip() for line in lines[1:-1]]

    def test_a_form_taller_than_the_terminal_shows_the_field_with_the_focus_whole(self) -> None:
        for n in range(10):
            with self.subTest(focus=n):
                inside = self.box(n)
                self.assertEqual(len(inside), 10)
                self.assertEqual([line[:9] for line in inside if line.startswith(">")], [f"> Field {n}"])
        self.assertEqual(self.box(0)[:4], ["Invented form", "", "A line about it.", ""])
        self.assertEqual(self.box(3)[0], "Invented form")
        self.assertEqual([line.strip() for line in self.box(4)[-6:]], [
            "> Field 4     ← → changes, type narrows", "description  the statement's text",
            "merchant  the source's merchant text", "account",
            "No decision (leave it to the rules)  no rule", "gives it a category"])
        self.assertEqual(self.box(5)[-1], "> Field 5  value 5")

    def test_the_last_field_shows_its_error_and_the_submit_line(self) -> None:
        self.assertEqual([line.strip() for line in self.box(9)[-4:]],
                         ["> Field 9     YYYY-MM-DD", "Not a date.", "", "Save   Enter submits, Esc cancels."])

    def test_a_form_that_fits_is_drawn_from_its_title_to_its_submit_line(self) -> None:
        for n in (0, 4, 9):
            with self.subTest(focus=n):
                inside = self.box(n, h=40)
                self.assertEqual(inside[0], "Invented form")
                self.assertEqual(inside[-1].strip(), "Save   Enter submits, Esc cancels.")

    def test_a_field_taller_than_the_terminal_is_shown_from_its_start(self) -> None:
        self.assertEqual([line.strip() for line in self.box(4, h=5)],
                         ["> Field 4     ← → changes, type narrows", "description  the statement's text",
                          "merchant  the source's merchant text"])

    def test_a_choice_with_the_focus_says_how_it_changes_in_as_many_words_as_fit(self) -> None:
        said = {w: next(line.split("  ", 2)[-1].strip() for line in self.box(4, w=w) if line.startswith(">"))
                for w in (80, 50, 44)}
        self.assertEqual(said, {80: "← → changes, type narrows", 50: "← → changes, type narrows",
                                44: "← → changes"})

    def test_up_and_down_walk_every_golden_form_from_end_to_end_and_change_no_value(self) -> None:
        forms = [(name, result["form"]) for name, result in drawable() if "form" in result]
        self.assertGreater(len(forms), 100)
        for name, form in forms:
            with self.subTest(name):
                state = views.FormState(form)
                state.focus = 0
                opened, last = state.values(), max(0, len(state.fields) - 1)
                for key, ends in ((Key.DOWN, last), (Key.UP, 0), (Key.TAB, last), (Key.BACK_TAB, 0)):
                    if key == Key.TAB and any(f.get("type") in ("file", "files") for f in state.fields):
                        continue  # there Tab completes the path
                    for _ in state.fields:
                        self.assertIsNone(state.handle(key))
                    self.assertEqual((state.focus, state.values()), (ends, opened))

    def test_left_and_right_change_a_choice_among_the_options_listed_and_stop_at_its_ends(self) -> None:
        state = views.FormState(self.MANY)

        def picked(*keys: str) -> str:
            for key in keys:
                state.handle(key)
            return state.values()["c"]

        self.assertEqual([picked(Key.RIGHT), picked(Key.RIGHT), picked(Key.LEFT), picked(Key.LEFT, Key.LEFT)],
                         ["v1", "v2", "v1", "v0"])
        self.assertEqual([picked("1"), picked(Key.RIGHT), picked(Key.RIGHT), picked(Key.LEFT, Key.LEFT, Key.LEFT)],
                         ["v1", "v10", "v11", "v1"])
        self.assertEqual((picked(*[Key.RIGHT] * 30), state.focus), ("v19", 0))

    MANY: Form = {"title": "Invented form", "text": ["A line about it."], "submit": {"method": "x", "params": {}},
                  "submit_label": "Save", "fields": [
                      {"name": "c", "label": "Choice", "type": "choice", "value": "v0",
                       "options": [{"value": f"v{n}", "label": f"Option {n}"} for n in range(20)]},
                      {"name": "t", "label": "Text", "type": "text", "value": "typed"}]}

    def listed(self, pick: int, h: int, typed: str = "") -> list[str]:
        """The options that MANY lists in a terminal of h rows with that one picked, after typing."""
        state = views.FormState(self.MANY)
        state.edits[0].pick = pick
        for key in typed:
            state.handle(key)
        inside = [line[2:-2].strip() for line in text(state.box(80, h))[1:-1]]
        return [line for line in inside if line.startswith("Option")]

    def test_a_choice_lists_as_many_options_as_the_form_leaves_lines_for_around_the_one_picked(self) -> None:
        # Of 24 rows the border takes two and the rest of the form eight.
        self.assertEqual(self.listed(0, 24), [f"Option {n}" for n in range(14)])
        self.assertEqual(self.listed(19, 24), [f"Option {n}" for n in range(6, 20)])
        self.assertEqual(self.listed(10, 24), [f"Option {n}" for n in range(3, 17)])
        self.assertEqual(self.listed(10, 40), [f"Option {n}" for n in range(20)])
        state = views.FormState(self.MANY)
        inside = [line[2:-2].strip() for line in text(state.box(80, 24))[1:-1]]
        self.assertEqual((len(inside), inside[0], inside[-3], inside[-1]),
                         (22, "Invented form", "Text    typed", "Save   Enter submits, Esc cancels."))

    def test_a_choice_lists_five_options_however_little_room_there_is(self) -> None:
        for h in (14, 10, 9):
            with self.subTest(h=h):
                self.assertEqual(self.listed(10, h), [f"Option {n}" for n in range(8, 13)])
        self.assertEqual(self.listed(0, 10), [f"Option {n}" for n in range(5)])
        self.assertEqual(self.listed(19, 10), [f"Option {n}" for n in range(15, 20)])

    def test_typing_narrows_the_options_listed(self) -> None:
        self.assertEqual(self.listed(0, 24, "1"), ["Option 1", *(f"Option {n}" for n in range(10, 20))])
        self.assertEqual(self.listed(0, 24, "17"), ["Option 17"])
        self.assertEqual(self.listed(0, 24, "x"), [])

    def test_the_options_around_one_fit_the_room_and_always_hold_it(self) -> None:
        def around(sizes: list[int], at: int, room: int) -> range:
            return views.around(sizes.__getitem__, len(sizes), at, room)

        self.assertEqual(around([1] * 9, 4, 5), range(2, 7))
        self.assertEqual(around([1] * 9, 0, 5), range(0, 5))
        self.assertEqual(around([1] * 9, 8, 5), range(4, 9))
        self.assertEqual(around([1] * 9, 4, 99), range(0, 9))
        self.assertEqual(around([1, 3, 1, 2, 1], 2, 4), range(1, 3))
        self.assertEqual(around([1, 4, 1, 2, 1], 2, 4), range(2, 5))
        self.assertEqual(around([2, 3, 2], 1, 0), range(1, 2))

    def test_in_24_rows_the_period_form_lists_every_period_and_has_its_two_dates_at_every_width(self) -> None:
        forms = [(name, result["form"]) for name, result in drawable()
                 if result.get("form", {}).get("title") == "Period"
                 and not any(field.get("error") for field in result["form"]["fields"])]
        self.assertGreaterEqual(len(forms), 6)
        for name, form in forms:
            periods, first, last = form["fields"]
            self.assertEqual(len(periods["options"]), 8)
            for w in (50, 80, 140):
                with self.subTest(name, w=w):
                    said = "\n".join(text(views.FormState(form).box(w, 24)))
                    for words in (*(option["label"] for option in periods["options"]), first["label"],
                                  last["label"], form["submit_label"] + "   Enter submits"):
                        self.assertIn(words, said)

    def test_a_confirmation_too_tall_shows_its_end(self) -> None:
        inside = self.box(h=6, fields=[], text=[f"Line {n}" for n in range(9)])
        self.assertEqual(inside, ["Line 7", "Line 8", "", " Save   Enter confirms, Esc cancels."])

    def test_the_focus_starts_on_the_first_field_with_an_error(self) -> None:
        self.assertEqual(views.FormState(self.FORM).focus, 9)
        self.assertEqual(views.FormState(self.FORM | {"fields": self.FIELDS[:9]}).focus, 0)
        wrong = [dict(f, error="Wrong.") if n in (6, 2) else f for n, f in enumerate(self.FIELDS)]
        self.assertEqual(views.FormState(self.FORM | {"fields": wrong}).focus, 2)

    def test_without_an_error_the_same_form_answered_again_keeps_its_focus(self) -> None:
        clean_fields = self.FIELDS[:9]
        before = views.FormState(self.FORM | {"fields": clean_fields})
        before.focus = 5
        self.assertEqual(views.FormState(self.FORM | {"fields": [dict(f) for f in clean_fields]}, before).focus, 5)
        self.assertEqual(views.FormState(self.FORM | {"fields": clean_fields[:6]}, before).focus, 0)
        self.assertEqual(views.FormState(self.FORM, before).focus, 9)

    def test_a_hint_too_long_for_its_line_goes_on_under_the_label(self) -> None:
        inside = self.box(4, w=50, h=40)
        at = next(n for n, line in enumerate(inside) if line.startswith("> Field 4"))
        self.assertEqual([line[11:] for line in inside[at + 1:at + 8]], [
            "description  the statement's text", "merchant  the source's merchant", "  text", "account",
            "No decision (leave it to the", "  rules)  no rule gives it a", "  category"])
        self.assertEqual(inside[at + 8], "  Field 5  value 5")
        closed = self.box(0, w=50, h=40)
        self.assertEqual([line[11:] for line in closed[at:at + 2]], ["merchant  the source's merchant", "  text"])
        self.assertNotIn("…", "\n".join(inside))
        for w in (1, 5, 10, 24, 30):
            for n in (0, 4):
                with self.subTest(w=w, focus=n):
                    state = views.FormState(self.FORM)
                    state.focus = n
                    self.assertLessEqual(max(width(line) for line in text(state.box(w, 24))), w)


class FilesFieldTest(unittest.TestCase):
    """A field of several files (05 §6), in the state of its form: no frame is drawn."""

    FORM: Form = {"title": "Import files", "submit": {"method": "import.upload", "params": {}},
                  "fields": [{"name": "files", "label": "Files", "type": "files", "required": True}]}
    folder: Path
    sent: list[FileValue]

    def setUp(self) -> None:
        self.folder = Path(self.enterContext(tempfile.TemporaryDirectory(prefix="budget-tui-files-")))
        exports = self.folder / "my exports"
        exports.mkdir()
        names = ("notes.txt", "invented-april.csv", "invented-march.csv")
        for name in names:
            (exports / name).write_bytes(name.encode())
        self.sent = [{"name": name, "data_b64": base64.b64encode(name.encode()).decode()} for name in names]

    def typed(self, *runs: str, form: Form = FORM, previous: views.FormState | None = None) -> views.FormState:
        """The state after these were typed into it, each a run of characters or the Tab key."""
        state = views.FormState(form, previous)
        for key in (key for run in runs for key in ([run] if run == Key.TAB else run)):
            self.assertIsNone(state.handle(key))
        return state

    def test_the_last_path_of_the_line_is_completed_and_the_files_are_sent_as_a_list(self) -> None:
        state = self.typed(f"{self.folder}/my", Key.TAB, "no", Key.TAB, f" {self.folder}/m", Key.TAB, "i", Key.TAB)
        edit, = state.edits
        self.assertEqual(edit.text, f"{self.folder}/my\\ exports/notes.txt {self.folder}/my\\ exports/invented-")
        self.assertEqual((edit.caret, edit.matches), (len(edit.text), ["invented-april.csv", "invented-march.csv"]))
        self.assertIsNone(state.values(), "invented- is no file")
        self.assertStartsWith(edit.error, "No file matches ")
        for key in ("m", Key.TAB):
            state.handle(key)
        self.assertEqual(state.values(), {"files": [self.sent[0], self.sent[2]]})
        self.assertIsNone(edit.error)

    def test_quotes_a_pattern_and_a_folder(self) -> None:
        exports = f"{self.folder}/my exports"
        for line, sent in ((f"'{exports}/notes.txt' {self.folder}/my\\ exports/*.csv", self.sent),
                           (f'"{exports}"', [self.sent[1], self.sent[2], self.sent[0]]), ("  ", None)):
            with self.subTest(line):
                self.assertEqual(self.typed(line).values(), {"files": sent} if sent else {})

    def test_a_line_that_cannot_be_sent_is_the_fields_error(self) -> None:
        for line, said in ((f"{self.folder}/*.txt", f"No file matches {self.folder}/*.txt."),
                           (f"'{self.folder}", f"A quote or a backslash in {self.folder} is not finished.")):
            with self.subTest(line):
                state = self.typed(line)
                self.assertIsNone(state.values())
                self.assertEqual(state.edits[0].error, said)
                drawn = "".join(part for line in state.box(120, 24) for part, style in line if style == Style.BAD)
                self.assertEqual(drawn.replace(" ", ""), said.replace(" ", ""))

    def test_the_line_is_kept_when_the_form_comes_back(self) -> None:
        refused = self.FORM | {"fields": [self.FORM["fields"][0] | {"error": "Choose at least one file to import."}]}
        self.assertEqual(self.typed(form=refused, previous=self.typed("a.csv b.csv")).edits[0].text, "a.csv b.csv")


if __name__ == "__main__":
    unittest.main()
