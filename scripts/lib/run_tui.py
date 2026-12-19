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

"""scripts/dev/run-tui: the client from the source tree against the core that scripts/dev/run-core started."""

import os
import sys
import tempfile
from collections.abc import Sequence
from pathlib import Path

import devcore
from common import REPO, Failure, run

USAGE = "usage: scripts/dev/run-tui [--dir <run-core's folder>] [import FILE... | --version]"


def core_folder(given: str | None) -> Path:
    """The folder run-core printed, or the one there is when a single development core is running."""
    if given is not None:
        folder = Path(given)
        if not (folder / devcore.CLIENT_CONFIG).is_file():
            raise Failure(f"{folder} has no {devcore.CLIENT_CONFIG}: it is not the folder of a running run-core", 2)
        return folder
    match devcore.running():
        case []:
            raise Failure(f"no development core is running (none has its folder in {tempfile.gettempdir()}). "
                          "Start one with scripts/dev/run-core, or name its folder with --dir.", 2)
        case [folder]:
            return folder
        case folders:
            raise Failure("more than one development core is running. Choose one with --dir: "
                          + ", ".join(map(str, folders)), 2)


def main(argv: Sequence[str]) -> int:
    match argv:
        case ["--dir"]:
            raise Failure(USAGE, 2)
        case ["--dir", given, *rest]:
            folder = core_folder(given)
        case rest:
            folder = core_folder(None)
    env = os.environ | {"BUDGET_TUI_HOME": str(folder), "PYTHONPATH": str(REPO / "tui"),
                        "PYTHONDONTWRITEBYTECODE": "1"}
    # -P keeps a budget_tui folder in the current directory from standing in for the source tree's.
    os.execve(sys.executable, [sys.executable, "-P", "-m", "budget_tui", *rest], env)


if __name__ == "__main__":
    run("run-tui", main)
