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

"""The terminal: size, draw lines of (text, style) spans, read a key, close. MemoryTerm for tests, CursesTerm real."""

import contextlib
lazy import curses  # only CursesTerm and its KeyReader need it
import itertools
import math
import os
import time
from collections import deque
from collections.abc import Callable
from collections.abc import Iterable, Sequence
from enum import StrEnum
from typing import NamedTuple, Protocol

from budget_tui.layout import width
from budget_tui.protocol import Style


class Key(StrEnum):
    """The keys that are not a single character."""
    UP = "up"
    DOWN = "down"
    LEFT = "left"
    RIGHT = "right"
    PAGE_UP = "pageup"
    PAGE_DOWN = "pagedown"
    SHIFT_UP = "shiftup"
    SHIFT_DOWN = "shiftdown"
    HOME = "home"
    END = "end"
    ENTER = "enter"
    ESC = "esc"
    TAB = "tab"
    BACK_TAB = "btab"
    BACKSPACE = "backspace"
    DELETE = "delete"
    RESIZE = "resize"
    IDLE = "idle"  # no key: nothing was typed in the time that was waited


type Keystroke = Key | str
type Resize = tuple[Key, int, int]
type Span = tuple[str, Style]
type Line = list[Span]

COLUMNS = 140  # the narrowest terminal the client is made for (07 §3)


class Look(NamedTuple):
    """How a style is drawn: in its colour, and with what is `beside` it, when the terminal has colours; with its
    attributes otherwise or when it has no colour."""
    colour: str | None
    attributes: tuple[str, ...]
    beside: tuple[str, ...] = ()

    def drawn(self, colours: bool) -> tuple[str | None, tuple[str, ...]]:
        """The colour and the attributes to draw with, on a terminal that has colours or has none."""
        return (self.colour, self.beside) if colours and self.colour else (None, self.attributes)


# The kinds of a transaction have a colour and nothing else: without colours they are plain, and the word in the
# Kind column tells them apart.
STYLES = frozendict({
    Style.NORMAL: Look(None, ()),
    Style.MUTED: Look(None, ("dim",)),
    Style.STRONG: Look(None, ("bold",)),
    Style.ACCENT: Look("cyan", ("bold",)),
    Style.GOOD: Look("green", ()),
    Style.WARN: Look("yellow", ("bold",)),
    Style.BAD: Look("red", ("reverse",)),
    Style.PAYMENT: Look("cyan", ()),
    Style.TRANSFER: Look("magenta", ()),
    Style.MONEY_IN: Look("blue", (), ("bold",)),
    Style.EXCLUDED: Look("yellow", ()),
    # curses has no attribute that strikes through: the text of a struck cell carries the strokes (layout.struck).
    Style.STRUCK: Look(None, ("dim",)),
    Style.CURSOR: Look(None, ("reverse",)),
    Style.HEADER: Look(None, ("underline",)),
})


# What a terminal sends after ESC for a key the client knows and curses may not put together: Shift with an
# arrow as xterm sends it, which screen and tmux pass on while their terminal descriptions do not name it.
SEQUENCES = frozendict({"[1;2A": Key.SHIFT_UP, "[1;2B": Key.SHIFT_DOWN})


def sequence(after: str) -> tuple[Key | None, int]:
    """What an ESC is with the characters that arrived with it: the key, None for no key at all, and how many
    of the characters belong to it. Alone it is the Esc key. Anything else is one sequence, a key of
    SEQUENCES or nothing: ESC [ with its parameters to the byte that ends it (CSI), ESC O and a byte (SS3),
    ESC and one character (Alt with it), or any of these after one more ESC (Alt again). Characters after
    the sequence are other keys."""
    match after[:1]:
        case "":
            return Key.ESC, 0
        case "\x1b":
            key, taken = sequence(after[1:])
            return (key if key is Key.ESC else None), taken + 1
        case "[":
            # Parameter and intermediate bytes are 0x20 to 0x3F, and the byte that ends it 0x40 to 0x7E.
            taken = 1 + len(list(itertools.takewhile(lambda c: " " <= c <= "?", after[1:])))
            if "@" <= after[taken:taken + 1] <= "~":
                taken += 1
        case "O":
            taken = min(len(after), 2)
        case _:
            taken = 1
    return SEQUENCES.get(after[:taken]), taken


class Term(Protocol):
    def size(self) -> tuple[int, int]:
        """Rows, then columns."""

    def draw(self, lines: Sequence[Line]) -> None: ...

    def read_key(self, within: float | None = None) -> Keystroke | None:
        """The next key, or None when there will be no more. With `within`, `Key.IDLE` when that many seconds
        pass and nothing is typed."""

    def now(self) -> float:
        """The time in seconds, from a start that says nothing: what a wait is measured by."""

    def close(self) -> None: ...


class MemoryTerm:
    """A fixed-size terminal fed from a list of keys. A key ("resize", columns, rows) changes the size, and a
    float is that many seconds in which nothing is typed: its clock, which starts at 0, moves only by those.
    Every frame drawn is kept as (columns, lines of text); `cells` is the last one with its styles."""

    columns: int
    rows: int
    keys: list[Keystroke | Resize | float]
    cells: list[Line]
    frames: list[tuple[int, list[str]]]
    clock: float
    closed: bool

    def __init__(self, columns: int = COLUMNS, rows: int = 24, keys: Iterable[Keystroke | Resize | float] = ()) -> None:
        self.columns, self.rows = columns, rows
        self.keys = list(keys)
        self.cells = []
        self.frames = []
        self.clock = 0.0
        self.closed = False

    def size(self) -> tuple[int, int]:
        return self.rows, self.columns

    def draw(self, lines: Sequence[Line]) -> None:
        self.cells = [list(line) for line in lines]
        self.frames.append((self.columns, self.lines))

    @property
    def lines(self) -> list[str]:
        return ["".join(text for text, _ in line) for line in self.cells]

    def read_key(self, within: float | None = None) -> Keystroke | None:
        until = None if within is None else self.clock + within
        while self.keys:
            match self.keys.pop(0):
                case float() as quiet if until is not None and self.clock + quiet >= until:
                    if self.clock + quiet > until:
                        self.keys.insert(0, self.clock + quiet - until)
                    self.clock = until
                    return Key.IDLE
                case float() as quiet:
                    self.clock += quiet
                case tuple((_, columns, rows)):
                    self.columns, self.rows = columns, rows
                    return Key.RESIZE
                case key:
                    return key
        return None

    def now(self) -> float:
        return self.clock

    def close(self) -> None:
        self.closed = True


class KeyReader:
    """The keys of a curses window in keypad mode. It hands over a key its terminal description names as a
    number, and anything else a character at a time, so a sequence it does not know arrives as ESC and loose
    characters: what has arrived with an ESC is read without waiting and taken as `sequence` says, whole.
    `now` is the clock a wait with an end is measured by."""

    window: curses.window
    now: Callable[[], float]
    keys: dict[int, Key]
    chars: dict[str, Key]
    waiting: deque[str | int]

    def __init__(self, window: curses.window, now: Callable[[], float] = time.monotonic) -> None:
        self.window = window
        self.now = now
        self.keys = {curses.KEY_UP: Key.UP, curses.KEY_DOWN: Key.DOWN, curses.KEY_LEFT: Key.LEFT,
                     curses.KEY_RIGHT: Key.RIGHT, curses.KEY_PPAGE: Key.PAGE_UP, curses.KEY_NPAGE: Key.PAGE_DOWN,
                     # Shift with an arrow, where the terminal sends it as its terminfo entry says (kri, kind).
                     curses.KEY_SR: Key.SHIFT_UP, curses.KEY_SF: Key.SHIFT_DOWN,
                     curses.KEY_HOME: Key.HOME, curses.KEY_END: Key.END, curses.KEY_ENTER: Key.ENTER,
                     curses.KEY_BACKSPACE: Key.BACKSPACE, curses.KEY_DC: Key.DELETE, curses.KEY_BTAB: Key.BACK_TAB,
                     curses.KEY_RESIZE: Key.RESIZE}
        self.chars = {"\n": Key.ENTER, "\r": Key.ENTER, "\t": Key.TAB, "\x7f": Key.BACKSPACE,
                      "\x08": Key.BACKSPACE}
        self.waiting = deque()

    def read(self, within: float | None = None) -> Keystroke:
        """The next key, waited for; with `within`, for that many seconds at most, and then `Key.IDLE`."""
        until = None if within is None else self.now() + within
        while True:
            match self.next(until):
                case None:
                    return Key.IDLE
                case "\x1b":
                    after = self.arrived()
                    key, taken = sequence("".join(itertools.takewhile(lambda k: isinstance(k, str), after)))
                    self.waiting.extend(after[taken:])
                    if key is not None:
                        return key
                case str() as char:
                    return self.chars.get(char, char)
                case int() as code if code in self.keys:
                    return self.keys[code]

    def next(self, until: float | None) -> str | int | None:
        """What was read ahead, and then what the window has next, waited for: without end, or until the
        clock reads `until`, and then None."""
        if self.waiting:
            return self.waiting.popleft()
        while True:
            left = None if until is None else until - self.now()
            if left is not None and left <= 0:
                return None
            self.window.timeout(-1 if left is None else math.ceil(left * 1000))
            try:
                return self.window.get_wch()
            except curses.error:
                continue

    def arrived(self) -> list[str | int]:
        """Everything that is here already, read ahead or not, in order; `waiting` is left empty."""
        here = [*self.waiting]
        self.waiting.clear()
        self.window.nodelay(True)
        try:
            while True:
                here.append(self.window.get_wch())
        except curses.error:
            return here
        finally:
            self.window.nodelay(False)  # the next read says how long it waits


class CursesTerm:
    screen: curses.window
    attrs: dict[Style, int]
    reader: KeyReader
    closed: bool

    def __init__(self) -> None:
        os.environ.setdefault("ESCDELAY", "25")
        self.screen = curses.initscr()
        try:
            curses.noecho()
            curses.cbreak()
            self.screen.keypad(True)
            with contextlib.suppress(curses.error):
                curses.curs_set(0)
            self.attrs = self._attrs()
        except Exception:
            curses.endwin()
            raise
        self.reader = KeyReader(self.screen)
        self.closed = False

    def _attrs(self) -> dict[Style, int]:
        flags = {"bold": curses.A_BOLD, "dim": curses.A_DIM, "reverse": curses.A_REVERSE,
                 "underline": curses.A_UNDERLINE}
        colours = curses.has_colors()
        if colours:
            curses.start_color()
            try:
                curses.use_default_colors()
                background = -1
            except curses.error:
                background = curses.COLOR_BLACK
        attrs = {}
        for n, (style, look) in enumerate(sorted(STYLES.items()), start=1):
            colour, attributes = look.drawn(colours and n < curses.COLOR_PAIRS)
            attrs[style] = 0
            if colour:
                curses.init_pair(n, getattr(curses, f"COLOR_{colour.upper()}"), background)
                attrs[style] = curses.color_pair(n)
            for flag in attributes:
                attrs[style] |= flags[flag]
        return attrs

    def size(self) -> tuple[int, int]:
        return self.screen.getmaxyx()

    def draw(self, lines: Sequence[Line]) -> None:
        self.screen.erase()
        rows, columns = self.size()
        for y, line in enumerate(lines[:rows]):
            x = 0
            for text, style in line:
                if text and x < columns:
                    # writing the bottom-right cell moves the cursor off the screen, which curses reports
                    with contextlib.suppress(curses.error):
                        self.screen.addstr(y, x, text, self.attrs.get(style, 0))
                x += width(text)
        self.screen.refresh()

    def read_key(self, within: float | None = None) -> Keystroke:
        return self.reader.read(within)

    def now(self) -> float:
        return self.reader.now()

    def close(self) -> None:
        if not self.closed:
            self.closed = True
            self.screen.keypad(False)
            curses.nocbreak()
            curses.echo()
            curses.endwin()
