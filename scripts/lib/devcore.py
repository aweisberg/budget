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

"""A core started from the build tree with throwaway certificates on loopback (09 §5, development run).
scripts/dev/run-core and scripts/e2e both start theirs through this."""

import contextlib
import json
import os
import re
import select
import shutil
import subprocess
import tempfile
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import IO

from common import REPO, Failure

HOST = "localhost"  # the name in the server certificate, so the name clients must use
GRACE = 30  # seconds the core lets running requests finish after SIGTERM (Core.GRACE)
START_TIMEOUT = 60
STARTER_CONFIG = REPO / "server" / "src" / "main" / "resources" / "budget" / "server" / "core.yaml"
ADDRESS = re.compile(r"budget-core (\S+) listening on https://([^/:]+):(\d+)/rpc")
LISTEN = re.compile(r"^listen:[ \t]*\{[ \t]*host:[ \t]*(\S+?)[ \t]*,[ \t]*port:[ \t]*\d+[ \t]*\}[ \t]*$", re.MULTILINE)
LOOPBACK = "127.0.0.1"
EVERYWHERE = "0.0.0.0"  # what run-core --lan listens on while it runs, and what a real core's home says
SERVER_NAMES = re.compile(r"^server names: (.*)$", re.MULTILINE)
# core.yaml's entry for Claude (09 §4): on one line, as the scripts write it; and anything else under that key.
ASSISTANT = re.compile(r"^assistant:[ \t]*\{.*\}[ \t]*\n?", re.MULTILINE)
ASSISTANT_KEY = re.compile(r"^assistant:", re.MULTILINE)

# run-core's temporary folder: the certificates, and for run-tui the client's configuration and the core's
# process id.
FOLDER_PREFIX = "budget-dev-"
PKI_FOLDER = "pki"
CLIENT = "dev-tui"
CLIENT_CONFIG = "client.json"
PID_FILE = "core.pid"


@dataclass(frozen=True, slots=True)
class Build:
    java: Path
    classpath: str


def java_home() -> Path:
    found = subprocess.run(["/usr/libexec/java_home", "-v", "25"], capture_output=True, text=True)
    if found.returncode != 0:
        raise Failure("JDK 25 not found by /usr/libexec/java_home", 2)
    return Path(found.stdout.strip())


def maven(module: str, *goals: str) -> list[Path]:
    """Runs the goals on a module and what it depends on, quietly, and gives what the module needs on its
    classpath to run, apart from its own classes."""
    with tempfile.TemporaryDirectory(prefix="budget-build-") as tmp:
        # Each module writes its classpath to the one file; `module` is built last, so its own is what stays.
        written = Path(tmp) / "classpath"
        done = subprocess.run(
            [REPO / "mvnw", "-q", "-B", "-f", REPO / "pom.xml", "-pl", module, "-am", *goals,
             "dependency:build-classpath", "-DincludeScope=runtime", f"-Dmdep.outputFile={written}"],
            env=os.environ | {"JAVA_HOME": str(java_home())}, capture_output=True, text=True)
        if done.returncode != 0:
            errors = [line for line in done.stdout.splitlines() if line.startswith("[ERROR]")][:20]
            raise Failure("\n".join(["build failed", *errors]), 2)
        return [Path(entry) for entry in written.read_text(encoding="utf-8").strip().split(os.pathsep) if entry]


def build(module: str = "server") -> Build:
    """Compiles a module and what it depends on, and finds its runtime classpath."""
    needs = maven(module, "compile")
    classpath = os.pathsep.join(map(str, [REPO / module / "target" / "classes", *needs]))
    return Build(java_home() / "bin" / "java", classpath)


def pki(folder: Path, *args: str) -> str:
    """Runs scripts/pki on a PKI folder and gives what it printed."""
    done = subprocess.run([REPO / "scripts" / "pki", "--dir", folder, *args], capture_output=True, text=True)
    if done.returncode != 0:
        raise Failure(f"scripts/pki {args[0]} failed: {done.stderr.strip()}")
    return done.stdout


def make_pki(folder: Path, client: str, server: bool = True, names: Sequence[str] = (HOST,)) -> None:
    """A new CA in `folder` with one client certificate and, unless told otherwise, a server certificate for
    the names, which are localhost alone unless given."""
    pki(folder, "init")
    (folder / "pki.yaml").write_text(f"server:\n  names: [{", ".join(names)}]\nclients: [{client}]\n",
                                     encoding="utf-8")
    if server:
        pki(folder, "issue-server")
    pki(folder, "issue-client", client)


def server_names(folder: Path) -> list[str]:
    """The names the server certificate of a PKI folder carries, as scripts/pki show reads them from it."""
    found = SERVER_NAMES.search(pki(folder, "show"))
    return [name for name in (found[1].split(", ") if found else []) if name]


def clients(folder: Path) -> list[str]:
    """The clients a PKI folder has a certificate and a key for."""
    return sorted(cert.stem for cert in (folder / "clients").glob("*.pem")
                  if not cert.name.endswith(".key.pem") and cert.with_name(f"{cert.stem}.key.pem").is_file())


@dataclass(frozen=True, slots=True)
class Certificates:
    """A PKI folder of the user's that a development core is run with (run-core --pki). Nothing in it is
    written, copied or removed."""

    folder: Path
    client: str
    names: list[str]  # those the server's certificate carries

    @property
    def name(self) -> str:
        """The name this Mac calls the core by: localhost where the certificate carries it."""
        return HOST if HOST in self.names else self.names[0]

    def addresses(self, port: int) -> list[str]:
        """Where another device opens the web client (10 §2): one address for each name but localhost."""
        return [f"{origin(name, port)}/" for name in self.names if name != HOST]

    def for_safari(self, port: int, fixed: bool) -> list[str]:
        """The lines run-core --lan prints for the devices of the home network."""
        lasts = "the same at every run, as --port says" if fixed else "this run's only: --port <n> fixes it"
        return [*(f"  Safari        {address}" for address in self.addresses(port)),
                "                from the home network, by the name that is this Mac's, with a certificate of",
                f"                that folder. The port is {lasts}."]


def certificates(folder: Path, client: str | None, lan: bool) -> Certificates:
    """Refuses a PKI folder that a core cannot be run with as asked; nothing is written for the asking."""
    missing = [name for name in ("ca.pem", "server.p12", "server.pem") if not (folder / name).is_file()]
    if missing:
        raise Failure(f"--pki: {folder} has no {", ".join(missing)}. It is to be a PKI folder as scripts/pki "
                      "makes it (init, then issue-server).", 2)
    has = clients(folder)
    listed = f"It has: {", ".join(has)}." if has else "It has none: make one with scripts/pki issue-client."
    if client is None:
        raise Failure(f"--pki needs --client <name>: the client certificate of {folder} that run-tui uses. "
                      f"{listed}", 2)
    if client not in has:
        raise Failure(f"--client: {folder} has no certificate and key for '{client}'. {listed}", 2)
    found = Certificates(folder, client, server_names(folder))
    if lan and not found.addresses(0):
        raise Failure(f"--lan: the server certificate of {folder} carries no name but {HOST}, so no other device "
                      "could open the core. Add this Mac's name to pki.yaml and run scripts/pki issue-server.", 2)
    if not lan and HOST not in found.names:
        raise Failure(f"the server certificate of {folder} does not carry the name {HOST}, which a core on "
                      f"{LOOPBACK} is called by. Add it to pki.yaml and run scripts/pki issue-server, or pass "
                      "--lan.", 2)
    return found


def claude_program(named: str | None = None) -> Path | None:
    """The program to run as Claude: the one named, by its path or as the PATH has it, or else the `claude` on
    the PATH. None when there is no such program."""
    found = shutil.which(named or "claude")
    return None if found is None else Path(found).absolute()


def assistant(program: Path) -> str:
    """The line of core.yaml that has the core ask Claude by running `program` (09 §4)."""
    return (f"assistant: {{program: {json.dumps(str(program))}, model: opus, effort: high, "
            "timeout_seconds: 600, max_transactions: 100}")


def write_config(home: Path, port: int, claude: Path | None = None, host: str = LOOPBACK) -> None:
    """Makes the home's core.yaml listen on `host`, which is loopback unless given, on `port` (0 lets the core
    pick a free one), and name `claude` as the program that is Claude, or no program. A new home gets the
    starter file's accounts. A core.yaml already there keeps everything but its listen entry and that entry,
    and only if it listens on loopback: any other is taken for the home of a real core and left alone.

    That is the rule for homes: a development core's home says loopback whenever no core runs from it. A run
    that listens anywhere else has `rest_on_loopback` put the entry back when its core has stopped."""
    file = home / "core.yaml"
    listen = f"listen: {{host: {host}, port: {port}}}"
    if file.exists():
        text = file.read_text(encoding="utf-8")
        found = LISTEN.search(text)
        if found is None or found[1] != LOOPBACK:
            raise Failure(f"{file} does not listen on {LOOPBACK} in a one-line 'listen:' entry, so this is not "
                          "the home of a development core, and it is left as it is. (A run-core --lan that "
                          "was killed, or is still running, leaves such an entry too.) To run it here all the "
                          f"same, write its entry as: listen: {{host: {LOOPBACK}, port: {port}}}", 2)
        if len(ASSISTANT_KEY.findall(text)) != len(ASSISTANT.findall(text)):
            raise Failure(f"{file} has an 'assistant:' entry that is not on one line, which run-core cannot set "
                          "or take out. Write it on one line, or remove it.", 2)
    else:
        text = STARTER_CONFIG.read_text(encoding="utf-8")
    text = ASSISTANT.sub("", LISTEN.sub(listen, text, count=1))
    if claude is not None:
        text += ("" if text.endswith("\n") else "\n") + assistant(claude) + "\n"
    home.mkdir(parents=True, exist_ok=True)
    file.write_text(text, encoding="utf-8")


def rest_on_loopback(home: Path) -> None:
    """Puts loopback back into the listen entry of a home whose core has stopped, and leaves the rest of its
    core.yaml, the port included, as it is."""
    file = home / "core.yaml"
    text = file.read_text(encoding="utf-8")
    found = LISTEN.search(text)
    if found is not None and found[1] != LOOPBACK:
        entry = text[found.start():found.end()].replace(found[1], LOOPBACK, 1)
        file.write_text(text[:found.start()] + entry + text[found.end():], encoding="utf-8")


def origin(name: str, port: int) -> str:
    """The https origin of a core reached by this name of its certificate, which may be an address."""
    return f"https://{f"[{name}]" if ":" in name else name}:{port}"


@dataclass(slots=True)
class Core:
    """A running core process, and the name of its certificate that this Mac reaches it by."""

    process: subprocess.Popen[str]
    version: str
    port: int
    name: str = HOST

    @property
    def url(self) -> str:
        return f"{origin(self.name, self.port)}/rpc"

    def stop(self) -> int:
        """Asks the core to stop and gives its exit status; kills it if it outlasts its grace period."""
        if self.process.poll() is None:
            self.process.terminate()
            try:
                self.process.wait(GRACE + 5)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait()
        return self.process.returncode


def start(build: Build, home: Path, pki_folder: Path, log: IO[str] | None = None, name: str = HOST) -> Core:
    """Starts budget.server.Main and waits for the line that says where it listens. The core's log goes to
    `log`, else to this process's stderr. It runs in a process group of its own, so a Ctrl-C in the terminal
    reaches only the script, which then stops the core in order. `name` is the name of the server certificate
    that the core is then called by."""
    process = subprocess.Popen(
        [build.java, "--enable-native-access=ALL-UNNAMED", "-cp", build.classpath, "budget.server.Main",
         "--home", home, "--pki-dir", pki_folder],
        stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=log, text=True, process_group=0)
    try:
        with process.stdout as out:  # the address line is all the core prints there
            line = read_line(out, START_TIMEOUT)
    except BaseException:
        process.kill()
        process.wait()
        raise
    match = ADDRESS.match(line or "")
    if match is None:
        if line == "":  # it closed its output: it is on its way out, and has said why in its log
            raise Failure(f"the core did not start (exit status {process.wait()})")
        process.kill()
        process.wait()
        raise Failure(f"the core did not say where it listens within {START_TIMEOUT} seconds")
    return Core(process, match[1], int(match[3]), name)


def read_line(stream: IO[str], timeout: float) -> str | None:
    """The first line of a process's output: "" when the output ended instead, None when nothing came in time."""
    ready, _, _ = select.select([stream], [], [], timeout)
    return stream.readline() if ready else None


def write_state(folder: Path, core: Core, pki_folder: Path = Path(PKI_FOLDER), client: str = CLIENT) -> None:
    """What run-tui needs: client.json as an installed client has it, and the core's process id. The
    certificates are named where they are: in the folder's own PKI folder, or in the one given by its whole
    path, of which nothing is copied."""
    config = {"url": core.url, "ca": str(pki_folder / "ca.pem"),
              "cert": str(pki_folder / "clients" / f"{client}.pem"),
              "key": str(pki_folder / "clients" / f"{client}.key.pem")}
    (folder / CLIENT_CONFIG).write_text(json.dumps(config, indent=2) + "\n", encoding="utf-8")
    (folder / PID_FILE).write_text(f"{core.process.pid}\n", encoding="utf-8")


def core_pid(folder: Path) -> int | None:
    """The process id of the core that run-core started for this folder, if that process is still there."""
    with contextlib.suppress(OSError, ValueError):
        pid = int((folder / PID_FILE).read_text(encoding="utf-8"))
        os.kill(pid, 0)
        return pid
    return None


def running(tmp: Path | None = None) -> list[Path]:
    """The folders of the run-core instances whose core is running, among those in the temporary folder."""
    return sorted(path for path in Path(tmp or tempfile.gettempdir()).glob(f"{FOLDER_PREFIX}*")
                  if core_pid(path) is not None)
