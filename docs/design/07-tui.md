# 07 Terminal client

A generic renderer of the protocol in [05-protocol.md](05-protocol.md). It knows nothing about budgets. Standard library only, Python 3.15 or newer.

Decided during the build (2026-12-07): the client requires **Python 3.15** and is written in current Python (the system Python 3.9 has no TLS 1.3, which the core requires, and the user wants modern language features). In a column list, spare width goes to the title up to its natural width, then to each shown field in priority order up to its natural width, and the rest to the title.

**140 columns (user, 2026-12-14):** "Assume 140 columns not 80 columns for the terminal UI. I am fine with that being the minimum requirement." The client is designed, tested and judged at 140 columns and wider, and has nothing of its own for a narrower terminal (WP-49); the core's three sizes stay for the web client (10).

## 1. Commands

| Command | Does |
| --- | --- |
| `budget` | Opens the terminal UI at `ui.home` |
| `budget import FILE...` | Uploads the files in one `import.upload` call (a folder means the files in it). In a terminal it opens the client on the report, where what Claude suggests for them arrives (03 §7.1); otherwise it prints the report as plain text |
| `budget --version` | Prints client version, protocol number and, if reachable, core version |

## 2. Structure

```
tui/budget_tui/
  rpc.py        JSON-RPC over HTTPS with the baked client certificate; one function: call(method, params)
  controller.py navigation stack, applies UiResult, the three merges
  layout.py     pure functions: choose fields by priority for a width, size columns, truncate, draw a meter
  views.py      turns a Screen or Form plus a cursor into lines of styled cells
  term.py       two backends with one interface: CursesTerm (real) and MemoryTerm (tests)
  protocol.py   the shapes of 05 as typed dictionaries, and its closed word sets as enums
  app.py        the loop: draw, read a key, act
  cli.py        argument handling for the commands
  __main__.py   refuses a Python older than 3.15, then hands over to cli.py
tui/tests/      unittest
```

Everything except `term.CursesTerm` and `rpc` is pure and tested without a terminal or a network.

## 3. Behaviour

- **State held**: a stack of `(source call, cursor row id, scroll offset)`, the current `Screen`, and marked rows for `multi` tables. Nothing else.
- **Fitting a list** (WP-15, WP-18C): fields join in priority order while they fit beside a title of 20 columns. While the title is cut and narrower than 40 columns, the lowest-priority `meta` field shown is dropped; a field of any other role is never dropped for the title. Spare width goes to the title up to its natural width, then to the shown fields in priority order, and the rest to the title. A row is one line.
- **Title line**: a subtitle that does not fit beside the title goes on its own line, cut in the middle if still too long, so its end (the filters) always shows.
- **Forms**: a form taller than the terminal scrolls to keep the focused field whole; a form answered with errors opens on the first field that has one.
- **Pinned lines** (user, gate G2, 2026-12-07): when a screen is taller than the terminal, the `total` rows of the list holding the cursor stay on the last lines above the footer and that list's column header stays on the first line, with the rows scrolling between them. Whatever follows the last cursor row can still be scrolled into view.
- **Paging** (05 §12):
  - **Interactive:** when the cursor or the window comes within one window height of the last loaded row, the client calls `more` and appends. `End` or `G` loads what is left, then goes to the last row. A reload loads pages until the row the cursor was on is back, or as many rows as were loaded before.
  - **Text mode** (a command that prints a screen) follows `more` to the end before printing.
  - The status line says how many rows are loaded when not all are (`200 of 1,214 loaded`), from the list itself.
- **Keys the client owns**: arrows and `j`/`k` move; Shift with Up or Down, `K` and `J`, and PageUp and PageDown move a page (WP-37: a laptop has no paging keys, and no key of the client needs Ctrl); `g` and `G`, and Home and End, go to the list's first and last row and, pressed again there, scroll the screen to its start or end; a row or a page from the edge of a list goes into the selectable list that way on the screen, to its first row downwards and its last row upwards, and a page inside a list stops at the list's edge (WP-45: the user could not reach the lists below the first without Tab); a list with rows still to fetch (05 §12) is not left downwards; only where no list lies that way does the key scroll the screen, so nothing before the first row or after the last is unreachable; `g`, `G`, Home and End stay in the cursor's list; `q` or Esc goes back, and quits from the first screen; going back fetches the screen it returns to again, as a reload does, so it shows what was changed from the screen above it (WP-35; if the call fails the screen stays as it was and the error is the message); `?` lists the keys that move, the screen's actions and the keys everywhere, and the keys that move scroll that help when it is taller than the terminal; `r` reloads; space marks a row in a `multi` table; Tab goes to the first row of the next list, and from the last list to the first. Every other key is looked up in the screen's actions, so no action has one of these keys, which a test over the golden files holds. A key sequence the client does not know (Alt or Ctrl with an arrow, Shift with an arrow where the terminal's description lacks it) is read whole and dropped; the xterm sequences of Shift-Up and Shift-Down are taken as those keys whatever the description says.
- **The help says what each action does** (WP-54): the action's `hint` (05 §5.4) beside its key and label, wrapped within its column; the box is as wide as its longest line needs.
- **The sorted column** (WP-55) has an arrow in its header, `▲` or `▼` for the way its values run, after the title and before a right-aligned one, within the column's width. The list is sorted from the screen's `Sort` action and its form; a tile's `hint` is not drawn.
- **Footer**: the action keys and labels the core sent, as many as fit, and the screen's `status` line.
- **Styles**: the seven semantic styles and the four kinds of transaction (`payment` cyan, `transfer` magenta, `money_in` blue, `excluded` yellow; 03 §5.5) map to curses attributes and colours in one table. A style the client does not know is drawn as normal. Without colour support they map to bold, dim and reverse. `struck` (WP-36) is dim with U+0336, the combining long stroke, after each drawn character that is no space, because curses has no attribute for strikethrough; a stroke has no width and stays with its character wherever text is cut, padded or wrapped, and no span starts with one (ncurses would put it on the cell before). Text mode prints a struck cell without strokes.
- **Forms**: drawn as a centred box. `text`, `money`, `month` and `date` are line editors with a format hint; `choice` is a list that narrows as you type; `toggle` is yes or no; `file` is a path field with completion that reads the file on submit. Enter submits, Esc cancels. Up, Down, Tab and Shift-Tab only move between fields; a choice changes with Left and Right, and says so beside it while it has the focus (WP-35: Down on a choice used to change it on the way past, and the user saved a budget as a twelfth of itself).
- **Fitting**: for a `list`, the client adds fields in priority order while they fit the terminal width, gives the `title` field the slack, and truncates with an ellipsis.
- **Width** (WP-49): the client says `size: "wide"` in every call. In a terminal narrower than 140 columns it runs and draws what it draws, cut at the right edge, and says once on the message line: "budget is made for a terminal of 140 columns or more; this one has N." That is an ordinary message of level `warn`: it waits until nothing else is the message and goes at the next key that makes a call or goes back. Nothing else is done for a narrow terminal.
- **Blocks**: `list`, `detail`, `stats` and `text` are drawn; any other type is a line saying that part of the screen cannot be shown.
- **Resize**: handled locally by fitting again; nothing is asked of the core.
- **Errors**: a JSON-RPC error or a `message` is shown on the status line, and one wider than the terminal wraps at spaces onto as many lines as it needs, which the body gives up (WP-35); it stays until a key makes a call or goes back; a connection failure shows what was tried (URL, certificate name) and how to check that the core is running.
- **Unknown block type or field**: ignored or replaced with a one-line notice, never a crash.

## 4. Install

`scripts/install-tui <client name>` copies `tui/budget_tui/`, the client certificate, key and CA from the PKI folder, and a `client.json` holding the core's URL into `~/.local/share/budget-tui/`, then writes a `budget` launcher into `~/.local/bin/`. Running it again upgrades in place. Installing on another Mac is the same script run there with the PKI folder available, or copying the install folder.

## 5. Tests

- `layout` and `views`: fed the golden screens and forms that a `wide` client is sent (a case on file as `compact`, `regular` and `wide` is drawn from `wide`; one with no size in its name as it is), rendered through `MemoryTerm` at 140 columns, compared with committed text snapshots. Under 140 columns two things are held: nothing fails at any size, and the one line is said once.
- `controller`: a fake `call` function scripted with `UiResult`s; checks stack behaviour for each `nav` value, the three merges, cursor retention on reload.
- `rpc`: against a throwaway HTTPS server in the test process using certificates the test asks the `pki` tool to generate; skipped with a clear notice if the tool has not been built.
- The end-to-end test (see [08-testing.md](08-testing.md)) drives the real client against a real core through `MemoryTerm` at 140 columns.
