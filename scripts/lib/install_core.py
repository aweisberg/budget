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

"""scripts/install-core: the core's distribution as a launchd agent of the user's (09 §5). Run again, it upgrades.

The program folder is filled beside itself and swapped in, and the one it replaces is kept beside it for one
upgrade. The home is the user's: what is in it is never written over."""

import argparse
import contextlib
import os
import plistlib
import re
import shlex
import shutil
import socket
import ssl
import subprocess
import tempfile
import time
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path

import build_dist
import devcore
from common import Failure, dist_folder, git_tree, run

LABEL = "local.budget.core"
PLIST = f"{LABEL}.plist"
DOMAIN = f"gui/{os.getuid()}"  # the user's own session, which is where an agent runs
REFUSAL = re.compile(r"^budget-core: ", re.MULTILINE)  # how Main begins when the core does not start
ASSISTANT_EXAMPLE = re.compile(r"^# assistant: .*$", re.MULTILINE)  # the starter file's line of what to write
# launchd kills a process this many seconds after asking it to stop: 20 unless told, and the core's grace is 30.
EXIT_TIMEOUT = devcore.GRACE + 10
REFUSED = 2


def default_prefix() -> Path:
    return Path.home() / "Library" / "Application Support" / "BudgetCore"


def default_home() -> Path:
    return Path.home() / "Budget"


def default_agents() -> Path:
    return Path.home() / "Library" / "LaunchAgents"


def previous_of(prefix: Path) -> Path:
    return prefix.with_name(prefix.name + ".previous")


def log_of(home: Path) -> Path:
    return home / "logs" / "core.log"


def is_program(folder: Path) -> bool:
    """Whether the folder holds a distribution, built or installed."""
    return (folder / build_dist.VERSION_FILE).is_file() and (folder / build_dist.LAUNCHER).is_file()


def locations(parser: argparse.ArgumentParser) -> None:
    """The arguments install-core and uninstall-core share."""
    parser.add_argument("--prefix", metavar="<folder>", type=Path, default=default_prefix(),
                        help="the program folder (default ~/Library/Application Support/BudgetCore)")
    parser.add_argument("--home", metavar="<folder>", type=Path, default=default_home(),
                        help="the core's home, which holds the data (default ~/Budget)")
    parser.add_argument("--agents-dir", metavar="<folder>", type=Path, default=default_agents(),
                        help="where the launchd agent's file goes (default ~/Library/LaunchAgents)")
    parser.add_argument("--no-launchctl", action="store_true",
                        help="do everything else, and print the launchctl commands instead of running them")


def launchctl(*args: str | Path) -> list[str]:
    """A launchctl command line. The tests name a stand-in for it in $BUDGET_LAUNCHCTL."""
    return [os.environ.get("BUDGET_LAUNCHCTL") or "launchctl", *map(str, args)]


@dataclass(frozen=True, slots=True)
class Agent:
    """The launchd agent of the user's session. With `dry`, launchctl is never run: what would be is printed."""

    plist: Path
    dry: bool

    @property
    def stopping(self) -> list[str]:
        return launchctl("bootout", f"{DOMAIN}/{LABEL}")

    @property
    def starting(self) -> list[str]:
        return launchctl("bootstrap", DOMAIN, self.plist)

    def run(self, command: list[str]) -> subprocess.CompletedProcess[str] | None:
        if self.dry:
            print(f"would run: {shlex.join(command)}")
            return None
        return subprocess.run(command, capture_output=True, text=True)

    def stop(self) -> None:
        """Unloads the agent, which stops the core, and waits until the core has gone. An agent that is not
        loaded is left as it is."""
        if self.run(self.stopping) is None:  # it fails for one that is not loaded, which is as good
            return
        deadline = time.monotonic() + EXIT_TIMEOUT + 10
        while subprocess.run(launchctl("print", f"{DOMAIN}/{LABEL}"), capture_output=True).returncode == 0:
            if time.monotonic() > deadline:
                raise Failure(f"the agent is still loaded {EXIT_TIMEOUT + 10} seconds after "
                              f"'{shlex.join(self.stopping)}'")
            time.sleep(0.2)

    def start(self) -> None:
        done = self.run(self.starting)
        if done is not None and done.returncode != 0:
            raise Failure(f"'{shlex.join(self.starting)}' failed: {(done.stderr or done.stdout).strip()}")


def write_plist(plist: Path, prefix: Path, home: Path) -> None:
    """Start at login and whenever it stops; what the core prints, its log included, goes to the home's logs/."""
    log = str(log_of(home))
    agent = {"Label": LABEL, "ProgramArguments": [str(prefix / build_dist.LAUNCHER), "--home", str(home)],
             "RunAtLoad": True, "KeepAlive": True, "ExitTimeOut": EXIT_TIMEOUT,
             "StandardOutPath": log, "StandardErrorPath": log}
    plist.parent.mkdir(parents=True, exist_ok=True)
    written = plist.with_name(f".{plist.name}-{os.getpid()}")
    with written.open("wb") as out:
        plistlib.dump(agent, out)
    written.replace(plist)


def make_home(home: Path, claude: Path | None, named: bool) -> str:
    """A home that is not there is made, closed to other accounts (06 §5), and one without a core.yaml gets the
    starter file, in which `claude` is the program the core runs as Claude where there is one. Nothing that is
    there is changed. Answers what there is to say of Claude: for a core.yaml that was there and names no
    program, or when the program was `named` by the user, the line that would name it."""
    home.mkdir(mode=0o700, parents=True, exist_ok=True)
    log_of(home).parent.mkdir(mode=0o700, exist_ok=True)  # launchd opens the log and does not make its folder
    config = home / "core.yaml"
    entry = None if claude is None else devcore.assistant(claude)
    if not config.exists():
        text = devcore.STARTER_CONFIG.read_text(encoding="utf-8")
        if entry is not None:
            text, replaced = ASSISTANT_EXAMPLE.subn(lambda example: entry, text, count=1)
            text += "" if replaced else f"{entry}\n"
        written = config.with_name(f".{config.name}-{os.getpid()}")
        written.write_text(text, encoding="utf-8")
        written.chmod(0o600)
        written.replace(config)
        return f"\nThe core asks Claude by running {claude}, as {config} says." if entry is not None else ""
    if entry is None:
        return ""
    if devcore.ASSISTANT_KEY.search(config.read_text(encoding="utf-8")) is None:
        return (f"\nTo have the core ask Claude after an import, add this line to {config} and start the core "
                f"again:\n  {entry}")
    return (f"\n{config} has an assistant entry, which is left as it is. To have the core run {claude}, the "
            f"entry is:\n  {entry}") if named else ""


def size(file: Path) -> int:
    return file.stat().st_size if file.exists() else 0


def written_since(log: Path, offset: int) -> str:
    if not log.exists():
        return ""
    with log.open("rb") as file:
        file.seek(offset)
        return file.read().decode("utf-8", errors="replace")


def accepts(host: str, port: int) -> bool:
    """Whether a TLS server takes a connection there. No certificate is shown or checked: this asks only whether
    the core is listening, and the core answers no request on such a connection."""
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    context.check_hostname = False
    context.verify_mode = ssl.CERT_NONE
    try:
        with socket.create_connection((host, port), timeout=5) as plain, context.wrap_socket(plain):
            return True
    except OSError:
        return False


def started(log: Path, offset: int, timeout: float = devcore.START_TIMEOUT) -> tuple[str, str, int]:
    """Waits until the core that writes to `log` has said, after `offset`, where it listens, and a TLS
    connection to that port is accepted. Gives its version, and the address and the port it listens on. A core
    that says instead why it does not start is not waited for."""
    deadline = time.monotonic() + timeout
    while True:
        wrote = written_since(log, offset)
        said = devcore.ADDRESS.search(wrote)
        if said is not None:
            version, host, port = said.groups()
            if accepts("127.0.0.1" if host == "0.0.0.0" else host, int(port)):
                return version, host, int(port)
        elif REFUSAL.search(wrote):
            time.sleep(0.2)  # for the rest of what it has to say
            raise Failure(f"the core did not start. Its log, {log}, says:\n{written_since(log, offset).strip()}")
        if time.monotonic() > deadline:
            raise Failure(f"the core did not answer within {timeout:g} seconds. "
                          + (f"Its log, {log}, says since then:\n{wrote.strip()}" if wrote.strip() else
                             f"Its log, {log}, says nothing since then."))
        time.sleep(0.2)


def going_back(agent: Agent, prefix: Path) -> str:
    previous = previous_of(prefix)
    return (f"\nThe version before is in {previous}. To go back to it:\n"
            f"  {shlex.join(agent.stopping)}\n"
            f"  rm -rf {shlex.quote(str(prefix))} && mv {shlex.quote(str(previous))} {shlex.quote(str(prefix))}\n"
            f"  {shlex.join(agent.starting)}")


def main(argv: Sequence[str]) -> int:
    parser = argparse.ArgumentParser(
        prog="scripts/install-core",
        description="Installs the core built by scripts/build-dist as a launchd agent, or upgrades it.")
    locations(parser)
    parser.add_argument("--allow-uncommitted", action="store_true",
                        help="install a distribution that was built from uncommitted changes")
    claude = parser.add_mutually_exclusive_group()
    claude.add_argument("--claude", metavar="PROGRAM",
                        help="the program a new core.yaml has the core run as Claude (default: the claude on "
                             "the PATH, if there is one)")
    claude.add_argument("--no-claude", action="store_true", help="a new core.yaml names no program as Claude")
    args = parser.parse_args(argv)
    prefix, home, agents = (folder.absolute() for folder in (args.prefix, args.home, args.agents_dir))
    program = None if args.no_claude else devcore.claude_program(args.claude)
    if program is None and args.claude:
        raise Failure(f"--claude: {args.claude} is not a program that can be run", REFUSED)

    dist = dist_folder() / build_dist.NAME
    if not is_program(dist):
        raise Failure(f"there is no distribution in {dist}. Build one with scripts/build-dist.", REFUSED)
    version, _, state = (dist / build_dist.VERSION_FILE).read_text(encoding="utf-8").strip().partition(" ")
    if state == build_dist.UNCOMMITTED and not args.allow_uncommitted:
        raise Failure(f"{dist} was built from uncommitted changes, so nothing says what it holds. Commit and run "
                      "scripts/build-dist again, or pass --allow-uncommitted.", REFUSED)
    for folder, holds in ((prefix, "the server's key"), (home, "budget data")):
        if (tree := git_tree(folder)) is not None:
            raise Failure(f"{folder} is inside the git working tree {tree}, and {holds} never goes into a "
                          "repository. Choose another folder.", REFUSED)

    agent = Agent(agents / PLIST, args.no_launchctl)
    prefix.parent.mkdir(parents=True, exist_ok=True)
    staged = Path(tempfile.mkdtemp(prefix=f".{prefix.name}-", dir=prefix.parent))
    try:
        shutil.copytree(dist, staged, symlinks=True, dirs_exist_ok=True)
        staged.chmod(0o700)  # the jar holds the server's key
        if agent.plist.exists():
            agent.stop()
        upgraded = prefix.exists()
        if upgraded:
            shutil.rmtree(previous_of(prefix), ignore_errors=True)
            prefix.rename(previous_of(prefix))
        staged.rename(prefix)
    finally:
        shutil.rmtree(staged, ignore_errors=True)
    # The distribution holds the server's key, and is built again for every install.
    shutil.rmtree(dist)
    with contextlib.suppress(OSError):
        dist.parent.rmdir()  # only when that leaves it empty
    of_claude = make_home(home, program, args.claude is not None)
    write_plist(agent.plist, prefix, home)

    log = log_of(home)
    print(f"{"Upgraded" if upgraded else "Installed"} {build_dist.NAME} {version} in {prefix}. Its home is {home} "
          f"and its log {log}.\nRemoved {dist}, which held a copy of the server's key.{of_claude}")
    offset = size(log)
    try:
        agent.start()
        if agent.dry:
            print("The core was not started: --no-launchctl.")
            return 0
        running, host, port = started(log, offset)
    except Failure as e:
        raise Failure(f"{e}{going_back(agent, prefix) if upgraded else ""}") from e
    print(f"{build_dist.NAME} {running} is running and listens on {host}, port {port}. It starts again at login.\n"
          "Next, for each Mac that uses it: scripts/pki issue-client <client name> here, then scripts/install-tui "
          "<client name> on that Mac.")
    return 0


if __name__ == "__main__":
    run("install-core", main)
