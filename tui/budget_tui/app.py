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

"""The interactive client of 07 §3: draw, read a key, act, until the user quits from the first screen."""

import base64
import itertools
import os
from collections.abc import Callable
from pathlib import Path

from budget_tui import views
from budget_tui.controller import Controller, cursor_rows, error
from budget_tui.protocol import Download, Level, ListBlock, Message, Rpc, Screen, UiResult, has_more
from budget_tui.rpc import StrPath
from budget_tui.term import COLUMNS, Key, Keystroke, Term
from budget_tui.views import Closing, FormState, Help

FAR = 10 ** 9
# The keys that move in a list (07 §3). A laptop has no PageUp, PageDown, Home or End, and no key here needs Ctrl.
STEPS = frozendict({Key.UP: -1, "k": -1, Key.DOWN: 1, "j": 1, Key.HOME: -FAR, "g": -FAR, Key.END: FAR, "G": FAR})
PAGES = frozendict({Key.PAGE_UP: -1, Key.SHIFT_UP: -1, "K": -1, Key.PAGE_DOWN: 1, Key.SHIFT_DOWN: 1, "J": 1})


class App:
    term: Term
    folder: StrPath | None
    c: Controller
    form: FormState | None
    help: Help | None
    waited: Screen | None  # the screen whose refresh is waited for, which is the one on top
    due: float | None  # when its call is due by the terminal's clock; None once the call has failed
    told: bool  # that the terminal is narrower than the client is made for

    def __init__(self, call: Rpc, term: Term, folder: StrPath | None = None) -> None:
        self.term = term
        self.folder = folder
        self.c = Controller(call, on_download=self.save)
        self.form = None
        self.help = None
        self.waited = None
        self.due = None
        self.told = False

    def run(self, first: UiResult | None = None) -> None:
        """Runs until the user quits. `first` is an answer the command already has, applied over the dashboard."""
        try:
            self.guard(self.c.open_home)
            if first is not None:
                self.guard(self.c.apply, first)
            while True:
                self.narrow()
                self.guard(self.fill)
                self.guard(self.draw)
                key = self.term.read_key(self.guard(self.wait))
                if key is None or self.guard(self.act, key) is False:
                    break
        except KeyboardInterrupt:
            pass
        finally:
            self.term.close()

    def guard[**P, R](self, step: Callable[P, R], *args: P.args, **kwargs: P.kwargs) -> R | None:
        """Runs one step; a failure becomes the error message instead of ending the client."""
        try:
            return step(*args, **kwargs)
        except Exception as e:  # noqa: the user sees it on the status line and can go on
            self.c.message = error(f"The client failed: {type(e).__name__}: {e}")
            return None

    def narrow(self) -> None:
        """Says once that the terminal is narrower than the client is made for (07 §3), when nothing else is being
        said. Nothing else is done about it: what is drawn is cut at the edge."""
        columns = self.term.size()[1]
        if columns < COLUMNS and not self.told and self.c.message is None:
            self.told = True
            self.c.message = Message(level=Level.WARN, text=f"budget is made for a terminal of {COLUMNS} columns or "
                                                            f"more; this one has {columns}.")

    def fill(self) -> None:
        """Fetches the rows that the cursor or the window has come close to (07 §3). A call that fails is made
        again after the next key, unless a form or the help is open."""
        top = self.c.top
        if top is None or self.c.form is not None or self.help is not None:
            return
        rows, columns = self.term.size()
        while ((block := views.wanting(top.screen, columns, rows, top.cursor, top.scroll, self.c.message))
               and self.c.more(block)):
            pass

    def wait(self) -> float | None:
        """How long to wait for a key: until the refresh of the screen on top is due (05 §5), and without end
        when it has none. The time runs from when the screen is first on top with no form and no help open,
        and anew when one closes, so nothing is called while the user types into a form."""
        top = self.c.top
        match top.screen.get("refresh") if top is not None and self.c.form is None and self.help is None else None:
            case {"after": int() | float() as after, "call": {"method": str()}}:
                if self.waited is not top.screen:
                    self.waited, self.due = top.screen, self.term.now() + after
                return None if self.due is None else max(0.0, self.due - self.term.now())
        self.waited = None
        return None

    def refresh(self) -> None:
        """Makes the refresh call when it is due. What it answers is waited for anew: the same screen after
        an answer that leaves it, the screen that came after any other. A call that failed is not made again
        for the screen as it is; the message says what failed, and loading the screen starts it again."""
        top = self.c.top
        if top is None or self.waited is not top.screen or self.due is None or self.term.now() < self.due:
            return
        if self.c.poll():
            self.waited = None
        else:
            self.due = None

    def draw(self) -> None:
        if self.c.form is None:
            self.form = None
        elif self.form is None or self.form.form is not self.c.form:
            self.form = FormState(self.c.form, self.form)
        rows, columns = self.term.size()
        top = self.c.top
        lines, scroll = views.render(self.c.screen, columns, rows, top.cursor if top else None, self.c.marked,
                                     top.scroll if top else 0, self.c.message, self.form, self.help)
        if top is not None:
            top.scroll = scroll
        self.term.draw(lines)

    def act(self, key: Keystroke) -> bool:
        """Applies one key. Returns False to quit."""
        top = self.c.top
        match key:
            case Key.RESIZE:
                pass  # drawn again at the size it has now
            case Key.IDLE:
                self.refresh()
            case _ if self.help is not None and key in STEPS:
                self.help.move(rows=STEPS[key])
            case _ if self.help is not None and key in PAGES:
                self.help.move(pages=PAGES[key])
            case _ if self.help is not None:
                self.help = None
            case _ if self.form is not None:
                self.form_key(self.form, key)
            case "q" | Key.ESC:
                return self.c.back()
            case "?":
                self.help = Help()
            case "r" if top is None:
                self.c.open_home()
            case "r":
                self.c.reload()
            case _ if top is None:
                pass
            case _ if key in STEPS or key in PAGES:
                self.move(key)
            case " ":
                if top.cursor is not None:
                    self.c.toggle_mark(top.cursor)
            case Key.TAB:
                self.next_list()
            case _:
                actions = views.dicts(top.screen.get("actions", []))
                if (action := next((a for a in actions if a.get("key") == key), None)) is not None:
                    self.c.run_action(action)
        return True

    def form_key(self, form: FormState, key: Keystroke) -> None:
        match form.handle(key):
            case Closing.CANCEL:
                self.c.cancel_form()
            case Closing.SUBMIT:
                if (values := form.values()) is not None:
                    self.c.submit_form(values)

    def lists(self) -> list[tuple[ListBlock, list[str]]]:
        """Each selectable list on the screen, in order, with the ids of its cursor rows."""
        return [(block, [row["id"] for row in rows]) for block in self.c.screen.get("blocks", [])
                if (rows := cursor_rows({"blocks": [block]}))]

    def move(self, key: Keystroke) -> None:
        """Moves the cursor in its list. A row or a page from the edge of the list goes on into the list that
        way, to its nearest row, so the cursor walks the whole screen; a list with rows still to fetch is not
        left downwards. A key that has nowhere to move the cursor to scrolls the screen instead, which is how
        whatever lies beyond the rows comes into view. A whole page scrolls the screen as well. The keys that
        go to the first and the last row stay in the list (07 §3)."""
        top = self.c.top
        rows, columns = self.term.size()
        if STEPS.get(key) == FAR:
            self.c.load_rest()
        if key in PAGES:
            step = PAGES[key] * views.page(top.screen, columns, rows, top.cursor, self.c.message)
        else:
            step = STEPS[key]
        lists = self.lists()
        mine = next((n for n, (_, ids) in enumerate(lists) if top.cursor in ids), None)
        block, ids = lists[mine] if mine is not None else (None, [])
        at = ids.index(top.cursor) if ids else 0
        to = max(0, min(len(ids) - 1, at + step))
        if mine is not None and to == at and abs(step) != FAR:
            beyond = mine + (1 if step > 0 else -1)
            if 0 <= beyond < len(lists) and not (step > 0 and has_more(block)):
                self.c.move_cursor(lists[beyond][1][0 if step > 0 else -1])
                return
        if to == at or (key in PAGES and to == at + step):
            top.scroll = max(0, top.scroll + step)
        if to != at:
            self.c.move_cursor(ids[to])

    def next_list(self) -> None:
        lists = [ids for _, ids in self.lists()]
        at = next((n for n, ids in enumerate(lists) if self.c.top.cursor in ids), -1)
        if lists:
            self.c.move_cursor(lists[(at + 1) % len(lists)][0])

    def save(self, download: Download) -> None:
        """Writes a download into the folder under its own name, adding a number rather than overwriting.

        The file is the owner's alone, since an export holds rules and notes; it is always a new file, so one
        that was there keeps the mode it had."""
        match self.c.message:
            case {"text": said} if said:
                before = said + " "
            case _:
                before = ""
        try:
            # The name comes from the core: only its last part is used, as text, never as a path.
            name = os.path.basename(str(download.get("name") or "")).strip()
            name = "download" if name in ("", ".", "..") else name
            data = base64.b64decode(download.get("data_b64") or "", validate=True)
            stem, ext = os.path.splitext(name)
            folder = Path(self.folder or Path.cwd()).absolute()
            for n in itertools.count():
                path = folder / (name if n == 0 else f"{stem} ({n}){ext}")
                try:
                    with open(path, "xb", opener=lambda name, flags: os.open(name, flags, 0o600)) as f:
                        f.write(data)
                    break
                except FileExistsError:
                    continue
            self.c.message = Message(level=Level.INFO, text=f"{before}Saved to {path}")
        except (OSError, ValueError, AttributeError) as e:
            self.c.message = error(f"{before}The download was not saved: {e}")
