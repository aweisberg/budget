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

"""Pure text fitting: display width, truncation, padding, list fields for a width, meters, wrapping."""

import re
import unicodedata
from collections.abc import Callable, Sequence

from budget_tui.protocol import Align, Cell, Column, Role, Row, RowKind, Sorted

ELLIPSIS = "…"
STROKE = "\u0336"  # the combining long stroke overlay
GAP = 2
TITLE_MIN = 20  # the title's share while the other fields join it
TITLE_ENOUGH = 40  # a cut title has this much before it shares the line with a meta field
FIELD_MAX = 30
ARROWS = {Sorted.ASCENDING: "▲", Sorted.DESCENDING: "▼"}
WORDS = re.compile(r"(\s*)(\S+)")  # each word of a text with the spaces before it


def clean(text: object) -> str:
    """Text as one line: control characters become spaces."""
    return "".join(" " if unicodedata.category(c) == "Cc" else c for c in str(text))


def char_width(c: str) -> int:
    if unicodedata.combining(c) or unicodedata.category(c) in ("Mn", "Me", "Cf"):
        return 0
    return 2 if unicodedata.east_asian_width(c) in ("W", "F") else 1


def struck(text: str) -> str:
    """The text struck through: a combining long stroke after each of its characters that is drawn and is no
    space. A stroke has no width, so the text is as wide as it was, and wherever it is cut the stroke stays
    with its character."""
    return "".join(c + STROKE if char_width(c) and not c.isspace() else c for c in text)


def width(text: str) -> int:
    return sum(char_width(c) for c in text)


def take(text: str, w: int) -> str:
    """The longest prefix no wider than w, keeping combining marks with their base."""
    used = 0
    for n, c in enumerate(text):
        used += char_width(c)
        if used > w:
            return text[:n]
    return text


def truncate(text: str, w: int) -> str:
    if width(text) <= w:
        return text
    return take(text, w - 1) + ELLIPSIS if w > 0 else ""


def take_end(text: str, w: int) -> str:
    """The longest suffix no wider than w that does not start with a combining mark cut from its base."""
    used, start = 0, len(text)
    for n in reversed(range(len(text))):
        used += char_width(text[n])
        if used > w:
            return text[start:]
        if char_width(text[n]):
            start = n
    return text


def truncate_middle(text: str, w: int) -> str:
    """Text cut in the middle to fit w columns, so that its start and its end both show."""
    if width(text) <= w:
        return text
    if w <= 0:
        return ""
    end = (w - 1) // 2
    return take(text, w - 1 - end).rstrip() + ELLIPSIS + take_end(text, end).lstrip()


def pad(text: str, w: int, align: Align = Align.LEFT) -> str:
    text = truncate(text, w)
    space = " " * max(0, w - width(text))
    return space + text if align == Align.RIGHT else text + space


def heading(row: Row, fields: Sequence[Column], cell_text: Callable[[Cell], str]) -> bool:
    """Whether a group row is a bare heading, which spans the line, rather than a row of cells under the
    columns: it lacks a cell for each field, or no more than one of its cells has text."""
    cells = row.get("cells", [])
    return (row.get("kind") == RowKind.GROUP
            and (len(cells) != len(fields) or sum(bool(cell_text(c)) for c in cells) <= 1))


def header(field: Column, w: int | None = None) -> str:
    """A column's title as its header says it, for w columns or whole. The column the list is sorted by has an
    arrow for the way its values run, after the title and before one that is right-aligned, so that the title
    stays over what the column holds. The arrow is within the width: it is the title that is cut."""
    title, way = field.get("title", ""), field.get("sorted")
    arrow = ARROWS.get(way) if isinstance(way, str) else None
    if arrow is None:
        return title
    if w is not None:
        title = truncate(title, max(0, w - width(arrow) - 1))
    return f"{arrow} {title}" if field.get("align") == Align.RIGHT else f"{title} {arrow}"


def natural_widths(fields: Sequence[Column], rows: Sequence[Row], cell_text: Callable[[Cell], str]) -> list[int]:
    """Each field's widest cell or header, ignoring the group rows that are headings (they span the line)."""
    out = [width(header(f)) for f in fields]
    for row in rows:
        if heading(row, fields, cell_text):
            continue
        for i, cell in enumerate(row.get("cells", [])[:len(fields)]):
            out[i] = max(out[i], width(cell_text(cell)))
    return out


def fit_columns(fields: Sequence[Column], natural: Sequence[int], total: int) -> list[tuple[int, int]]:
    """Fields shown as columns at this width: [(field index, column width)] in field order.

    Fields join in priority order while they fit beside a title of TITLE_MIN columns, each at its natural
    width or at FIELD_MAX if that is less. The title then comes before the extras: while it is cut and
    narrower than TITLE_ENOUGH, the shown meta field of lowest priority is dropped. A field of any other role
    is never dropped for the title. Spare width then goes to the title up to its natural width, then to each
    shown field in priority order up to its natural width, and what is left to the title."""
    order = sorted(range(len(fields)), key=lambda i: (fields[i].get("priority", 99), i))
    if not order:
        return []
    title = next((i for i in order if fields[i].get("role") == Role.TITLE), order[0])
    widths = {title: min(natural[title], TITLE_MIN)}
    used = widths[title]
    for i in order:
        if i == title:
            continue
        w = min(natural[i], FIELD_MAX)
        if used + GAP + w > total:
            break
        widths[i] = w
        used += GAP + w
    spare = total - used
    extras = [i for i in order if i in widths and i != title and fields[i].get("role", Role.META) == Role.META]
    while extras and widths[title] + spare < min(natural[title], TITLE_ENOUGH):
        spare += GAP + widths.pop(extras.pop())
    for i in [title, *(i for i in order if i in widths and i != title)]:
        grow = min(spare, natural[i] - widths[i])
        widths[i] += grow
        spare -= grow
    widths[title] += spare
    return sorted(widths.items())


def meter(fraction: object, w: int) -> str:
    """A bar w wide; above 1.0 it is full and ends in '!'."""
    if w <= 0:
        return ""
    try:
        f = float(fraction)
    except TypeError, ValueError:
        f = 0.0
    if f > 1:
        return "█" * (w - 1) + "!"
    filled = round(f * w) if f > 0 else 0
    return "█" * filled + "░" * (w - filled)


def wrap(text: object, w: int, first: int | None = None) -> list[str]:
    """Lines no wider than w, broken at spaces; a word wider than w is cut. The spaces inside a line are the
    text's own: only those where a line is broken and those around the whole text are dropped. Always at least
    one line. When the first line has a width of its own, it is empty if not even the first word fits it."""
    text = clean(text)
    if w < 2:
        return [truncate(text, w)]
    lines: list[str] = []
    cur = ""

    def room() -> int:
        return w if lines or first is None else first

    for gap, word in WORDS.findall(text):
        while width(word) > w:
            head = take(word, room() - width(cur + gap)) if cur else take(word, room())
            if not head:
                lines.append(cur)
                cur = ""
                continue
            lines.append(cur + gap + head if cur else head)
            cur, word = "", word[len(head):]
        joined = cur + gap + word if cur else word
        if width(joined) <= room():
            cur = joined
        else:
            lines.append(cur)
            cur = word
    lines.append(cur)
    return lines
