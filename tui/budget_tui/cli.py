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

"""The three commands of 07 §1: budget, budget import FILE..., budget --version."""

import sys
from collections.abc import Callable, Iterator, Sequence
from typing import TextIO

from budget_tui import controller, paths, rpc
lazy from budget_tui import app, term  # each is needed by one command only
from budget_tui.protocol import (BlockType, Level, Params, Role, Rpc, Style, UiResult, cell_text, has_more, is_list,
                                 unfinished)

VERSION = "0.1.0"
USAGE = "usage: budget [import FILE... | --version]"
FAILURES = (rpc.RpcError, rpc.TransportError, rpc.ConfigError)

type Connect = Callable[[], Rpc]


def connect() -> Rpc:
    config = rpc.load_config()
    return rpc.Client(config["url"], config["ca"], config["cert"], config["key"]).call


def main(argv: Sequence[str] | None = None, out: TextIO | None = None, err: TextIO | None = None,
         connect: Connect = connect) -> int:
    argv = sys.argv[1:] if argv is None else argv
    out = out or sys.stdout
    err = err or sys.stderr
    try:
        match argv:
            case ["--version"]:
                return version(connect, out, err)
            case ["import", *files] if files:
                try:
                    call = connect()
                except FAILURES as e:
                    print(f"budget: {e}", file=err)
                    return 1
                return import_files(call, files, out, err)
            case []:
                return interactive(connect, out, err)
            case _:
                print(USAGE, file=err)
                return 2
    except KeyboardInterrupt:
        return 130


def interactive(connect: Connect, out: TextIO, err: TextIO) -> int:
    try:
        call = connect()
    except FAILURES as e:
        print(f"budget: {e}", file=err)
        return 1
    if not (sys.stdin.isatty() and out.isatty()):
        print("budget: the interactive client needs a terminal; use 'budget import FILE...' otherwise.", file=err)
        return 2
    app.App(call, term.CursesTerm()).run()
    return 0


def version(connect: Connect, out: TextIO, err: TextIO) -> int:
    print(f"budget-tui {VERSION}", file=out)
    print(f"protocol {controller.PROTOCOL}", file=out)
    try:
        hello = connect()("system.hello", {})
    except FAILURES as e:
        print(f"core not reachable: {e}", file=out)
        return 0
    hello = hello if isinstance(hello, dict) else {}
    protocols = hello.get("protocol")
    if not isinstance(protocols, list) or controller.PROTOCOL not in protocols:
        core = hello.get("core_version", "unknown version")
        speaks = ", ".join(str(p) for p in protocols or []) or "none"
        print(f"budget: the core ({core}) speaks protocol {speaks}, and this client speaks only "
              f"{controller.PROTOCOL}. Install a client that matches the core.", file=err)
        return 1
    print(f"core {hello.get("core_version", "unknown")}", file=out)
    return 0


def import_files(call: Rpc, named: Sequence[str], out: TextIO, err: TextIO) -> int:
    """Sends the files in one import.upload (07 §1), a folder standing for the files in it; nothing is sent when
    one of them cannot be. In a terminal the client then opens on the answer; otherwise the answer is printed, and
    under the report of several the report of each file whose state is bad or a warning. The exit status is 0
    when the answer is a screen without a warning: every file was accepted or a duplicate."""
    interactive = sys.stdin.isatty() and out.isatty()
    try:
        files = paths.read(paths.files(map(paths.literal, named)))
        result = call("import.upload", {"values": {"files": files}, "client": controller.CLIENT})
        reports = [] if interactive else [whole(call, result), *(
            whole(call, call(method, params)) for method, params in troubled(result))]
    except (paths.PathError, *FAILURES) as e:
        print(f"budget: {e}", file=err)
        return 1
    if interactive:
        app.App(call, term.CursesTerm()).run(result)
    else:
        print("\n\n".join("\n".join(report(each)) for each in reports), file=out)
    match result:
        case {"screen": _, **rest} if rest.get("message", {}).get("level", Level.INFO) == Level.INFO:
            return 0
    return 1


def troubled(result: UiResult) -> Iterator[tuple[str, Params]]:
    """The call that opens each row of the result's lists whose status is bad or a warning: what Enter does on it."""
    screen = result.get("screen", {}) if isinstance(result, dict) else {}
    opens = next((a["call"] for a in screen.get("actions", []) if a.get("key") == "enter"), None)
    for block in screen.get("blocks", []) if opens else []:
        states = [n for n, field in enumerate(block.get("fields", [])) if field.get("role") == Role.STATUS]
        for row in block.get("rows", []) if is_list(block) else []:
            cells = row.get("cells", [])
            if "ref" in row and any(isinstance(cells[n], dict) and cells[n].get("style") in (Style.BAD, Style.WARN)
                                    for n in states if n < len(cells)):
                yield opens["method"], controller.request(opens, ref=row["ref"])


def whole(call: Rpc, result: UiResult) -> UiResult:
    """The result with every list of its screen fetched to its end (05 §12): text mode prints whole lists."""
    screen = result.get("screen") if isinstance(result, dict) else None
    for block in unfinished(screen) if isinstance(screen, dict) else []:
        while has_more(block):
            more = block["more"]
            if not controller.take_rows(block, call(more["method"], controller.request(more))):
                raise rpc.TransportError("the core sent no rows for the rest of a list")
    return result


def report(result: UiResult) -> list[str]:
    """A UiResult as plain lines: the screen's blocks in order, any form errors, then the message."""
    if not isinstance(result, dict):
        return ["The core sent something that is not a result."]
    screen = result.get("screen") or {}
    lines: list[str] = [screen[key] for key in ("title", "subtitle") if screen.get(key)]
    for block in screen.get("blocks", []):
        match block.get("type"):
            case BlockType.STATS:
                for item in block.get("items", []):
                    note = f" ({item["note"]})" if item.get("note") else ""
                    lines.append(f"{item.get("label", "")}: {cell_text(item.get("value", ""))}{note}")
            case BlockType.DETAIL:
                for group in block.get("groups", []):
                    if group.get("title"):
                        lines.append(group["title"])
                    lines += [f"{item.get("label", "")}: {cell_text(item.get("value", ""))}"
                              for item in group.get("items", [])]
            case BlockType.LIST:
                rows = block.get("rows", [])
                lines += ["  ".join(cell_text(cell) for cell in row.get("cells", [])) for row in rows]
                if not rows and block.get("empty_text"):
                    lines.append(block["empty_text"])
            case BlockType.TEXT:
                lines += [cell_text(cell) for cell in block.get("lines", [])]
    match result.get("form"):
        case dict() as form:
            lines.append(form.get("title", ""))
            lines += [f"{field.get("label", field.get("name"))}: {field["error"]}"
                      for field in form.get("fields", []) if field.get("error")]
    match result.get("message"):
        case {"text": said} if said:
            lines.append(said)
    return lines
