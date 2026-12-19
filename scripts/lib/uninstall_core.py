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

"""scripts/uninstall-core: removes the launchd agent and the program folder (09 §5). The home is left alone."""

import argparse
import shutil
from collections.abc import Sequence

from common import Failure, run
from install_core import PLIST, REFUSED, Agent, is_program, locations, previous_of


def main(argv: Sequence[str]) -> int:
    parser = argparse.ArgumentParser(
        prog="scripts/uninstall-core",
        description="Stops the core and removes its launchd agent and its program folder. The home is kept.")
    locations(parser)
    args = parser.parse_args(argv)
    prefix, home, agents = (folder.absolute() for folder in (args.prefix, args.home, args.agents_dir))

    programs = [folder for folder in (prefix, previous_of(prefix)) if folder.exists()]
    for folder in programs:
        if not is_program(folder):
            raise Failure(f"{folder} does not hold an installed core, so nothing was removed. Check --prefix.",
                          REFUSED)
    agent = Agent(agents / PLIST, args.no_launchctl)
    removed = [*programs]
    if agent.plist.exists():
        agent.stop()
        agent.plist.unlink()
        removed.insert(0, agent.plist)
    for folder in programs:
        shutil.rmtree(folder)

    print(f"Removed {", ".join(map(str, removed))}." if removed else f"There is no core installed in {prefix}.")
    if home.exists():
        print(f"The home, {home}, is left as it is: it holds the data (the database, the archive of imported "
              "files, the snapshots and the log). Remove it yourself only when you no longer want them.")
    return 0


if __name__ == "__main__":
    run("uninstall-core", main)
