# WP-15A: Client on Python 3.15

Branch: `wp/15a-python-315`. Not `real-data`. Do not open `~/budget-data` or `~/budget-secrets`.

## Goal

The user decided (2026-12-07) that this project uses modern runtimes and language features: the terminal client now requires **Python 3.15** and is written in current Python, still standard library only. This package moves the scripts and the existing client code over, with no change in behaviour.

## Read

- `CLAUDE.md` (the Python rule now says 3.15), `docs/design/07-tui.md`
- `tui/` in full, the `tui` part of `scripts/check`, `scripts/dev/update-snapshots`
- `docs/plan/handoff/WP-14.md` and `WP-15.md`

## State of the repo

The client (`rpc.py`, `controller.py`, `layout.py`, `views.py`, `term.py`, `__main__.py` and its tests) was written to Python 3.9 syntax and tested under `/usr/bin/python3`, which is 3.9 with LibreSSL and no TLS 1.3, so the TLS test class skips. `python3` on `PATH` is 3.15 from pyenv, with OpenSSL 3 and `curses`.

## Deliver

### 1. Finding Python

One small sourced helper, `scripts/lib/python.sh`: uses `$BUDGET_PYTHON` if set, else `python3` on `PATH`; requires version 3.15 or newer and TLS 1.3 in its `ssl`; otherwise fails with one message saying what it found and how to get one (`pyenv install 3.15`, then `pyenv global 3.15` or `pyenv local 3.15`). `/usr/bin/python3` is not used anywhere any more.

### 2. `scripts/check tui` and `scripts/dev/update-snapshots`

Run under the helper's Python. The summary line keeps its form (`tui: N tests, ok`) and still reports any skip with its reason. With 3.15 the TLS test class must run, not skip: if it fails for a real reason, fix the cause when it is in the client or the test, and report it when it is in the core.

### 3. The client refuses an old Python

`python -m budget_tui` under a Python older than 3.15 prints one clear line and exits 2 before importing anything that would fail to parse. Keep that guard file itself parseable by old Pythons.

### 4. Modernise the code, behaviour unchanged

Rewrite the client and its tests in current idiom where it makes the code clearer, not for its own sake:

- type hints on every function and attribute, with built-in generics, `X | None`, `type` aliases and `TypedDict` or frozen `dataclass`es with `slots` for the protocol shapes the code passes around;
- `match` where the code branches on a block type, a `nav` word, a key or a field type;
- f-strings (and template strings only if they genuinely help), `pathlib`, `enum.StrEnum` for closed sets of words, `functools.cache` and friends where they replace hand-written code, exception groups or notes only where they fit;
- anything 3.14 and 3.15 added that fits: check "What's New" for both rather than relying on memory, and list what you used in the handoff note.

Rules: standard library only; no behaviour change; every existing test still passes with its assertions unchanged (tests may be modernised in style, and helpers retyped, but an assertion's meaning may not change); every text snapshot is byte-identical. Do the modernisation in commits separate from the script changes, one module at a time, running the tests between.

### 5. A type check, if one is available without a dependency

The standard library has no type checker, so none runs in `scripts/check`. Do not add one. Do add a test that imports every module and calls `typing.get_type_hints` on every public function and class, so a hint that names something undefined fails.

## Acceptance

1. `scripts/check` exits 0 with five summary lines, the `tui` line shows no skipped test, and the count is at least what it was before plus the new tests.
2. `scripts/dev/update-snapshots` followed by `git status --short` shows nothing.
3. `BUDGET_PYTHON=/usr/bin/python3 scripts/check tui` fails with the helper's message, and `/usr/bin/python3 -m budget_tui --version` run from `tui/` prints the one-line refusal and exits 2.
4. `git status --short` is empty afterwards.

## Out of scope

New behaviour, new screens, `scripts/install-tui`, `scripts/e2e`, `scripts/dev/run-core`, any Java change, any change to golden files or snapshots.

## Notes

- If a 3.15 feature would change output or timing in a way a test notices, leave that spot alone and note it.
- Line target for the whole client stays about 1,000; say where it lands.
