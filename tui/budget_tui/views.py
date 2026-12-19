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

"""A Screen or Form plus the client's state into lines of (text, style) spans, each exactly as wide as the terminal."""

import dataclasses
import functools
import os
from collections.abc import Callable, Collection, Iterable, Sequence
from enum import Enum, StrEnum
from typing import NamedTuple, Self

from budget_tui import layout, paths
from budget_tui.layout import GAP, char_width, clean, pad, struck, truncate, width, wrap
from budget_tui.protocol import (Action, Align, Block, BlockType, Cell, Column, DetailBlock, FieldType,
                                 Form, FormField, Level, ListBlock, Message, Option, Params, RowKind, Scope,
                                 Screen, Select, StatsBlock, Style, TextBlock, cell_text, has_more, loaded, unfinished)
from budget_tui.term import STYLES, Key, Keystroke, Line, Span

INDENT = 2
FOOT = 2  # the lines under the body: the footer and the status
METER = 10
BOX_MAX = 64
HINT_MIN = 30  # the narrowest column in which what an action does is read beside its label
FEW = 5  # the options that a choice lists however little room the form leaves it
HINTS = frozendict({FieldType.MONEY: "0.00", FieldType.MONTH: "YYYY-MM", FieldType.DATE: "YYYY-MM-DD",
                    FieldType.FILE: "Tab completes", FieldType.FILES: "Tab completes"})
# How the line of a field is written where the hint beside it has no room to say: shown under the field.
WAYS = frozendict({FieldType.FILES: "Paths with spaces between them, a folder, or a pattern such as "
                                    "~/Downloads/*.csv."})
PATHS = (FieldType.FILE, FieldType.FILES)
# What a choice with the focus says beside it: the longest that fits.
CHOICE_HINTS = ("  ← → changes, type narrows", "  ← → changes")
LEVELS = frozendict({Level.INFO: Style.ACCENT, Level.WARN: Style.WARN, Level.ERROR: Style.BAD})
SCOPES = frozendict({Scope.ROW: " (row)", Scope.SELECTION: " (marked rows)"})
MOVE_KEYS = (("up down k j", "a row"), ("Shift-up Shift-down K J", "a page"), ("PgUp PgDn", "a page"),
             ("g G Home End", "top and bottom of the list"), ("Tab", "next list"))
CLIENT_KEYS = (("space", "mark a row"), ("r", "reload"), ("q Esc", "back; quit from the first screen"),
               ("?", "this help"))
SHOWN_ON_SPACE = frozenset({"reverse", "underline"})


class Pin(Enum):
    """Where a line of a list stays while a body too tall for its space scrolls."""
    TOP = "top"
    BOTTOM = "bottom"


class BodyLine(NamedTuple):
    """A line of a block. A line of a list also says which cursor row it belongs to, if any, where it stays
    when the body scrolls, and which list it is from: `listing` is the same for every line of one list."""
    spans: Line
    row: str | None = None
    pin: Pin | None = None
    listing: object | None = None


def dicts[T](items: Iterable[T]) -> list[T]:
    """The entries of a list from the core that have the right shape to be read at all."""
    return [item for item in items if isinstance(item, dict)]


def text_of(cell: Cell | None) -> str:
    """A cell's text as it is drawn: one line, and struck through when that is its style."""
    text = clean(cell_text(cell))
    match cell:
        case {"style": Style.STRUCK}:
            return struck(text)
    return text


def style_of(cell: Cell | None) -> Style:
    style = cell.get("style") if isinstance(cell, dict) else None
    return Style(style) if style in STYLES else Style.NORMAL


def value_spans(cell: Cell | None) -> Line:
    spans = [(text_of(cell), style_of(cell))]
    match cell:
        case {"meter": int() | float() as fraction}:
            bar = layout.meter(fraction, METER)
            spans += [(" ", Style.NORMAL), (bar, Style.BAD if bar.endswith("!") else style_of(cell))]
    return spans


def fit(spans: Iterable[Span], w: int, fill: Style = Style.NORMAL) -> Line:
    """Spans cut to w columns, the cut marked with an ellipsis, and padded to exactly w."""
    out, used = [], 0
    for text, style in spans:
        if used >= w:
            break
        text = truncate(text, w - used)
        out.append((text, style))
        used += width(text)
    if used < w:
        out.append((" " * (w - used), fill))
    return out


def restyle(spans: Iterable[Span], style: Style) -> Line:
    return [(text, style) for text, _ in spans]


def cut(spans: Iterable[Span], a: int, b: int) -> Line:
    """The columns a to b of a line; a wide character split by an edge becomes spaces, and a combining mark
    goes where its character goes."""
    out, col, kept = [], 0, False
    for text, style in spans:
        part = ""
        for c in text:
            cw = char_width(c)
            if not cw:
                part += c if kept else ""
                continue
            kept = a <= col and col + cw <= b
            if kept:
                part += c
            elif col < b and col + cw > a:
                part += " " * (min(b, col + cw) - max(a, col))
            col += cw
        if part:
            out.append((part, style))
    return out


def indented(spans: Line) -> Line:
    return [(" " * INDENT, Style.NORMAL), *spans]


def blank(spans: Iterable[Span]) -> bool:
    """Whether a line shows nothing: it has no text, and no style that shows on a space."""
    return not any(text.strip() or SHOWN_ON_SPACE & {*STYLES[style].attributes} for text, style in spans)


# Blocks

def list_lines(block: ListBlock, w: int, cursor: str | None, marked: Collection[str]) -> list[BodyLine]:
    """The lines of a list. Its column header is pinned to the top, the total rows that end it to the bottom."""
    fields = dicts(block.get("fields", []))
    rows = dicts(block.get("rows", []))
    if not rows or not fields:
        return [BodyLine(indented([(clean(block.get("empty_text") or "Nothing here."), Style.MUTED)]))]
    multi = block.get("select") == Select.MULTI
    selectable = block.get("select", Select.NONE) != Select.NONE
    columns = layout.fit_columns(fields, layout.natural_widths(fields, rows, text_of), w - INDENT)
    listing = object()
    widths = dict(columns)
    header = [(layout.header(f, widths.get(i)), Style.HEADER) for i, f in enumerate(fields)]
    out = [BodyLine(indented(join_columns(fields, columns, header)), pin=Pin.TOP, listing=listing)]
    tail = len(rows)
    while tail and rows[tail - 1].get("kind") == RowKind.TOTAL:
        tail -= 1
    for n, row in enumerate(rows):
        kind = row.get("kind", RowKind.DATA)
        cells = list(row.get("cells", []))[:len(fields)]
        cells = [(text_of(c), style_of(c)) for c in cells + [""] * (len(fields) - len(cells))]
        rid = row.get("id") if kind == RowKind.DATA and selectable else None
        if layout.heading(row, fields, text_of):
            spans = [("  ".join(t for t, _ in cells if t), Style.STRONG)]
        else:
            spans = join_columns(fields, columns, cells)
        if kind != RowKind.DATA:
            spans = restyle(spans, Style.STRONG)
        on = rid is not None and rid == cursor
        line = [((">" if on else " ") + ("*" if multi and rid in marked else " "), Style.ACCENT), *spans]
        pin = Pin.BOTTOM if n >= tail and not blank(spans) else None
        out.append(BodyLine(restyle(line, Style.CURSOR) if on else line, rid, pin, listing))
    return out


def join_columns(fields: Sequence[Column], columns: Iterable[tuple[int, int]], cells: Sequence[Span]) -> Line:
    spans = []
    for n, (i, cw) in enumerate(columns):
        if n:
            spans.append((" " * GAP, Style.NORMAL))
        text, style = cells[i]
        spans.append((pad(text, cw, fields[i].get("align", Align.LEFT)), style))
    return spans


def detail_lines(block: DetailBlock, w: int) -> list[Line]:
    out: list[Line] = []
    for g, group in enumerate(dicts(block.get("groups", []))):
        if group.get("title"):
            out += ([[]] if g else []) + [indented([(part, Style.STRONG)])
                                          for part in wrap(group["title"], w - INDENT)]
        items = dicts(group.get("items", []))
        lw = min(max((width(clean(i.get("label", ""))) for i in items), default=0), (w - INDENT) // 2)
        for item in items:
            (text, style), *meter = value_spans(item.get("value"))
            parts = wrap(text, max(1, w - INDENT - lw - GAP))
            for k, part in enumerate(parts):
                label = pad(clean(item.get("label", "")) if k == 0 else "", lw)
                tail = meter if k == len(parts) - 1 else []
                out.append(indented([(label, Style.MUTED), (" " * GAP, Style.NORMAL), (part, style), *tail]))
    return out


def stats_lines(block: StatsBlock, w: int) -> list[Line]:
    out: list[Line] = []
    line: Line = []
    used = 0
    for item in dicts(block.get("items", [])):
        spans = [(clean(item.get("label", "")) + " ", Style.MUTED), *value_spans(item.get("value"))]
        if item.get("note"):
            spans.append((f" ({clean(item["note"])})", Style.MUTED))
        size = sum(width(t) for t, _ in spans)
        if line and used + 3 + size > w - INDENT:
            out.append(indented(line))
            line, used = [], 0
        line += ([("   ", Style.NORMAL)] if line else []) + spans
        used += (3 if used else 0) + size
    return out + [indented(line)] if line else out


def text_lines(block: TextBlock, w: int) -> list[Line]:
    return [indented([(part, style_of(cell))]) for cell in block.get("lines", [])
            for part in wrap(text_of(cell), w - INDENT)]


def block_lines(block: Block, w: int, cursor: str | None, marked: Collection[str]) -> list[BodyLine]:
    if not isinstance(block, dict):
        return []
    match block.get("type"):
        case BlockType.LIST:
            return list_lines(block, w, cursor, marked)
        case BlockType.DETAIL:
            lines = detail_lines(block, w)
        case BlockType.STATS:
            lines = stats_lines(block, w)
        case BlockType.TEXT:
            lines = text_lines(block, w)
        case kind:
            lines = [indented([(f"A part of this screen ({clean(kind)}) cannot be shown here.", Style.MUTED)])]
    return [BodyLine(spans) for spans in lines]


# The screen

@dataclasses.dataclass(frozen=True, slots=True)
class Body:
    """The part of a screen between its title and its footer, which scrolls when it is taller than its space.

    While it scrolls, one list keeps its pinned lines in view: its column header on the first line once that
    has scrolled off, and its total rows on the last lines until the scroll reaches them. That list is the
    one holding the cursor, or without a cursor the last one with total rows."""

    lines: list[Line]
    cursor: int | None  # the line of the cursor row
    at_start: bool  # no row the cursor can rest on precedes it
    at_end: bool  # none follows it
    header: int | None
    totals: range
    end: int  # where the list with the pinned lines ends
    unfinished: list[tuple[int, ListBlock]]  # each list with rows still to fetch, and where its lines end

    @classmethod
    def of(cls, screen: Screen, w: int, cursor: str | None, marked: Collection[str] = ()) -> Self:
        body: list[BodyLine] = []
        more: list[tuple[int, ListBlock]] = []
        heading = False
        for block in screen.get("blocks", []):
            if lines := block_lines(block, w, cursor, marked):
                kind = block.get("type")
                if body and not (heading and kind == BlockType.LIST):
                    body.append(BodyLine([]))
                body += lines
                heading = kind == BlockType.TEXT and len(lines) == 1
                if has_more(block):
                    more.append((len(body), block))
        while body and blank(body[-1].spans):  # nothing to scroll to
            body.pop()
        here = next((n for n, line in enumerate(body) if line.row is not None and line.row == cursor), None)
        listing = body[here].listing if here is not None else next(
            (line.listing for line in reversed(body) if line.pin == Pin.BOTTOM), None)
        mine = [n for n, line in enumerate(body) if listing is not None and line.listing is listing]
        totals = [n for n in mine if body[n].pin == Pin.BOTTOM]
        return cls(lines=[line.spans for line in body],
                   cursor=here,
                   at_start=here is not None and all(line.row is None for line in body[:here]),
                   at_end=here is not None and all(line.row is None for line in body[here + 1:]),
                   header=next((n for n in mine if body[n].pin == Pin.TOP), None),
                   totals=range(totals[0], totals[-1] + 1) if totals else range(0),
                   end=mine[-1] + 1 if mine else 0, unfinished=more)

    def pins(self, height: int) -> tuple[int, int]:
        """How many lines are pinned to the top and to the bottom of a space this tall: none when everything
        fits, and where the pinned lines would leave no room for a row, the totals alone, then none."""
        if len(self.lines) <= height:
            return 0, 0
        header, totals = int(self.header is not None), len(self.totals)
        if header + totals < height:
            return header, totals
        return (0, totals) if totals < height else (0, 0)

    def window(self, scroll: int, height: int) -> tuple[list[Line], int]:
        """The lines shown in a space this tall, and the scroll offset used: the one asked for, moved as far
        as it takes to keep the cursor row in view and clear of the pinned lines. Only from the first cursor
        row may the body scroll back to its start and from the last on to its end, leaving the row behind, so
        that what precedes and what follows the rows can be reached."""
        top, bottom = self.pins(height)
        if self.cursor is not None and not self.at_end:
            scroll = min(scroll, self.cursor - top)
        if self.cursor is not None and not self.at_start:
            scroll = max(scroll, self.cursor + 1 + bottom - height)
        scroll = max(0, min(scroll, len(self.lines) - height))
        lines = self.lines[scroll:scroll + height]
        if top and self.header < scroll < self.end - 1:
            lines[0] = self.lines[self.header]
        if bottom and self.totals.stop > scroll + height:
            lines[-bottom:] = self.lines[self.totals.start:self.totals.stop]
        return lines, scroll

    def wanting(self, scroll: int, height: int) -> ListBlock | None:
        """The first list to fetch more rows of (07 §3): one whose lines end within one window height of the
        cursor row or of the window, which is at this scroll in a space this tall."""
        reach = max(scroll + height, 0 if self.cursor is None else self.cursor + 1) + height
        return next((block for end, block in self.unfinished if end <= reach), None)

    def page(self, height: int) -> int:
        """A page is the rows that show between the pinned lines, less one so that the pages overlap."""
        top, bottom = self.pins(height)
        return max(1, height - top - bottom - 1)


def title_lines(screen: Screen, w: int, h: int) -> list[Line]:
    """The title with the subtitle beside it. A subtitle that does not fit there goes on a line of its own, as
    long as that leaves the body a line, and one too long for where it goes is cut in the middle: its end
    says how the screen is filtered."""
    title = (clean(screen.get("title", "")), Style.STRONG)
    subtitle = clean(screen.get("subtitle") or "")
    if not subtitle:
        return [fit([title], w)]
    beside = w - width(title[0]) - GAP
    if width(subtitle) > beside and h > 2 + FOOT:
        return [fit([title], w), fit([(layout.truncate_middle(subtitle, w), Style.MUTED)], w)]
    return [fit([title, (" " * GAP + layout.truncate_middle(subtitle, beside), Style.MUTED)], w)]


def message_lines(message: Message | None, w: int) -> list[str]:
    """A message's text on as many lines as it takes at this width, broken at spaces; none without a message."""
    return wrap(message["text"], w) if isinstance(message, dict) and message.get("text") else []


def body_height(screen: Screen, w: int, h: int, message: Message | None = None) -> int:
    """The lines a terminal this size has for the body, between the title and the footer. A message wider
    than the terminal takes the lines it needs beyond the last from the body, which keeps one."""
    room = max(0, h - len(title_lines(screen, w, h)) - FOOT)
    return room - max(0, min(len(message_lines(message, w)), room) - 1)


def page(screen: Screen, w: int, h: int, cursor: str | None, message: Message | None = None) -> int:
    """How many rows a page key goes on this screen in a terminal this size, under this message."""
    return Body.of(screen, w, cursor).page(body_height(screen, w, h, message))


def wanting(screen: Screen, w: int, h: int, cursor: str | None, scroll: int,
            message: Message | None = None) -> ListBlock | None:
    """The list of this screen to fetch more rows of now, if any, in a terminal this size, under this message."""
    if not unfinished(screen):
        return None
    height = body_height(screen, w, h, message)
    body = Body.of(screen, w, cursor)
    return body.wanting(body.window(scroll, height)[1], height)


def status_of(screen: Screen) -> str:
    """The screen's status, and before it how many rows are here of a list that has more to come (07 §3)."""
    notes = [*(f"{loaded(block):,} loaded so far" for block in unfinished(screen)[:1]),
             clean(screen.get("status") or "")]
    return " · ".join(note for note in notes if note)


def render(screen: Screen | None, w: int, h: int, cursor: str | None = None, marked: Collection[str] = (),
           scroll: int = 0, message: Message | None = None, form: FormState | None = None,
           help: Help | None = None) -> tuple[list[Line], int]:
    """Lines for the whole terminal, and the scroll offset actually used. An open help is drawn where it is
    scrolled to, which it is told to keep within what this size shows of it."""
    if w <= 0 or h <= 0:
        return [], scroll
    screen = screen if isinstance(screen, dict) else {}
    height = body_height(screen, w, h, message)
    body, scroll = Body.of(screen, w, cursor, marked).window(scroll, height)
    last = status_lines(status_of(screen), message, w, body_height(screen, w, h) - height + 1)
    lines = [*title_lines(screen, w, h), *(fit(spans, w) for spans in body), *[fit([], w)] * (height - len(body)),
             footer(screen.get("actions", []), w), *last]
    if h < len(lines):
        lines = [lines[-1] if message else lines[0]][:h]
    # A box is drawn over the whole screen, and above a message of several lines, which stays in view.
    under = last if len(last) > 1 else []
    above = lines[:len(lines) - len(under)]
    if form is not None:
        overlay(above, form.box(w, len(above)), w)
    elif help is not None:
        overlay(above, help.box(screen.get("actions", []), w, len(above)), w)
    return [*above, *under], scroll


def footer(actions: Iterable[Action], w: int) -> Line:
    spans: Line = []
    used, reserve = 0, width("? help")
    for action in dicts(actions):
        piece = [(clean(action.get("key", "")), Style.STRONG),
                 (" " + clean(action.get("label", "")) + "  ", Style.NORMAL)]
        size = sum(width(t) for t, _ in piece)
        if used + size + reserve > w:
            break
        spans += piece
        used += size
    return fit([*spans, ("?", Style.STRONG), (" help", Style.NORMAL)], w)


def status_lines(status: str, message: Message | None, w: int, most: int = 1) -> list[Line]:
    """The last lines of the screen: the screen's status, or the message in its level's style, on the first
    `most` of the lines it takes (07 §3). The status is beside the message's last line where it fits."""
    texts = message_lines(message, w)
    if not texts:
        return [fit([(status, Style.MUTED)], w)]
    lines: list[Line] = [[(text, LEVELS.get(message.get("level"), Style.ACCENT))] for text in texts[:max(1, most)]]
    room = w - width(texts[-1]) - width(status)
    if status and len(lines) == len(texts) and room >= GAP:
        lines[-1] += [(" " * room, Style.NORMAL), (status, Style.MUTED)]
    return [fit(spans, w) for spans in lines]


# Boxes over the screen: help and forms

def box_width(w: int, most: int = BOX_MAX) -> int:
    return min(most, w - 2)


def frame(body: Sequence[Line], focus: range, w: int, h: int, style: Style = Style.NORMAL,
          most: int = BOX_MAX) -> list[Line]:
    """Body lines inside a border. A body too tall for the height is scrolled just far enough to show the
    focus lines to their end, or from their start when they are too many themselves."""
    bw = box_width(w, most)
    if bw < 5 or h < 3:
        return [fit(spans, max(bw, 0)) for spans in body[:max(h, 0)]]
    room = h - 2
    start = max(0, min(focus.stop - room, focus.start))
    return [[("┌" + "─" * (bw - 2) + "┐", style)],
            *([("│ ", style), *fit(spans, bw - 4), (" │", style)] for spans in body[start:start + room]),
            [("└" + "─" * (bw - 2) + "┘", style)]]


def overlay(lines: list[Line], box: Sequence[Line], w: int) -> None:
    """Draws the box over the middle of the lines, in place."""
    if not box:
        return
    bw = sum(width(t) for t, _ in box[0])
    x, y = max(0, (w - bw) // 2), max(0, (len(lines) - len(box)) // 2)
    for k, row in enumerate(box[:len(lines) - y]):
        lines[y + k] = cut(lines[y + k], 0, x) + row + cut(lines[y + k], x + bw, w)


class Helped(NamedTuple):
    """What the help says of a screen's actions: of each its key, its label and what it does as the core says
    it (05 §5.4), and how wide the first two columns are."""
    own: list[tuple[str, str, str]]
    keys: int
    labels: int

    @classmethod
    def of(cls, actions: Iterable[Action]) -> Self:
        own = [(clean(a.get("key", "")), clean(a.get("label", "")) + SCOPES.get(a.get("scope"), ""),
                clean(a.get("hint", ""))) for a in dicts(actions)]
        return cls(own, max(width(k) for k, *_ in [*own, *MOVE_KEYS, *CLIENT_KEYS]),
                   max((width(label) for _, label, _ in own), default=0))

    def most(self) -> int:
        """The widest box the help has a use for: one in which no line of it wraps."""
        hints = max((width(hint) for *_, hint in self.own), default=0)
        return max(BOX_MAX, self.keys + self.labels + hints + 2 * GAP + 4) if hints else BOX_MAX


def help_lines(actions: Iterable[Action], w: int) -> list[Line]:
    """The keys there are, for a box w wide inside: those that move, the screen's own, and the client's. What
    an action does stands beside its label and wraps within its column; where that column would be too
    narrow to read, it is under the label."""
    own, kw, lw = Helped.of(actions)
    beside = w - kw - lw - 2 * GAP

    def table(pairs: Iterable[tuple[str, str]]) -> list[Line]:
        return [[(pad(k, kw), Style.STRONG), (" " * GAP + label, Style.NORMAL)] for k, label in pairs]

    def said(key: str, label: str, hint: str) -> list[Line]:
        if not hint:
            return table([(key, label)])
        if beside < HINT_MIN:
            return [*table([(key, label)]),
                    *([(" " * (kw + GAP) + part, Style.MUTED)] for part in wrap(hint, max(1, w - kw - GAP)))]
        first, *rest = wrap(hint, beside)
        return [[(pad(key, kw), Style.STRONG), (" " * GAP + pad(label, lw), Style.NORMAL),
                 (" " * GAP + first, Style.MUTED)],
                *([(" " * (kw + lw + 2 * GAP) + part, Style.MUTED)] for part in rest)]

    return [[("Moving in a list", Style.STRONG)], *table(MOVE_KEYS), [],
            [("Keys on this screen", Style.STRONG)], *(line for one in own for line in said(*one)), [],
            [("Keys everywhere", Style.STRONG)], *table(CLIENT_KEYS)]


@dataclasses.dataclass(slots=True)
class Help:
    """The help over a screen (07 §3). It opens at its top. Where the terminal is too short for all of it, the
    keys that move in a list scroll it, and its last line, which says so, stays in view. `last` and `page`
    are of the size it was last drawn at: how far it can be scrolled, and how far a page key scrolls it."""

    scroll: int = 0
    last: int = 0
    page: int = 1

    def move(self, rows: int = 0, pages: int = 0) -> None:
        self.scroll = max(0, min(self.last, self.scroll + rows + pages * self.page))

    def box(self, actions: Iterable[Action], w: int, h: int) -> list[Line]:
        most = Helped.of(actions).most()
        keys = help_lines(actions, max(0, box_width(w, most) - 4))
        whole = [*keys, [], [("Any key closes this help.", Style.MUTED)]]
        room = h - 2
        self.last = len(keys) - (room - 1) if len(whole) > room > 1 else 0
        self.page = max(1, room - 2)
        self.move()
        if self.last == 0:
            return frame(whole, range(1), w, h, most=most)
        closing: Line = [("Movement keys scroll; any other key closes.", Style.MUTED)]
        return frame([*keys[self.scroll:self.scroll + room - 1], closing], range(1), w, h, most=most)


# Forms

class Closing(StrEnum):
    """How a key ends a form."""
    SUBMIT = "submit"
    CANCEL = "cancel"


def around(size: Callable[[int], int], count: int, at: int, room: int) -> range:
    """The run of options around the one at `at`, of `count`, that fits a room of that many lines, each
    option taking the lines `size` says: it grows by the option before and by the one after, in turn, while
    either fits. The option at `at` is in it whatever the room, and no size is asked for but of the options
    in it and the two beside it."""
    first, last, used = at, at, size(at)
    while True:
        before = first > 0 and used + size(first - 1) <= room
        if before:
            first -= 1
            used += size(first)
        after = last + 1 < count and used + size(last + 1) <= room
        if after:
            last += 1
            used += size(last)
        if not (before or after):
            return range(first, last + 1)


def common_prefix(names: Collection[str]) -> str:
    """The longest text that every name starts with."""
    first, last = min(names), max(names)
    return first[:next((n for n, (a, b) in enumerate(zip(first, last)) if a != b), len(first))]


@dataclasses.dataclass(slots=True)
class Edit:
    """What has been typed into one field: a line of text and its caret, the option picked in a choice, a
    toggle's state, the client's own error for the field, and the names the last completion offered."""

    text: str
    caret: int
    pick: int
    on: bool
    error: str | None = None
    matches: list[str] = dataclasses.field(default_factory=list)

    def press(self, key: Keystroke) -> None:
        """Applies a key to the line of text."""
        text, at = self.text, self.caret
        match key:
            case _ if len(key) == 1 and key.isprintable():
                text, at = text[:at] + key + text[at:], at + 1
            case Key.BACKSPACE if at:
                text, at = text[:at - 1] + text[at:], at - 1
            case Key.DELETE:
                text = text[:at] + text[at + 1:]
            case Key.LEFT:
                at = max(0, at - 1)
            case Key.RIGHT:
                at = min(len(text), at + 1)
            case Key.HOME:
                at = 0
            case Key.END:
                at = len(text)
            case "\x15":  # Ctrl-U
                text, at = "", 0
        self.text, self.caret, self.matches = text, at, []

    def complete(self, several: bool = False) -> None:
        """Completes the text as a file path as far as the names in its folder agree; of a line of `several`
        paths, the last one."""
        start, typed = paths.last(self.text) if several else (0, self.text)
        path = os.path.expanduser(typed)
        folder, prefix = os.path.split(path)
        try:
            names = sorted(n for n in os.listdir(folder or ".")
                           if n.startswith(prefix) and (prefix.startswith(".") or not n.startswith(".")))
        except OSError:
            names = []
        if names:
            path = os.path.join(folder, common_prefix(names))
            if len(names) == 1 and os.path.isdir(path):
                path += os.sep
        self.text = self.text[:start] + (paths.quoted(path) if several else path)
        self.caret, self.matches = len(self.text), names if len(names) > 1 else []
        self.error = None if names else "No file matches."


class FormState:
    """What is being typed into a form: an Edit per field, and which field has the focus. The focus starts on
    the first field that has an error; without one, where it was when this is the form that was open,
    answered again; otherwise on the first field."""

    form: Form
    fields: list[FormField]
    focus: int
    edits: list[Edit]

    def __init__(self, form: Form, previous: FormState | None = None) -> None:
        self.form = form
        self.fields = dicts(form.get("fields", []))
        again = previous is not None and previous.names() == self.names()
        self.focus = next((n for n, f in enumerate(self.fields) if f.get("error")), previous.focus if again else 0)
        self.edits = []
        for f in self.fields:
            value = f.get("value")
            pick = next((n for n, o in enumerate(self.options_of(f)) if o.get("value") == value), 0)
            text = "" if f.get("type") in (FieldType.CHOICE, FieldType.TOGGLE) or value is None else str(value)
            if f.get("type") in PATHS and previous is not None and not text:
                text = previous.path_for(f.get("name"))
            self.edits.append(Edit(text, len(text), pick, value is True))

    @staticmethod
    def options_of(field: FormField) -> list[Option]:
        return dicts(field.get("options") or [])

    def names(self) -> list[str | None]:
        return [f.get("name") for f in self.fields]

    def path_for(self, name: str | None) -> str:
        return next((e.text for f, e in zip(self.fields, self.edits)
                     if f.get("name") == name and f.get("type") in PATHS), "")

    def matching(self, n: int) -> list[int]:
        """The options of field n that the text typed into it narrows to, by index."""
        query = self.edits[n].text.casefold()
        return [k for k, o in enumerate(self.options_of(self.fields[n]))
                if query in clean(o.get("label", "")).casefold()]

    def handle(self, key: Keystroke) -> Closing | None:
        """Applies a key, and says whether it ends the form."""
        match key:
            case Key.ESC:
                return Closing.CANCEL
            case Key.ENTER:
                return Closing.SUBMIT
        if not self.fields:
            return None
        n = self.focus
        edit, kind = self.edits[n], self.fields[n].get("type")
        match key, kind:
            case Key.TAB, FieldType.FILE | FieldType.FILES:
                edit.complete(kind == FieldType.FILES)
            case Key.TAB | Key.BACK_TAB, _:
                self.move(1 if key == Key.TAB else -1)
            case Key.UP | Key.DOWN, _:
                self.move(1 if key == Key.DOWN else -1)
            case Key.LEFT | Key.RIGHT, FieldType.CHOICE:
                shown = self.matching(n)
                at = shown.index(edit.pick) + (1 if key == Key.RIGHT else -1) if edit.pick in shown else 0
                if 0 <= at < len(shown):
                    edit.pick = shown[at]
            case " " | Key.LEFT | Key.RIGHT, FieldType.TOGGLE:
                edit.on = not edit.on
            case "y" | "n", FieldType.TOGGLE:
                edit.on = key == "y"
            case _, FieldType.TOGGLE:
                pass
            case _:
                edit.press(key)
                if kind == FieldType.CHOICE and (shown := self.matching(n)) and edit.pick not in shown:
                    edit.pick = shown[0]
        return None

    def move(self, step: int) -> None:
        self.focus = max(0, min(len(self.fields) - 1, self.focus + step))

    def values(self) -> Params | None:
        """Field name to value for the submit, or None when a file field names something that cannot be sent
        (the error is shown). A file field left empty sends nothing."""
        out: Params = {}
        ok = True
        for field, edit in zip(self.fields, self.edits):
            name = field.get("name")
            match field.get("type"):
                case FieldType.TOGGLE:
                    out[name] = edit.on
                case FieldType.CHOICE:
                    options = self.options_of(field)
                    out[name] = options[edit.pick].get("value") if options else field.get("value")
                case FieldType.FILE | FieldType.FILES as kind:
                    one = os.path.expanduser(edit.text.strip())
                    try:
                        files = paths.sent(edit.text) if kind == FieldType.FILES else paths.read([one] if one else [])
                    except paths.PathError as e:
                        edit.error = str(e)
                        ok = False
                        continue
                    edit.error = None
                    if files:
                        out[name] = files if kind == FieldType.FILES else files[0]
                case _:
                    out[name] = edit.text
        return out if ok else None

    def box(self, w: int, h: int) -> list[Line]:
        form = self.form
        destructive = bool(form.get("destructive"))
        iw = max(0, box_width(w) - 4)
        body: list[Line] = [[(clean(form.get("title", "")), Style.BAD if destructive else Style.STRONG)], []]
        body += [[(part, style_of(cell))] for cell in form.get("text") or [] for part in wrap(text_of(cell), iw)]
        body += [[]] if form.get("text") else []
        lw = min(max((width(clean(f.get("label", ""))) for f in self.fields), default=0), iw // 2)
        vw = max(1, iw - 2 - lw - GAP)
        # A choice with the focus lists its options in the lines that the rest of the form leaves in the box.
        fields = [self.field_lines(n, n == self.focus, vw) for n in range(len(self.fields))]
        if self.fields and self.fields[self.focus].get("type") == FieldType.CHOICE:
            left = (h - 2) - len(body) - sum(len(lines) for lines in fields) - 2
            fields[self.focus] = self.field_lines(self.focus, True, vw, left)
        starts = []
        for n, field in enumerate(self.fields):
            starts.append(len(body))
            head = [(">" if n == self.focus else " ", Style.ACCENT),
                    (" " + pad(clean(field.get("label", "")), lw) + "  ", Style.NORMAL)]
            first, *rest = fields[n]
            body.append(head + first)
            body += [[(" " * (lw + 2 + GAP), Style.NORMAL), *spans] for spans in rest]
        body += [[]] if self.fields else []
        end = "Enter submits, Esc cancels." if self.fields else "Enter confirms, Esc cancels."
        body.append([(f" {clean(form.get("submit_label", "OK"))} ", Style.BAD if destructive else Style.CURSOR),
                     ("  " + end, Style.MUTED)])
        # The focus is the field's lines, which for the last field take in the submit line under it.
        ends = [*starts[1:], len(body)]
        focus = range(starts[self.focus], ends[self.focus]) if self.fields else range(len(body) - 1, len(body))
        return frame(body, focus, w, h, Style.BAD if destructive else Style.NORMAL)

    def field_lines(self, n: int, on: bool, vw: int, room: int | None = None) -> list[Line]:
        """The lines of a field beside its label. A choice with the focus lists the options that what was
        typed narrows to: as many around the one picked as fit `room` lines, and at least FEW of them, which
        a form too tall for the terminal scrolls to. Without a `room` it lists none, which is how the rest of
        a form is measured."""
        field, edit = self.fields[n], self.edits[n]
        kind = field.get("type")
        hint = [("  " + HINTS[kind], Style.MUTED)] if kind in HINTS else []
        match kind:
            case FieldType.TOGGLE:
                lines = [[("yes" if edit.on else "no", Style.CURSOR if on else Style.NORMAL),
                          ("  space changes", Style.MUTED)]]
            case FieldType.CHOICE:
                options = self.options_of(field)
                picked = options[edit.pick] if options else {"label": field.get("value", "")}
                lines = self.option_lines(picked, Style.NORMAL, vw)
                if on:
                    typed = self.caret_spans(edit, vw)
                    used = sum(width(text) for text, _ in typed)
                    says = next((hint for hint in CHOICE_HINTS if used + width(hint) <= vw), CHOICE_HINTS[-1])
                    lines = [[*typed, (says, Style.MUTED)]]
                    shown = self.matching(n)

                    @functools.cache
                    def option(k: int) -> list[Line]:
                        """The lines of the k-th option shown: only those listed are drawn."""
                        style = Style.CURSOR if shown[k] == edit.pick else Style.NORMAL
                        return self.option_lines(options[shown[k]], style, vw)

                    if shown and room is not None:
                        at = shown.index(edit.pick) if edit.pick in shown else 0
                        start = max(0, min(at - FEW // 2, len(shown) - FEW))
                        few = sum(len(option(k)) for k in range(start, min(start + FEW, len(shown))))
                        for k in around(lambda k: len(option(k)), len(shown), at, max(room, few)):
                            lines += option(k)
                    if not shown:
                        lines.append([("No option matches.", Style.MUTED)])
            case _ if on:
                lines = [self.caret_spans(edit, vw) + hint]
            case _:
                lines = [[(clean(edit.text), Style.NORMAL), *hint]]
        if kind in WAYS:
            lines += [[(part, Style.MUTED)] for part in wrap(WAYS[kind], vw)]
        if edit.matches:
            lines.append([("  ".join(edit.matches), Style.MUTED)])
        if error := edit.error or field.get("error"):
            lines += [[(part, Style.BAD)] for part in wrap(clean(error), vw)]
        return lines

    @staticmethod
    def option_lines(option: Option, style: Style, vw: int) -> list[Line]:
        """An option's label with its hint beside it. What does not fit the line goes on under the label,
        indented."""
        first, *more = wrap(option.get("label", ""), vw - GAP, vw)
        lines = [[(first, style)], *([(" " * GAP, Style.NORMAL), (part, style)] for part in more)]
        if option.get("hint"):
            used = sum(width(text) for text, _ in lines[-1])
            beside, *under = wrap(option["hint"], vw - GAP, vw - GAP - used)
            lines[-1] += [(" " * GAP + beside, Style.MUTED)] if beside else []
            lines += [[(" " * GAP + part, Style.MUTED)] for part in under]
        return lines

    @staticmethod
    def caret_spans(edit: Edit, vw: int) -> Line:
        """The text with the caret shown, scrolled so the caret stays in view."""
        text, at = clean(edit.text), edit.caret
        start = 0
        while width(text[start:at]) + 1 > vw and start < at:
            start += 1
        return [(text[start:at], Style.NORMAL), (text[at:at + 1] or " ", Style.CURSOR),
                (text[at + 1:], Style.NORMAL)]
