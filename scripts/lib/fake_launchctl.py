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

"""A stand-in for launchctl, for scripts/e2e-dist. install-core and uninstall-core run it because the test names
it in $BUDGET_LAUNCHCTL, so the real launchctl is never run and the user's session never touched.

Usage: fake_launchctl.py <state folder> bootstrap <domain> <plist>
                                        bootout <domain>/<label>
                                        print <domain>/<label>

bootstrap starts the program of the agent's file as launchd would and remembers its process in the state folder;
bootout asks that process to stop and does not wait for it; print exits 0 while it is alive. Each call is
appended to the state folder's `calls`. It does not start a program again when it stops, as KeepAlive would."""

import os
import plistlib
import shlex
import signal
import subprocess
import sys
from collections.abc import Sequence
from pathlib import Path

CALLS = "calls"
ENVIRONMENT = {"PATH": "/usr/bin:/bin:/usr/sbin:/sbin"}  # what launchd gives an agent, less HOME and the like


def spawn(arguments: Sequence[str | Path], out: Path, err: Path) -> subprocess.Popen[bytes]:
    """Starts a program the way launchd starts an agent's: no terminal, a session of its own, launchd's PATH and
    nothing else in its environment, and its two outputs appended to the two files."""
    with out.open("ab") as stdout, err.open("ab") as stderr:
        return subprocess.Popen(arguments, stdin=subprocess.DEVNULL, stdout=stdout, stderr=stderr,
                                env=ENVIRONMENT, cwd="/", start_new_session=True)


def running(state: Path, label: str) -> int | None:
    """The process bootstrap started for the label, if it is still there."""
    try:
        pid = int((state / f"{label}.pid").read_text(encoding="utf-8"))
        os.kill(pid, 0)
    except (OSError, ValueError):
        return None
    return pid


def main(argv: Sequence[str]) -> int:
    state, *call = argv
    folder = Path(state)
    folder.mkdir(exist_ok=True)
    with (folder / CALLS).open("a", encoding="utf-8") as calls:
        calls.write(shlex.join(call) + "\n")
    match call:
        case ["bootstrap", _, plist]:
            with open(plist, "rb") as file:
                agent = plistlib.load(file)
            if running(folder, agent["Label"]) is not None:
                print("Bootstrap failed: 5: Input/output error", file=sys.stderr)
                return 5
            process = spawn(agent["ProgramArguments"], Path(agent["StandardOutPath"]),
                            Path(agent["StandardErrorPath"]))
            (folder / f"{agent["Label"]}.pid").write_text(f"{process.pid}\n", encoding="utf-8")
            return 0
        case ["bootout", target]:
            pid = running(folder, target.rpartition("/")[2])
            if pid is None:
                print("Boot-out failed: 3: No such process", file=sys.stderr)
                return 3
            os.kill(pid, signal.SIGTERM)
            return 0
        case ["print", target]:
            return 0 if running(folder, target.rpartition("/")[2]) is not None else 113
        case _:
            print(f"fake launchctl: not a call it knows: {shlex.join(call)}", file=sys.stderr)
            return 64


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
