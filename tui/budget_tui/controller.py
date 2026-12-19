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

"""Navigation state of 07 §3 and the three merges of 05 §8. Pure: every request goes through `call`."""

import copy
from collections.abc import Callable
from dataclasses import dataclass
from typing import Self, TypeIs

from budget_tui.protocol import (Action, BlockType, Call, ClientContext, Download, Form, Json, Level, ListBlock,
                                 Message, Nav, Params, Row, RowKind, Rpc, Scope, Screen, Select, Size, UiResult,
                                 has_more, is_list, loaded, unfinished)
from budget_tui.rpc import RpcError, TransportError

PROTOCOL = 1
# A terminal is 140 columns or more (07 §3): the core is asked for as much as it has to show.
CLIENT = ClientContext(protocol=PROTOCOL, kind="tui", size=Size.WIDE)


def error(text: str) -> Message:
    return Message(level=Level.ERROR, text=text)


def cursor_rows(screen: Screen, select: Select | None = None) -> list[Row]:
    """Rows the cursor can rest on: data rows with an id in lists that allow selection, or only in those that
    allow the one given."""
    return [row for block in screen.get("blocks", [])
            if block.get("type") == BlockType.LIST
            and (allowed := block.get("select", Select.NONE)) != Select.NONE and select in (None, allowed)
            for row in block.get("rows", [])
            if row.get("kind", RowKind.DATA) == RowKind.DATA and "id" in row]


def first_cursor(screen: Screen) -> str | None:
    rows = cursor_rows(screen)
    return rows[0]["id"] if rows else None


def take_rows(block: ListBlock, result: UiResult) -> bool:
    """Puts the rows that the list's `more` call answered after its last row that is no total, and the answer's
    `more` in place of the list's (05 §12). An answer without rows ends the list, so that no call is made twice
    for nothing. False, with the list as it was, when the result is no such answer."""
    match result:
        case {"rows": {"rows": list() as rows} as answer}:
            mine = block.setdefault("rows", [])
            tail = len(mine)
            while tail and mine[tail - 1].get("kind") == RowKind.TOTAL:
                tail -= 1
            mine[tail:tail] = rows
            if rows and isinstance(answer.get("more"), dict):
                block["more"] = answer["more"]
            else:
                block.pop("more", None)
            return True
    return False


def request(call: Call, **merges: Json) -> Params:
    """The params a call the core wrote is sent with: its own, the merges of 05 §8, and the client."""
    params = copy.deepcopy(call.get("params") or {})
    params.update(copy.deepcopy(merges))
    params["client"] = CLIENT.copy()
    return params


def reloadable(screen: object) -> TypeIs[Screen]:
    """Whether this is a screen the stack can hold: one that says how to load it again."""
    match screen:
        case {"source": dict()}:
            return True
    return False


@dataclass(slots=True, eq=False)
class Entry:
    """One level of the stack. The screen is kept for when it is gone back to: what the reload then goes by,
    and what is shown if that call fails."""

    screen: Screen
    cursor: str | None
    scroll: int = 0

    @classmethod
    def opened(cls, screen: Screen) -> Self:
        return cls(screen, first_cursor(screen))

    @property
    def source(self) -> Call:
        return self.screen["source"]


class Controller:
    on_download: Callable[[Download], None] | None
    stack: list[Entry]
    form: Form | None
    message: Message | None
    marked: set[str]
    _call: Rpc
    _unfetched: Message | None  # what the last `more` that failed said, while it is the message

    def __init__(self, call: Rpc, on_download: Callable[[Download], None] | None = None) -> None:
        self._call = call
        self.on_download = on_download
        self.stack = []
        self.form = None
        self.message = None
        self.marked = set()
        self._unfetched = None

    @property
    def top(self) -> Entry | None:
        return self.stack[-1] if self.stack else None

    @property
    def screen(self) -> Screen | None:
        return self.stack[-1].screen if self.stack else None

    def cursor_row(self) -> Row | None:
        if self.top is None:
            return None
        return next((r for r in cursor_rows(self.top.screen) if r["id"] == self.top.cursor), None)

    def move_cursor(self, row_id: str) -> None:
        if self.top is not None and any(r["id"] == row_id for r in cursor_rows(self.top.screen)):
            self.top.cursor = row_id

    def set_scroll(self, offset: int) -> None:
        if self.top is not None:
            self.top.scroll = max(0, offset)

    def toggle_mark(self, row_id: str) -> None:
        if self.top is not None and any(r["id"] == row_id for r in cursor_rows(self.top.screen, Select.MULTI)):
            self.marked ^= {row_id}

    def open_home(self) -> None:
        result = self._send({"method": "ui.home", "params": {}})
        if result is not None:
            self.stack = []
            self.apply(result)

    def apply(self, result: UiResult) -> None:
        if not isinstance(result, dict):
            self.message = error("The core sent something that is not a result.")
            return
        nav = result.get("nav", Nav.NONE)
        screen = result.get("screen")
        if nav in (Nav.PUSH, Nav.REPLACE) and not reloadable(screen):
            self.message = error(f"The core sent {nav} without a screen.")
            return
        self.message = result.get("message")
        self.form = result.get("form")
        if nav != Nav.NONE:
            self.marked = set()
        match nav:
            case Nav.REPLACE if self.stack:
                self.stack[-1] = Entry.opened(screen)
            case Nav.PUSH | Nav.REPLACE:
                self.stack.append(Entry.opened(screen))
            case Nav.POP | Nav.RELOAD if self.stack:
                if nav == Nav.POP and len(self.stack) > 1:
                    self.stack.pop()
                self._refresh()
        if (download := result.get("download")) is not None and self.on_download is not None:
            self.on_download(download)

    def run_action(self, action: Action) -> bool:
        """Sends the action's call with its merges. Returns False when the action does not apply."""
        merges: Params = {}
        match action.get("scope", Scope.SCREEN):
            case Scope.ROW:
                row = self.cursor_row()
                if row is None or "ref" not in row:
                    return False
                merges["ref"] = row["ref"]
            case Scope.SELECTION:
                rows = [r for r in cursor_rows(self.stack[-1].screen) if r["id"] in self.marked] if self.stack else []
                if not rows and (row := self.cursor_row()) is not None:
                    rows = [row]
                refs = [r["ref"] for r in rows if "ref" in r]
                if not refs:
                    return False
                merges["refs"] = refs
        result = self._send(action["call"], **merges)
        if result is not None:
            self.apply(result)
        return True

    def submit_form(self, values: Params) -> None:
        if self.form is None:
            return
        result = self._send(self.form["submit"], values=values)
        if result is not None:
            self.apply(result)

    def poll(self) -> bool:
        """Makes the `refresh` call of the screen on top (05 §5) and applies what it answers as any other
        result, but that an answer which changes nothing leaves the message that is shown. False when the call
        failed, which the message then says."""
        said = self.message
        result = self._send(self.stack[-1].screen["refresh"]["call"])
        if result is None:
            return False
        self.apply(result)
        match result:
            case {"message": _} | {"form": _}:
                pass
            case {"nav": Nav.NONE} | {}:
                self.message = said
        return True

    def cancel_form(self) -> None:
        self.form = None

    def back(self) -> bool:
        """Closes the form, without a call. Otherwise pops, and fetches the screen it returns to again as a
        reload does, so that it shows what was changed from the screen above it; when that call fails the
        screen stays as it was. Returns False at the first screen: the client quits."""
        if self.form is not None:
            self.form = None
            return True
        if len(self.stack) <= 1:
            return False
        self.stack.pop()
        self.marked = set()
        self.message = None
        self._refresh()
        return True

    def reload(self) -> None:
        if self.stack:
            self.message = None
            self._refresh()

    def more(self, block: ListBlock) -> bool:
        """Fetches the next page of a list of the top screen (05 §12). False when nothing came: the list is
        whole, or the call failed, which the message then says and which leaves the list as it is."""
        if not has_more(block):
            return False
        result = self._send(block["more"])
        if result is not None and not take_rows(block, result):
            self.message = error("The core sent no rows for the rest of a list.")
            result = None
        if result is None:
            self._unfetched = self.message
        elif self._unfetched is not None:
            if self.message is self._unfetched:
                self.message = None
            self._unfetched = None
        return result is not None

    def load_rest(self) -> None:
        """Fetches what is left of the list the cursor is in, and without a cursor of every list (07 §3)."""
        top = self.top
        if top is None:
            return
        for block in unfinished(top.screen):
            if top.cursor is None or any(row["id"] == top.cursor for row in cursor_rows({"blocks": [block]})):
                while self.more(block):
                    pass

    def _send(self, call: Call, **merges: Json) -> UiResult | None:
        try:
            return self._call(call["method"], request(call, **merges))
        except (RpcError, TransportError) as e:
            self.message = error(str(e))
            return None

    def _catch_up(self, was: Screen, now: Screen, cursor: str | None) -> None:
        """After a reload (07 §3): fetches pages of each list until the row the cursor was on is back, or as many
        rows are here as were before."""
        lists = [[block for block in screen.get("blocks", []) if is_list(block)] for screen in (was, now)]
        for before, block in zip(*lists):
            while (loaded(block) < loaded(before) and all(row.get("id") != cursor for row in block.get("rows", []))
                   and self.more(block)):
                pass

    def _refresh(self) -> None:
        """Calls the top's source again and swaps the screen in, keeping the cursor where it can."""
        top = self.stack[-1]
        result = self._send(top.source)
        if result is None:
            return
        screen = result.get("screen") if isinstance(result, dict) else None
        if not reloadable(screen):
            self.message = error("The core sent no screen on reload.")
            return
        self._catch_up(top.screen, screen, top.cursor)
        old = [r["id"] for r in cursor_rows(top.screen)]
        new = [r["id"] for r in cursor_rows(screen)]
        if top.cursor not in new:
            index = old.index(top.cursor) if top.cursor in old else 0
            top.cursor = new[min(index, len(new) - 1)] if new else None
        top.screen = screen
        self.marked &= set(new)
        if self.message is None:
            self.message = result.get("message")
