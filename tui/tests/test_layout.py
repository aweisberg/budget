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

import unittest

from budget_tui import layout
from budget_tui.layout import (ELLIPSIS, STROKE, fit_columns, meter, pad, struck, truncate, truncate_middle, width,
                               wrap)
from budget_tui.protocol import Align, Column, Row

FIELDS: list[Column] = [
    {"name": "merchant", "title": "Merchant", "role": "title", "priority": 1},
    {"name": "amount", "title": "Amount", "role": "value", "priority": 2, "align": "right"},
    {"name": "category", "title": "Category", "role": "subtitle", "priority": 3},
    {"name": "date", "title": "Date", "role": "status", "priority": 4},
    {"name": "account", "title": "Account", "role": "meta", "priority": 5},
]
NATURAL = [20, 8, 10, 6, 9]


class WidthTest(unittest.TestCase):
    def test_wide_and_combining(self) -> None:
        self.assertEqual(width("abc"), 3)
        self.assertEqual(width("日本"), 4)
        self.assertEqual(width("é"), 1)
        self.assertEqual(width(""), 0)

    def test_clean_removes_control_characters(self) -> None:
        self.assertEqual(layout.clean("a\nb\tc\x1b"), "a b c ")

    def test_truncation_never_splits_a_wide_character(self) -> None:
        for w in range(0, 9):
            with self.subTest(w=w):
                out = truncate("日本語の文", w)
                self.assertLessEqual(width(out), w)
                self.assertTrue(set(out) <= set("日本語の文…"))
        self.assertEqual(truncate("日本語", 4), "日…")
        self.assertEqual(truncate("日本語", 6), "日本語")

    def test_truncation_keeps_combining_marks_with_their_letter(self) -> None:
        self.assertEqual(truncate("éééx", 3), "éé…")

    def test_truncation(self) -> None:
        self.assertEqual(truncate("Corner Bakery", 8), "Corner …")
        self.assertEqual(truncate("Corner", 6), "Corner")
        self.assertEqual(truncate("Corner", 1), "…")
        self.assertEqual(truncate("Corner", 0), "")

    def test_truncation_in_the_middle_keeps_both_ends(self) -> None:
        self.assertEqual(truncate_middle("abcdefghij", 10), "abcdefghij")
        self.assertEqual(truncate_middle("abcdefghij", 6), "abc…ij")
        self.assertEqual(truncate_middle("abcdefghij", 5), "ab…ij")
        self.assertEqual(truncate_middle("abcdefghij", 2), "a…")
        self.assertEqual(truncate_middle("abcdefghij", 1), "…")
        self.assertEqual(truncate_middle("abcdefghij", 0), "")
        self.assertEqual(truncate_middle("one two three four", 9), "one…four")
        self.assertEqual(truncate_middle("March · Card · statement text", 20), "March · Ca…ment text")

    def test_truncation_in_the_middle_never_splits_a_character(self) -> None:
        self.assertEqual(truncate_middle("日本語の文", 5), "日…文")
        self.assertEqual(truncate_middle("日本語の文", 4), "日…")
        self.assertEqual(truncate_middle("e\u0301e\u0301e\u0301x\u0302", 3), "e\u0301…x\u0302")
        self.assertEqual(truncate_middle("ae\u0301e\u0301e\u0301", 3), "a…e\u0301")
        for w in range(0, 12):
            with self.subTest(w=w):
                self.assertLessEqual(width(truncate_middle("日本語 abc 日本語の文", w)), w)

    def test_alignment(self) -> None:
        self.assertEqual(pad("ab", 5), "ab   ")
        self.assertEqual(pad("ab", 5, "right"), "   ab")
        self.assertEqual(pad("日本", 5, "right"), " 日本")
        self.assertEqual(pad("abcdefgh", 5, "right"), "abcd…")
        self.assertEqual(pad("日本語", 4), "日… ")


class StruckTest(unittest.TestCase):
    """Text struck through is as wide as it was, and wherever it is cut each stroke is with its character."""

    TEXT = "Corner Bakery 東京 -$12.50 ✎"

    def test_a_stroke_follows_every_character_that_is_drawn_and_is_no_space(self) -> None:
        self.assertEqual(struck("a b"), "a\u0336 b\u0336")
        self.assertEqual(struck("e\u0301x"), "e\u0336\u0301x\u0336")
        self.assertEqual(struck(""), "")
        self.assertEqual((width(struck(self.TEXT)), struck(self.TEXT).replace(STROKE, "")),
                         (width(self.TEXT), self.TEXT))

    def test_cut_to_any_width_it_is_the_plain_text_cut_there_and_struck(self) -> None:
        """So the cut ends with the ellipsis, which is not of the text and has no stroke, and no stroke is
        left without its character or parted from it."""
        for w in range(0, width(self.TEXT) + 3):
            with self.subTest(w=w):
                cut = truncate(self.TEXT, w)
                tail = ELLIPSIS if cut.endswith(ELLIPSIS) and cut != self.TEXT else ""
                self.assertEqual(truncate(struck(self.TEXT), w), struck(cut.removesuffix(tail)) + tail)
                for align in Align:
                    padded = pad(struck(self.TEXT), w, align)
                    self.assertEqual((width(padded), padded.replace(STROKE, "")), (w, pad(self.TEXT, w, align)))
                middle = truncate_middle(struck(self.TEXT), w)
                self.assertEqual(middle.replace(STROKE, ""), truncate_middle(self.TEXT, w))
                self.assertFalse(middle.startswith(STROKE) or ELLIPSIS + STROKE in middle or " " + STROKE in middle)

    def test_wrapped_it_is_the_plain_text_wrapped_and_struck(self) -> None:
        said = "Groceries: $100.00 a month from August 2022. Averyveryverylongwordthatiscut twice."
        for w in (2, 5, 12, 30, 80):
            with self.subTest(w=w):
                self.assertEqual(wrap(struck(said), w), [struck(line) for line in wrap(said, w)])


class FitTest(unittest.TestCase):
    def shown(self, total: int) -> list[str]:
        return [FIELDS[i]["name"] for i, _ in fit_columns(FIELDS, NATURAL, total)]

    def test_fields_join_in_priority_order(self) -> None:
        # the title keeps at least 20 columns, then each field joins with a gap of 2
        self.assertEqual(self.shown(29), ["merchant"])
        self.assertEqual(self.shown(30), ["merchant", "amount"])
        self.assertEqual(self.shown(41), ["merchant", "amount"])
        self.assertEqual(self.shown(42), ["merchant", "amount", "category"])
        self.assertEqual(self.shown(49), ["merchant", "amount", "category"])
        self.assertEqual(self.shown(50), ["merchant", "amount", "category", "date"])
        self.assertEqual(self.shown(60), ["merchant", "amount", "category", "date"])
        self.assertEqual(self.shown(61), ["merchant", "amount", "category", "date", "account"])

    def test_the_header_of_the_sorted_column_has_its_arrow_and_a_cut_takes_from_the_title(self) -> None:
        date: Column = {"title": "Date", "sorted": "descending"}
        text: Column = {"title": "Statement text", "sorted": "ascending"}
        amount: Column = {"title": "Amount", "align": "right", "sorted": "ascending"}
        self.assertEqual([layout.header(f) for f in (date, text, amount, FIELDS[0])],
                         ["Date ▼", "Statement text ▲", "▲ Amount", "Merchant"])
        self.assertEqual([layout.header(text, w) for w in (16, 15, 10, 3, 2)],
                         ["Statement text ▲", "Statement te… ▲", "Stateme… ▲", "… ▲", " ▲"])
        self.assertEqual([layout.header(amount, 8), layout.header(amount, 6)], ["▲ Amount", "▲ Amo…"])
        # A way the client does not know, or no word at all, is no arrow.
        for odd in ("sideways", None, ["ascending"], 1):
            self.assertEqual(layout.header({"title": "Date", "sorted": odd}, 4), "Date")
        self.assertEqual(layout.natural_widths([date, amount, FIELDS[2]], [{"cells": ["Mar 9", "-$1.00", "Food"]}],
                                               str), [6, 8, 8])

    def test_a_short_title_needs_only_its_own_width(self) -> None:
        self.assertEqual([i for i, _ in fit_columns(FIELDS, [5, 8, 10, 6, 9], 46)], [0, 1, 2, 3, 4])

    def test_columns_fill_the_width(self) -> None:
        for total in (5, 30, 40, 61, 140):
            with self.subTest(total=total):
                cols = fit_columns(FIELDS, NATURAL, total)
                self.assertEqual(sum(w for _, w in cols) + layout.GAP * (len(cols) - 1), total)
        self.assertEqual(dict(fit_columns(FIELDS, NATURAL, 140))[0], 140 - 8 - 10 - 6 - 9 - 8)

    def test_stops_at_the_first_field_that_does_not_fit(self) -> None:
        natural = [20, 30, 2]
        fields = FIELDS[:3]
        self.assertEqual([i for i, _ in fit_columns(fields, natural, 30)], [0])

    def test_long_fields_are_capped_only_while_space_is_short(self) -> None:
        self.assertEqual(fit_columns(FIELDS, [20, 80, 1, 1, 1], 58), [(0, 20), (1, 30), (2, 1), (3, 1)])
        self.assertEqual(dict(fit_columns(FIELDS, [20, 80, 1, 1, 1], 200))[1], 80)

    def test_spare_width_goes_to_the_title_then_fields_in_priority_order_then_the_title(self) -> None:
        natural = [40, 8, 50, 6, 45]
        expected = {122: [40, 8, 30, 6, 30], 132: [40, 8, 40, 6, 30], 142: [40, 8, 50, 6, 30],
                    152: [40, 8, 50, 6, 40], 157: [40, 8, 50, 6, 45], 167: [50, 8, 50, 6, 45]}
        for total, widths in expected.items():
            with self.subTest(total=total):
                self.assertEqual(fit_columns(FIELDS, natural, total), list(enumerate(widths)))

    # What a list has at 140 columns, and FIELDS with a second meta field of the lowest priority.
    WIDE = 138
    MORE = [*FIELDS, {"name": "description", "title": "Description", "role": "meta", "priority": 6}]

    def test_a_cut_title_takes_width_before_a_meta_field(self) -> None:
        # all six fit beside a title of 20, but the description would leave the title less than its 40
        natural = [60, 8, 30, 6, 30, 30]
        self.assertEqual(fit_columns(self.MORE, natural, self.WIDE), [(0, 56), (1, 8), (2, 30), (3, 6), (4, 30)])
        self.assertEqual(fit_columns(self.MORE, natural, 154), list(enumerate([40, 8, 30, 6, 30, 30])))
        self.assertEqual(fit_columns(self.MORE, natural, 153), [(0, 71), (1, 8), (2, 30), (3, 6), (4, 30)])

    def test_meta_fields_are_dropped_lowest_priority_first_until_the_title_has_enough(self) -> None:
        self.assertEqual(fit_columns(self.MORE, [60, 30, 30, 30, 9, 8], self.WIDE),
                         [(0, 42), (1, 30), (2, 30), (3, 30)])
        self.assertEqual(fit_columns(self.MORE, [60, 30, 30, 20, 9, 8], self.WIDE),
                         [(0, 41), (1, 30), (2, 30), (3, 20), (4, 9)])

    def test_a_field_that_is_not_meta_is_never_dropped_for_the_title(self) -> None:
        fields = [*FIELDS[:4], dict(FIELDS[1], name="left", priority=5), FIELDS[4]]
        self.assertEqual(fit_columns(fields, [90, 30, 30, 30, 12, 9], self.WIDE),
                         [(0, 28), (1, 30), (2, 30), (3, 30), (4, 12)])

    def test_a_title_that_fits_keeps_every_field_that_joined(self) -> None:
        natural = [24, 8, 30, 6, 30, 30]
        self.assertEqual(fit_columns(self.MORE, natural, self.WIDE), list(enumerate(natural)))
        self.assertEqual(fit_columns(self.MORE, [25, *natural[1:]], self.WIDE),
                         [(0, 56), (1, 8), (2, 30), (3, 6), (4, 30)])

    def test_without_roles_the_first_field_is_the_title_and_the_others_are_dropped_as_meta_fields_are(self) -> None:
        self.assertEqual(fit_columns([{"name": "a"}, {"name": "b"}], [90, 9], 40), [(0, 40)])
        self.assertEqual(fit_columns([{"name": "a"}, {"name": "b"}], [90, 9], 51), [(0, 40), (1, 9)])

    def test_a_group_row_counts_towards_the_widths_unless_it_is_a_bare_heading(self) -> None:
        def widths(*rows: Row) -> list[int]:
            return layout.natural_widths(FIELDS, rows, str)

        data: Row = {"kind": "data", "cells": ["Cafe", "-$4.00", "Food", "Mar 9", "Card"]}
        plain = [8, 6, 8, 5, 7]
        self.assertEqual(widths(data), plain)
        self.assertEqual(widths(data, {"kind": "group", "cells": ["A long heading", "-$1,234.00", "", "", ""]}),
                         [14, 10, 8, 5, 7])
        for cells in (["A long heading"], ["A long heading", "", "", "", ""], ["A long heading", "-$1,234.00"],
                      ["", "", "", "", ""]):
            with self.subTest(cells=cells):
                heading: Row = {"kind": "group", "cells": cells}
                self.assertTrue(layout.heading(heading, FIELDS, str))
                self.assertEqual(widths(data, heading), plain)
        self.assertFalse(layout.heading(data, FIELDS, str))
        self.assertFalse(layout.heading({"kind": "total", "cells": ["Total"]}, FIELDS, str))

    def test_no_fields(self) -> None:
        self.assertEqual(fit_columns([], [], 80), [])


class MeterTest(unittest.TestCase):
    def test_levels(self) -> None:
        self.assertEqual(meter(0, 10), "░" * 10)
        self.assertEqual(meter(0.5, 10), "█" * 5 + "░" * 5)
        self.assertEqual(meter(1.0, 10), "█" * 10)
        self.assertEqual(meter(1.4, 10), "█" * 9 + "!")

    def test_odd_input(self) -> None:
        self.assertEqual(meter(-1, 4), "░░░░")
        self.assertEqual(meter("x", 4), "░░░░")
        self.assertEqual(meter(float("nan"), 4), "░░░░")
        self.assertEqual(meter(0.5, 0), "")


class WrapTest(unittest.TestCase):
    def test_breaks_at_spaces(self) -> None:
        self.assertEqual(wrap("one two three four", 9), ["one two", "three", "four"])

    def test_long_words_are_cut(self) -> None:
        lines = wrap("ab abcdefghijkl", 6)
        self.assertEqual(lines, ["ab abc", "defghi", "jkl"])
        for w in range(0, 12):
            for line in wrap("日本語の文 abcdefgh 日本", w):
                self.assertLessEqual(width(line), max(w, 0))

    def test_spaces_inside_a_line_are_kept(self) -> None:
        self.assertEqual(wrap("INVENTED   SHOP  0042 WA", 30), ["INVENTED   SHOP  0042 WA"])
        self.assertEqual(wrap("one   two   three", 9), ["one   two", "three"])
        self.assertEqual(wrap("one two      three", 9), ["one two", "three"])
        self.assertEqual(wrap("  one  two  ", 9), ["one  two"])
        self.assertEqual(wrap("one   two three", 9, 5), ["one", "two three"])

    def test_a_long_word_after_a_run_of_spaces_is_cut(self) -> None:
        self.assertEqual(wrap("ab   abcdefghijkl", 6), ["ab   a", "bcdefg", "hijkl"])
        self.assertEqual(wrap("abcd   abcdefghijkl", 6), ["abcd", "abcdef", "ghijkl"])

    def test_empty(self) -> None:
        self.assertEqual(wrap("", 10), [""])

    def test_a_first_line_of_its_own_width(self) -> None:
        self.assertEqual(wrap("one two three four", 9, 3), ["one", "two three", "four"])
        self.assertEqual(wrap("one two three four", 9, 13), ["one two three", "four"])
        self.assertEqual(wrap("one two", 9, 2), ["", "one two"])
        self.assertEqual(wrap("one two", 9, -4), ["", "one two"])
        self.assertEqual(wrap("abcdefghijkl", 6, 3), ["abc", "defghi", "jkl"])
        self.assertEqual(wrap("abcdefghijkl", 6, 0), ["", "abcdef", "ghijkl"])
        self.assertEqual(wrap("", 9, 3), [""])


if __name__ == "__main__":
    unittest.main()
