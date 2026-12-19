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

"""The keys of the real terminal: what an ESC and the characters after it are, and the reading of a curses
window, which is a stub here. No test opens a terminal."""

import curses
import unittest
from collections.abc import Sequence

from budget_tui.term import Key, KeyReader, Keystroke, MemoryTerm, sequence

type Input = str | int


class Window:
    """What a curses window hands over, a burst at a time: the characters and key codes of a burst are there
    together, and the next burst only arrives when the one before is read and a read waits for it. The first
    arrives after `quiet` seconds of the window's own clock, which only a read that waits moves: by as long as
    it waits, which is to the burst or to the `limit` it was given."""

    bursts: list[list[Input]]
    waits: bool
    limit: float | None
    quiet: float
    time: float

    def __init__(self, bursts: Sequence[Sequence[Input]], quiet: float = 0.0) -> None:
        self.bursts = [list(burst) for burst in bursts]
        self.waits = True
        self.limit = None
        self.quiet = quiet
        self.time = 0.0

    def nodelay(self, flag: bool) -> None:
        self.waits = not flag
        self.limit = None

    def timeout(self, milliseconds: int) -> None:
        self.waits = True
        self.limit = None if milliseconds < 0 else milliseconds / 1000

    def get_wch(self) -> Input:
        if self.waits and self.quiet > 0:
            passed = self.quiet if self.limit is None else min(self.quiet, self.limit)
            self.time += passed
            self.quiet -= passed
            if self.quiet > 0:
                raise curses.error("no input")
        if self.waits:
            while self.bursts and not self.bursts[0]:
                del self.bursts[0]
            if not self.bursts:
                raise EOFError
        elif not self.bursts or not self.bursts[0]:
            raise curses.error("no input")
        return self.bursts[0].pop(0)


def read(*bursts: Sequence[Input]) -> list[Keystroke]:
    """The keys the bursts are read as, to their end."""
    window = Window(bursts)
    reader = KeyReader(window)
    keys = []
    try:
        while True:
            keys.append(reader.read())
    except EOFError:
        assert window.waits and not reader.waiting
        return keys


class SequenceTest(unittest.TestCase):
    def test_what_arrives_after_an_esc_is_one_key_or_none_and_takes_its_whole_sequence(self) -> None:
        for after, key, taken in (
                ("", Key.ESC, 0),
                ("[1;2A", Key.SHIFT_UP, 5), ("[1;2B", Key.SHIFT_DOWN, 5),
                # Alt, Ctrl and both with an arrow, and Shift with one sideways.
                ("[1;3A", None, 5), ("[1;5B", None, 5), ("[1;7D", None, 5), ("[1;2C", None, 5),
                # An arrow and a function key as some terminals send them, a paste mark and a mouse report.
                ("[A", None, 2), ("[15~", None, 4), ("[200~", None, 5), ("[<0;10;5M", None, 9),
                ("OA", None, 2), ("OP", None, 2),
                ("x", None, 1), ("[", None, 1), ("O", None, 1), ("[1;", None, 3),
                # Alt as one more ESC: before a sequence, before a key the client knows, and alone.
                ("\x1b[A", None, 3), ("\x1bOA", None, 3), ("\x1b[1;2B", None, 6), ("\x1bx", None, 2),
                ("\x1b", Key.ESC, 1),
                # What follows the sequence is not of it.
                ("[1;2Bq", Key.SHIFT_DOWN, 5), ("[1;5Aj", None, 5), ("OAq", None, 2), ("xq", None, 1),
                ("[1;2B\x1b[1;2B", Key.SHIFT_DOWN, 5), ("[1;\x1b[A", None, 3)):
            with self.subTest(after=after):
                self.assertEqual(sequence(after), (key, taken))


class KeyReaderTest(unittest.TestCase):
    def test_a_read_with_an_end_is_idle_when_nothing_is_typed_by_then_and_the_key_when_it_is(self) -> None:
        window = Window([["a", "b"]], quiet=5.0)
        reader = KeyReader(window, now=lambda: window.time)
        self.assertEqual([(reader.read(2.0), window.time) for _ in range(3)],
                         [(Key.IDLE, 2.0), (Key.IDLE, 4.0), ("a", 5.0)])
        self.assertEqual((reader.read(0.0), window.time), (Key.IDLE, 5.0), "no time left is no read")
        self.assertEqual((reader.read(), window.limit, window.time), ("b", None, 5.0))

    def test_a_character_is_itself_and_a_key_that_curses_names_is_that_key(self) -> None:
        self.assertEqual(read(["a", "J", "/", "\n", "\t", "\x7f"]), ["a", "J", "/", Key.ENTER, Key.TAB, Key.BACKSPACE])
        self.assertEqual(read([curses.KEY_SF, curses.KEY_SR, curses.KEY_NPAGE, curses.KEY_F1, curses.KEY_RESIZE]),
                         [Key.SHIFT_DOWN, Key.SHIFT_UP, Key.PAGE_DOWN, Key.RESIZE])

    def test_an_esc_alone_is_esc_and_what_a_person_types_after_it_is_another_key(self) -> None:
        self.assertEqual(read(["\x1b"]), [Key.ESC])
        self.assertEqual(read(["\x1b"], ["["], ["\x1b"], ["q"]), [Key.ESC, "[", Key.ESC, "q"])
        self.assertEqual(read(["\x1b", curses.KEY_UP]), [Key.ESC, Key.UP])

    def test_shift_with_an_arrow_that_curses_did_not_put_together_is_the_key(self) -> None:
        self.assertEqual(read("\x1b[1;2B", "\x1b[1;2A"), [Key.SHIFT_DOWN, Key.SHIFT_UP])
        # Held down, or typed while the client was busy: several are here at once, with other keys.
        self.assertEqual(read("\x1b[1;2B\x1b[1;2Bj\x1b[1;2A", "q"),
                         [Key.SHIFT_DOWN, Key.SHIFT_DOWN, "j", Key.SHIFT_UP, "q"])

    def test_a_sequence_the_client_does_not_know_is_dropped_whole_and_the_next_key_arrives(self) -> None:
        for unknown in ("\x1b[1;3A", "\x1b[1;5B", "\x1bOA", "\x1bx", "\x1b\x1b[A", "\x1b[200~", "\x1b[1;"):
            with self.subTest(unknown=unknown):
                self.assertEqual(read(unknown), [])
                self.assertEqual(read(unknown, "j"), ["j"])
                self.assertEqual(read(unknown + "j"), ["j"] if unknown != "\x1b[1;" else [])
                self.assertEqual(read(unknown + "\x1b[1;2B", ["\x1b"]), [Key.SHIFT_DOWN, Key.ESC])
                self.assertEqual(read([*unknown, curses.KEY_DOWN]), [Key.DOWN])


class MemoryTermTest(unittest.TestCase):
    def test_a_float_among_the_keys_is_time_in_which_nothing_is_typed(self) -> None:
        term = MemoryTerm(keys=[1.0, "a", 3.0, "b", 9.0, "c"])
        read = [(term.read_key(within), term.now()) for within in (2.0, 2.0, 2.0, None, 0.5)]
        self.assertEqual(read, [("a", 1.0), (Key.IDLE, 3.0), ("b", 4.0), ("c", 13.0), (None, 13.0)])
