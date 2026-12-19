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

"""The shapes of 05 as the client reads them, the closed sets of words they use, and what a list says of its
paging.

These are hints, not checks: what the core sends is plain JSON, every key is optional here, and the code that
reads a shape still copes with one that is malformed. The enums are strings, so they compare equal to the words
on the wire and serialise as them."""

from collections.abc import Callable
from enum import StrEnum
from typing import Any, TypedDict, TypeIs

type Json = None | bool | int | float | str | list[Json] | dict[str, Json]
type Params = dict[str, Json]
# The one function of rpc: call(method, params) gives the result, or raises RpcError or TransportError.
type Rpc = Callable[[str, Params], Any]


class Nav(StrEnum):
    NONE = "none"
    PUSH = "push"
    REPLACE = "replace"
    POP = "pop"
    RELOAD = "reload"


class Size(StrEnum):
    COMPACT = "compact"
    REGULAR = "regular"
    WIDE = "wide"


class BlockType(StrEnum):
    """The blocks the client draws."""
    LIST = "list"
    DETAIL = "detail"
    STATS = "stats"
    TEXT = "text"


class Select(StrEnum):
    NONE = "none"
    ROW = "row"
    MULTI = "multi"


class RowKind(StrEnum):
    DATA = "data"
    GROUP = "group"
    TOTAL = "total"


class Role(StrEnum):
    TITLE = "title"
    VALUE = "value"
    SUBTITLE = "subtitle"
    STATUS = "status"
    META = "meta"


class Align(StrEnum):
    LEFT = "left"
    RIGHT = "right"


class Sorted(StrEnum):
    ASCENDING = "ascending"
    DESCENDING = "descending"


class Scope(StrEnum):
    SCREEN = "screen"
    ROW = "row"
    SELECTION = "selection"


class FieldType(StrEnum):
    TEXT = "text"
    MONEY = "money"
    MONTH = "month"
    DATE = "date"
    CHOICE = "choice"
    TOGGLE = "toggle"
    FILE = "file"
    FILES = "files"


class Level(StrEnum):
    INFO = "info"
    WARN = "warn"
    ERROR = "error"


class Style(StrEnum):
    """The seven semantic styles of the protocol, the four kinds of transaction and struck through, then two
    the client uses for its own marks."""
    NORMAL = "normal"
    MUTED = "muted"
    STRONG = "strong"
    ACCENT = "accent"
    GOOD = "good"
    WARN = "warn"
    BAD = "bad"
    PAYMENT = "payment"
    TRANSFER = "transfer"
    MONEY_IN = "money_in"
    EXCLUDED = "excluded"
    STRUCK = "struck"
    CURSOR = "cursor"
    HEADER = "header"


class Call(TypedDict, total=False):
    method: str
    params: Params


class StyledCell(TypedDict, total=False):
    text: str
    style: Style
    meter: float


type Cell = str | StyledCell


class ColumnSort(TypedDict, total=False):
    hint: str
    call: Call


class Column(TypedDict, total=False):
    """One of a list's `fields`."""
    name: str
    title: str
    role: Role
    priority: int
    align: Align
    elastic: bool  # free text a client may cut (05 §5.2); this client fits every column itself and ignores it
    sort: ColumnSort  # for a client with a header to click; here the screen's own action sorts
    sorted: Sorted  # on the one field the list is sorted by: the way its values run down the list


class Row(TypedDict, total=False):
    id: str
    kind: RowKind
    cells: list[Cell]
    ref: Params


class Item(TypedDict, total=False):
    label: str
    hint: str  # what a stats tile's figure counts (05 §5.2), for a client with a pointer; this one draws none
    value: Cell
    note: str


class Group(TypedDict, total=False):
    title: str
    items: list[Item]


class ListBlock(TypedDict, total=False):
    """`more` answers the rows after these; a list without it is whole (05 §12)."""
    type: BlockType
    fields: list[Column]
    rows: list[Row]
    select: Select
    empty_text: str
    more: Call


class DetailBlock(TypedDict, total=False):
    type: BlockType
    groups: list[Group]


class StatsBlock(TypedDict, total=False):
    type: BlockType
    items: list[Item]


class TextBlock(TypedDict, total=False):
    type: BlockType
    lines: list[Cell]


class OtherBlock(TypedDict, total=False):
    """A block of a type this client does not draw."""
    type: str


type Block = ListBlock | DetailBlock | StatsBlock | TextBlock | OtherBlock


class Action(TypedDict, total=False):
    id: str
    label: str
    hint: str
    role: str
    key: str
    scope: Scope
    call: Call


class Refresh(TypedDict):
    after: int
    call: Call


class Screen(TypedDict, total=False):
    source: Call
    title: str
    subtitle: str
    blocks: list[Block]
    actions: list[Action]
    status: str
    refresh: Refresh


class Option(TypedDict, total=False):
    value: Json
    label: str
    hint: str


class FormField(TypedDict, total=False):
    name: str
    label: str
    type: FieldType
    value: Json
    required: bool
    options: list[Option]
    error: str


class Form(TypedDict, total=False):
    title: str
    text: list[Cell]
    fields: list[FormField]
    submit: Call
    submit_label: str
    destructive: bool


class Message(TypedDict, total=False):
    level: Level
    text: str


class Download(TypedDict, total=False):
    name: str
    media_type: str
    data_b64: str


class MoreRows(TypedDict, total=False):
    """What a list's `more` call answers: the rows after those the list has, and the call for the ones after."""
    rows: list[Row]
    more: Call


class UiResult(TypedDict, total=False):
    nav: Nav
    screen: Screen
    form: Form
    message: Message
    download: Download
    rows: MoreRows


class Hello(TypedDict, total=False):
    core_version: str
    protocol: list[int]
    server_time: str


class ClientContext(TypedDict, closed=True):
    """What the client says about itself in every call's `client`."""
    protocol: int
    kind: str
    size: Size


class FileValue(TypedDict, closed=True):
    """The value of a `file` field in a form's `values`; a `files` field sends a list of them."""
    name: str
    data_b64: str


def cell_text(cell: Cell | None) -> str:
    """What a cell says, whatever its style; nothing for one that is not there."""
    match cell:
        case dict():
            return str(cell.get("text", ""))
        case None:
            return ""
        case _:
            return str(cell)


def is_list(block: Block) -> TypeIs[ListBlock]:
    return isinstance(block, dict) and block.get("type") == BlockType.LIST


def has_more(block: Block) -> TypeIs[ListBlock]:
    """Whether this is a list with rows still to fetch (05 §12)."""
    return is_list(block) and isinstance(block.get("more"), dict)


def unfinished(screen: Screen) -> list[ListBlock]:
    return [block for block in screen.get("blocks", []) if has_more(block)]


def loaded(block: ListBlock) -> int:
    """How many rows of the list are here. Its total rows do not count: they are over all of it from the start."""
    return sum(1 for row in block.get("rows", []) if row.get("kind", RowKind.DATA) != RowKind.TOTAL)
