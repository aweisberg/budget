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

"""Shared by the Python behind the scripts. Each script is a small shell file that finds Python with python.sh
and hands over to a module here."""

import os
import signal
import sys
from collections.abc import Callable, Sequence
from pathlib import Path
from typing import NoReturn

REPO = Path(__file__).resolve().parents[2]
STOPPING = (signal.SIGINT, signal.SIGTERM, signal.SIGHUP)


class Failure(Exception):
    """A refusal or a failure. Its text is what the script prints; `status` is the exit status."""

    status: int

    def __init__(self, message: str, status: int = 1) -> None:
        super().__init__(message)
        self.status = status


def pki_folder() -> Path:
    """Where the certificates are made and read from (06 §1)."""
    return Path(os.environ.get("BUDGET_PKI_DIR") or Path.home() / "budget-secrets" / "pki")


def dist_folder() -> Path:
    """Where scripts/build-dist puts the core's distribution and scripts/install-core takes it from."""
    return Path(os.environ.get("BUDGET_DIST_DIR") or REPO / "dist")


def git_tree(folder: Path) -> Path | None:
    """The git working tree holding `folder`, if any. Looks up from the path as given and from where it really
    is, so a link into a repository counts too. The folder need not exist."""
    for start in (folder.absolute(), folder.resolve()):
        for tree in (start, *start.parents):
            if (tree / ".git").exists():
                return tree
    return None


def stop_like_ctrl_c() -> None:
    """Makes SIGTERM and SIGHUP end the script as Ctrl-C does, with KeyboardInterrupt, so that the `finally`
    of a script that started processes gets to stop them."""
    for signum in STOPPING:
        signal.signal(signum, signal.default_int_handler)


def finish_undisturbed() -> None:
    """For the tidying itself, which a second Ctrl-C must not cut short."""
    for signum in STOPPING:
        signal.signal(signum, signal.SIG_IGN)


def run(name: str, main: Callable[[Sequence[str]], int]) -> NoReturn:
    """Runs a script's main with the command line; a Failure becomes one line on stderr and its status."""
    try:
        sys.exit(main(sys.argv[1:]))
    except Failure as e:
        print(f"{name}: {e}", file=sys.stderr)
        sys.exit(e.status)
    except KeyboardInterrupt:
        sys.exit(130)
