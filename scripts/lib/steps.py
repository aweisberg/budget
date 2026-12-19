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

"""What scripts/e2e and scripts/e2e-dist are made of: a test is steps run in order in one temporary folder outside
the repo. It prints one summary line and removes the folder, or says which step failed and why, keeps the
folder and prints the end of each log in it."""

import argparse
import os
import shutil
import subprocess
import tempfile
import traceback
from collections.abc import Callable, Sequence
from pathlib import Path
from typing import Protocol

from common import Failure, finish_undisturbed, stop_like_ctrl_c

# What the scripts and the client read from the environment: a test sets its own, and none of the user's leaks in.
OWN_SETTINGS = ("BUDGET_PKI_DIR", "BUDGET_DIST_DIR", "BUDGET_HOME", "BUDGET_LAUNCHCTL", "BUDGET_TUI_HOME",
                "BUDGET_CLAUDE", "PYTHONPATH")
COMMAND_TIMEOUT = 120
LOG_LINES = 60  # of the end of each log, after a step that failed


class Test(Protocol):
    def steps(self) -> list[Callable[[], None]]: ...

    def close(self) -> None:
        """Leaves no process behind, whatever step failed."""

    def summary(self) -> str:
        """What the run found, for the line that says it passed."""


def expect(holds: object, otherwise: str) -> None:
    if not holds:
        raise Failure(otherwise)


def alive(pid: int) -> bool:
    try:
        os.kill(pid, 0)
    except ProcessLookupError:
        return False
    return True


def env(**changes: str) -> dict[str, str]:
    return {key: value for key, value in os.environ.items() if key not in OWN_SETTINGS} | changes


def command(*command: str | Path, **changes: str) -> subprocess.CompletedProcess[str]:
    """Runs a script or an installed program; what it prints is kept in memory only."""
    try:
        return subprocess.run(command, capture_output=True, text=True, timeout=COMMAND_TIMEOUT, env=env(**changes))
    except subprocess.TimeoutExpired:
        raise Failure(f"{Path(command[0]).name} did not finish within {COMMAND_TIMEOUT} seconds") from None


def raised(e: Exception) -> str:
    """What a step failed with: a Failure's own words, and anything else in full, with where it was raised."""
    return str(e) if isinstance(e, Failure) else "".join(traceback.format_exception(e)).rstrip()


def tails(folder: Path) -> list[str]:
    """The end of each log under the folder that says anything: what the cores of the test wrote last."""
    out = []
    for log in sorted(folder.rglob("*.log")):
        lines = log.read_text(encoding="utf-8", errors="replace").splitlines()
        if lines:
            said = f"the last {min(len(lines), LOG_LINES)} of the {len(lines)} lines of {log}:"
            out += ["", said, *lines[-LOG_LINES:]]
    return out


def main(name: str, description: str, make: Callable[[Path], Test], argv: Sequence[str]) -> int:
    parser = argparse.ArgumentParser(prog=f"scripts/{name}", description=description)
    parser.add_argument("--keep", action="store_true", help="keep the temporary folder of a run that passes too")
    args = parser.parse_args(argv)

    stop_like_ctrl_c()
    tmp = Path(tempfile.mkdtemp(prefix=f"budget-{name}-"))
    test = make(tmp)
    failed = None
    try:
        for step in test.steps():
            try:
                step()
            except Exception as e:  # noqa: whatever a step raises is that step failing
                failed = f"failed at {step.__name__.replace("_", " ")}: {raised(e)}"
                break
    finally:
        finish_undisturbed()
        test.close()
        if failed is None and not args.keep:
            shutil.rmtree(tmp, ignore_errors=True)
    if failed is not None:
        # After the cores have stopped, so that the logs are whole.
        raise Failure("\n".join([failed, f"kept {tmp}", *tails(tmp)]))
    print(f"{name}: {len(test.steps())} steps, ok ({test.summary()}){f"; kept {tmp}" if args.keep else ""}")
    return 0
