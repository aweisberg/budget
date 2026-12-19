# WP-15A handoff

Branch `wp/15a-python-315`.

## Done
- **Finding Python.** `scripts/lib/python.sh`: `require_python` sets `PYTHON` (`$BUDGET_PYTHON`, else `python3` on
  `PATH`), needs 3.15 or newer with TLS 1.3, otherwise prints one line on stderr and returns 1.
  `scripts/check tui` and `scripts/dev/update-snapshots` source it and exit 2 with that line (before any suite
  runs, as for a missing JDK). Both set `PYTHON_COLORS=0`: unittest colours its output since 3.14 when
  `FORCE_COLOR` is set, and the summary line is parsed from that output.
- **Guard.** `budget_tui/__main__.py` is now only the guard: under a Python older than 3.15 it prints one line on
  stderr and exits 2 before importing anything else. It and `__init__.py` keep to syntax any Python 3 parses
  (`%` formatting, hints as strings; a test parses both with `feature_version=(3, 7)`). The three commands moved
  to `budget_tui/cli.py`; `test_main.py` imports that.
- **Modernised**, one commit a module with `scripts/check tui` and `scripts/dev/update-snapshots` between:
  - `protocol.py` (new): the shapes of 05 as `TypedDict`s, the closed sets of words as `StrEnum`s (`Nav`, `Size`,
    `BlockType`, `Select`, `RowKind`, `Role`, `Align`, `Scope`, `FieldType`, `Level`, `Style`), `type` aliases
    (`Json`, `Params`, `Rpc`, `Cell`, `Block`). Hints only: the wire stays plain JSON and the enums compare equal
    to its words.
  - `rpc.py`: `Config` is a closed `TypedDict`; the TLS context is a `cached_property`; the answer is taken apart
    with `match`; errors are chained with `from`.
  - `controller.py`: `Entry` is a slotted dataclass (identity equality kept; `source` is read from its screen);
    `match` on `nav` and on an action's scope.
  - `layout.py`, `term.py` (`Key` enum, `Term` protocol, `Look` named tuple, `STYLES` a `frozendict`, curses
    imported lazily), `views.py` (`match` on block type, field type and key; `Edit` dataclass in place of a dict
    per field, with the line editor and completion as its methods; `Closing` enum for how a key ends a form),
    `app.py` (`match` on the key), `cli.py` (`match` on the arguments and block types).
  - Tests: helpers typed with the protocol shapes, `enterContext` for temporary folders, `pathlib`, f-strings,
    `match`; `test_rpc.py` keeps its certificates in a frozen dataclass instead of a module dict;
    `test_stdlib_only.py` uses `sys.stdlib_module_names` instead of a hand-kept list.
- **Type check** (`tests/test_types.py`, no dependency): every function in the client and its tests has a hint
  on every parameter and its return; every attribute a class assigns has a hint; `typing.get_type_hints` passes
  on every module, class, function, method and property of the client; every `type` alias and every annotation
  inside a function body evaluates. Checked by breaking each kind of hint and seeing the test fail.
- **TLS tests run**: the class is no longer skipped, and its "no TLS 1.3" skip is gone (the helper guarantees it).
  Nothing had to be fixed in the client, the test or the core.

## Acceptance
- `scripts/check`: pki 50, core 723, server 80, tools 174, tui 130 with no skip (before: 112 with 1 skipped
  class), exit 0.
- `scripts/dev/update-snapshots`: "snapshots unchanged"; `git status --short` empty.
- `BUDGET_PYTHON=/usr/bin/python3 scripts/check tui`: the helper's line, exit 2.
  `/usr/bin/python3 -m budget_tui --version` from `tui/`: the one-line refusal, exit 2.

## Behaviour unchanged: how it was checked
Beyond the tests and the 48 byte-identical snapshots, the client on `main` and this branch were run side by side
under 3.15 (scripts kept outside the repo):
- 2,000 random sessions through `MemoryTerm` (random keys, sizes and resizes over every golden screen and form,
  the test core and malformed screens): every frame with its styles, every call sent, the final state and the
  files written were identical.
- `CursesTerm` in a pseudo-terminal, driven through lists, help, a form, resizes, a download and quit: the bytes
  sent to the terminal were identical. The same for `python -m budget_tui` end to end.
- The two commands over every golden result and the odd cases: same exit code, stdout and stderr.

## Newer Python used
- 3.14: deferred evaluation of annotations (no quoted forward references, no `__future__` import);
  `except A, B:` without brackets; `assertStartsWith` and `assertEndsWith`.
- 3.15: `lazy import` (curses in `term.py`; `app` and `term` in `cli.py`, replacing imports inside functions);
  the `frozendict` builtin for the constant tables; unpacking in comprehensions; `TypedDict(closed=True)` for the
  shapes the client builds itself (`ClientContext`, `FileValue`, `Config`).
- 3.15 deprecates `os.path.commonprefix`, which file completion used on names. It is replaced by a few lines in
  `views.py`. The suite now also passes under `python -W error`.
- Older but new to this code: `match`, `StrEnum`, `type` aliases and generic syntax, `TypeIs`, `Self`,
  `cached_property`, `enterContext`, dataclasses with slots, `pathlib`.
- Looked at and left out: template strings, exception groups and notes, the `sentinel` builtin (no place where
  they make anything clearer); `http.server.HTTPSServer` for the rpc test (it cannot require a client
  certificate); UTF-8 as the default encoding (the explicit `encoding="utf-8"` stays, since `PYTHONUTF8=0` can
  switch the default off).

## Decisions
- Lead's correction (2026-12-07): no size target; line counts are not reported.
- **Left alone on purpose.**
  - Text width still uses per-character rules. `unicodedata.iter_graphemes` (3.15) would change widths and so
    snapshots.
  - Paths the user types (form file fields, completion, `budget import` arguments) and the download name the core
    sends are still handled as text with `os.path` and `open`. `pathlib` drops a trailing separator and `.`
    parts, which would change which paths are accepted and what completion shows. `pathlib` is used for the
    config folder, the certificate files, the download folder and in tests.
  - `ESCDELAY` is still set through the environment, not `curses.set_escdelay`, so a user's own value wins.
- Existing assertions: seven lines were restyled without changing what they assert (`%` to f-string in three,
  `assertTrue(x.startswith(…))` and `endswith` to `assertStartsWith` and `assertEndsWith`, two nested `with`
  joined into one, a file read through `Path.read_bytes`). One assertion was added to an existing test
  (`lazy import` is seen by the standard-library-only check). Everything else in the test diff is helpers.
- `budget_tui.cli` is new API for `test_main.py` only; nothing else imported `__main__`.
- Tiny differences that no test or comparison above can see: `rpc.Client` and `load_config` hold paths as `Path`,
  so a folder written with a trailing slash or `./` shows normalised in an error message; a failure inside the
  client on malformed input may name `frozendict` where it named `dict`.

## For the lead
- 07 §2 lists `__main__.py` as the argument handling. It is now `cli.py`, with `__main__.py` as the guard, and
  `protocol.py` holds the types. 07's first paragraph still says "Python 3.9 or newer" before the decision note.
- `CLAUDE.md` in the repo already has the 3.15 rule.
- A suggestion, not done: run the tui suite with `-W error` in `scripts/check`, so the next deprecation fails
  the check instead of waiting for a removal.

## Open questions
- None.
