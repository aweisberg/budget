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

"""scripts/e2e-dist: the distribution built, started with no JDK about and put to work, installed, upgraded, and
removed (09 §5).

Everything is in one temporary folder: the PKI folder, the distribution ($BUDGET_DIST_DIR), the program folder,
the home and the agents folder. The real launchctl is never run: every call of install-core and uninstall-core
here names fake_launchctl.py in $BUDGET_LAUNCHCTL, which starts and stops the installed core as launchd would.
Nor is the real claude found: a stand-in is first on the PATH of every script run here, and nothing runs it.
What the scripts write when left to their defaults is listed before and after, by name and modification time,
and must not have changed.

Nothing a sample holds is printed, on failure either: the checks name files and counts."""

import hashlib
import io
import os
import plistlib
import re
import shlex
import shutil
import signal
import stat
import subprocess
import sys
import time
import zipfile
from collections.abc import Callable, Sequence
from pathlib import Path

import build_dist
import devcore
import fake_launchctl
import install_core
import steps
from common import REPO, Failure, run
from steps import alive, command, expect

sys.path.insert(0, str(REPO / "tui"))
from budget_tui import cli, controller, rpc  # noqa: E402 (the client from the source tree, by the line above)

CLIENT = "dist-tui"
LABEL = "local.budget.core"
VERSION = re.compile(r"(\S+) ([0-9a-f]{40}|uncommitted)\n")
LISTENS = re.compile(r"is running and listens on 127\.0\.0\.1, port (\d+)\.")
KEY_SUFFIXES = (".pem", ".p12", ".pfx", ".jks", ".keystore", ".key", ".crt", ".cer", ".der")
SCRIPTS = REPO / "scripts"
SAMPLES = sorted((REPO / "samples").glob("*/1-early.csv"))  # one file of each format
# What jdeps finds in the jars, less java.desktop, and what those modules need.
RUNTIME = ["java.base", "java.logging", "java.naming", "java.security.sasl", "java.sql", "java.transaction.xa",
           "java.xml", "jdk.httpserver"]


def mode(path: Path) -> int:
    return stat.S_IMODE(path.stat().st_mode)


def files(folder: Path) -> dict[str, int]:
    """Every file under the folder with its size."""
    return {str(path.relative_to(folder)): path.lstat().st_size for path in folder.rglob("*") if not path.is_dir()}


def digest(file: Path) -> str:
    return hashlib.sha256(file.read_bytes()).hexdigest()


def names(folder: Path) -> list[str]:
    return sorted(entry.name for entry in folder.iterdir()) if folder.exists() else []


def git(*args: str) -> str:
    return subprocess.run(["git", "-C", REPO, *args], capture_output=True, text=True, check=True).stdout


def modified(path: Path) -> int:
    try:
        return path.lstat().st_mtime_ns
    except FileNotFoundError:  # gone since it was listed: a core of the user's at work in its home
        return -1


def users_own() -> dict[Path, dict[str, int]]:
    """What a script writes when it is left to its defaults, and the PKI folder of the user's: every path there
    with its modification time. Names and times only; no file is opened."""
    home = Path.home()
    prefix = install_core.default_prefix()
    agents = install_core.default_agents()
    roots = [install_core.default_home(), home / "budget-secrets", home / ".local" / "share" / "budget-tui",
             home / ".local" / "bin" / "budget", agents / install_core.PLIST,
             *prefix.parent.glob(f"*{prefix.name}*")]
    seen = {root: {str(path): modified(path) for path in (root, *root.rglob("*"))}
            for root in roots if root.exists()}
    # A file with a new name in the folders the defaults write into shows here.
    for folder in (agents, home / ".local", home / ".local" / "bin", home / ".local" / "share"):
        if folder.is_dir():
            seen[folder] = dict.fromkeys(names(folder), 0)
    return seen


class Distribution:
    tmp: Path
    pki: Path
    dist: Path
    program: Path
    built: Path
    prefix: Path
    previous: Path
    home: Path
    config: Path
    log: Path
    agents: Path
    plist: Path
    state: Path
    fake: Path
    claude: Path
    stop: str
    waited: str
    start: str
    heard: int
    process: subprocess.Popen[bytes] | None
    before: tuple[dict[Path, dict[str, int]], str, bool]
    began: float
    took: float
    version: str
    transactions: int

    def __init__(self, tmp: Path) -> None:
        self.tmp = tmp.resolve()  # the launcher finds its own folder with `pwd -P`
        self.pki = self.tmp / "pki"
        self.dist = self.tmp / "dist"
        self.program = self.dist / build_dist.NAME
        self.built = self.tmp / "built"
        self.prefix = self.tmp / "Application Support" / "BudgetCore"  # a space, as in the default
        self.previous = self.prefix.with_name("BudgetCore.previous")
        self.home = self.tmp / "home"
        self.config = self.home / "core.yaml"
        self.log = self.home / "logs" / "core.log"
        self.agents = self.tmp / "LaunchAgents"
        self.plist = self.agents / f"{LABEL}.plist"
        self.state = self.tmp / "launchd"
        self.fake = self.tmp / "launchctl"
        # By its full path, with the Python that runs this: a fake that is missing or broken fails to start,
        # and nothing looks for another launchctl.
        runs = shlex.join([sys.executable, fake_launchctl.__file__, str(self.state)])
        self.fake.write_text(f'#!/bin/sh\nexec {runs} "$@"\n', encoding="utf-8")
        self.fake.chmod(0o700)
        # A claude that is first on the PATH of every script run here, so that none finds the real one. Nothing
        # runs it: no core of this test that names it imports anything.
        self.claude = self.tmp / "bin" / "claude"
        self.claude.parent.mkdir()
        self.claude.write_text("#!/bin/sh\necho 'the stand-in for claude was run' >&2\nexit 97\n", encoding="utf-8")
        self.claude.chmod(0o700)
        domain = f"gui/{os.getuid()}"
        self.stop = shlex.join(["bootout", f"{domain}/{LABEL}"])
        self.waited = shlex.join(["print", f"{domain}/{LABEL}"])
        self.start = shlex.join(["bootstrap", domain, str(self.plist)])
        self.heard = 0
        self.process = None
        self.before = self.outside()
        self.began = time.monotonic()

    def steps(self) -> list[Callable[[], None]]:
        return [self.nothing_is_built_without_good_certificates, self.the_distribution_is_built,
                self.it_does_the_work_with_no_jdk_about, self.an_install_is_refused,
                self.without_launchctl_everything_is_written_and_nothing_started,
                self.it_installs_and_the_core_answers, self.an_upgrade_keeps_the_previous_and_the_home,
                self.an_upgrade_that_does_not_start_says_how_to_go_back, self.it_uninstalls,
                self.nothing_outside_changed]

    def close(self) -> None:
        if self.process is not None and self.process.poll() is None:
            self.process.kill()
            self.process.wait()
        if (installed := self.installed_core()) is not None:
            os.kill(installed, signal.SIGKILL)

    def summary(self) -> str:
        return f"budget-core {self.version}, {self.took:.0f} seconds"

    @staticmethod
    def outside() -> tuple[dict[Path, dict[str, int]], str, bool]:
        return users_own(), git("status", "--porcelain"), (REPO / "dist").exists()

    def settings(self, **changes: str) -> dict[str, str]:
        return {"BUDGET_PKI_DIR": str(self.pki), "BUDGET_DIST_DIR": str(self.dist),
                "BUDGET_LAUNCHCTL": str(self.fake),
                "PATH": f"{self.claude.parent}{os.pathsep}{os.environ["PATH"]}"} | changes

    def expect_refused(self, done: subprocess.CompletedProcess[str], what: str, *words: str) -> None:
        """Exit 2 with one line on standard error that holds each of `words`."""
        expect(done.returncode == 2 and done.stdout == "" and done.stderr.count("\n") == 1
               and all(word in done.stderr for word in words),
               f"{what} was not refused in one line with {" and ".join(map(repr, words))}: exit "
               f"{done.returncode}: {done.stderr.strip()}")

    # ---- build-dist

    def nothing_is_built_without_good_certificates(self) -> None:
        devcore.make_pki(self.pki, CLIENT)
        incomplete = self.tmp / "pki-incomplete"
        shutil.copytree(self.pki, incomplete)
        (incomplete / "server.p12").unlink()
        # Five days from now, less the moment since, is four whole days; a day ago is expired.
        ending, expired = self.tmp / "pki-ending", self.tmp / "pki-expired"
        tool = devcore.build("pki")
        aged = subprocess.run([tool.java, "-cp", tool.classpath, SCRIPTS / "lib" / "AgedPki.java",
                               ending, "5", expired, "-1"], capture_output=True, text=True)
        expect(aged.returncode == 0, f"AgedPki.java exited {aged.returncode}: {aged.stderr.strip()}")

        for folder, words in ((self.tmp / "no-pki", ("does not exist", "BUDGET_PKI_DIR")),
                              (incomplete, ("has no server.p12", "scripts/pki issue-server")),
                              (ending, ("4 whole days left", "scripts/pki issue-server")),
                              (expired, ("expired on", "scripts/pki issue-server"))):
            refused = command(SCRIPTS / "build-dist", **self.settings(BUDGET_PKI_DIR=str(folder)))
            self.expect_refused(refused, f"a build from {folder.name}", str(folder), *words)
            expect(not self.dist.exists(), f"the build refused for {folder.name} left {self.dist.name}/ behind")

    def the_distribution_is_built(self) -> None:
        done = command(SCRIPTS / "build-dist", **self.settings())
        expect(done.returncode == 0, f"build-dist exited {done.returncode}: {done.stderr.strip()}")
        expect(names(self.dist) == [build_dist.NAME], f"{self.dist.name}/ holds more than the distribution")
        expect(names(self.program) == ["VERSION", "bin", "lib", "runtime"]
               and os.access(self.program / "bin" / "budget-core", os.X_OK)
               and os.access(self.program / "runtime" / "bin" / "java", os.X_OK),
               "the distribution is not bin/budget-core, lib/, runtime/ and VERSION")
        expect(mode(self.program) == 0o700, "the distribution, whose jar holds the server's key, is open to others")

        said = VERSION.fullmatch((self.program / "VERSION").read_text(encoding="utf-8"))
        expect(said is not None, "VERSION is not one line with the version and the commit or 'uncommitted'")
        self.version, state = said.groups()
        at = "uncommitted" if self.before[1] else git("rev-parse", "HEAD").strip()
        expect(state == at, f"VERSION says {state} and the working tree is at {at}")

        loose = sorted(name for name in files(self.program) if name.endswith(KEY_SUFFIXES))
        expect(not loose, f"certificates or keys lie in the distribution as files: {", ".join(loose)}")
        server_jar, = (self.program / "lib").glob("server-*.jar")
        with zipfile.ZipFile(server_jar) as jar:
            for name in ("ca.pem", "server.p12"):
                expect(jar.read(f"pki/{name}") == (self.pki / name).read_bytes(),
                       f"the server jar's pki/{name} is not the PKI folder's")
        expect(mode(server_jar) == 0o600, "the jar that holds the server's key is open to others")
        listed = subprocess.run([self.program / "runtime" / "bin" / "java", "--list-modules"],
                                capture_output=True, text=True, env=fake_launchctl.ENVIRONMENT).stdout.split()
        modules = sorted(module.partition("@")[0] for module in listed)
        expect(modules == RUNTIME, f"the runtime holds {", ".join(modules)}, which is not what the server needs")
        # An install removes the distribution it took: each one here gets a copy of this.
        self.program.rename(self.built)

    def built_from(self, state: str) -> None:
        """Puts the distribution where install-core looks for it, as one that was built from `state`."""
        shutil.rmtree(self.dist, ignore_errors=True)
        self.dist.mkdir()
        subprocess.run(["cp", "-cpR", self.built, self.program], check=True)  # -c: a clone, where the disk can
        (self.program / "VERSION").write_text(f"{self.version} {state}\n", encoding="utf-8")

    # ---- a core that runs

    def client(self, port: int) -> rpc.Client:
        """A client with a certificate of the PKI folder the distribution was built from."""
        return rpc.Client(f"https://{devcore.HOST}:{port}/rpc", self.pki / "ca.pem",
                          self.pki / "clients" / f"{CLIENT}.pem", self.pki / "clients" / f"{CLIENT}.key.pem",
                          timeout=10)

    def answers(self, port: int) -> rpc.Client:
        client = self.client(port)
        try:
            hello = client.call("system.hello", {})
        except (rpc.RpcError, rpc.TransportError) as e:
            raise Failure(f"the core does not answer its client: {e}") from e
        expect(hello["core_version"] == self.version, f"system.hello says {hello["core_version"]}")
        return client

    def imports(self, client: rpc.Client, samples: Sequence[Path]) -> None:
        out, err = io.StringIO(), io.StringIO()
        status = cli.main(["import", *map(str, samples)], out, err, lambda: client.call)
        all_in = "State: Accepted" if len(samples) == 1 else f"Files imported: {len(samples)} of {len(samples)}"
        expect(status == 0 and all_in in out.getvalue().splitlines(),
               f"importing {len(samples)} samples ended with status {status} and without the line '{all_in}': "
               f"{err.getvalue().strip()}")

    def rows(self, client: rpc.Client, method: str) -> int:
        """How many rows of data the screen shows when it is asked for with nothing chosen."""
        try:
            screen = client.call(method, {"client": controller.CLIENT})["screen"]
        except (rpc.RpcError, rpc.TransportError) as e:
            raise Failure(f"{method} was not answered: {e}") from e
        return sum(row.get("kind") == "data" for block in screen["blocks"] for row in block.get("rows", []))

    def it_does_the_work_with_no_jdk_about(self) -> None:
        home = self.tmp / "home-of-the-built"
        devcore.write_config(home, 0)
        log = self.tmp / "built.log"
        self.process = fake_launchctl.spawn([self.built / "bin" / "budget-core", "--home", home], log, log)
        version, _, port = install_core.started(log, 0)
        expect(version == self.version, f"the core that started is {version} and VERSION says {self.version}")
        running = subprocess.run(["ps", "-o", "command=", "-p", str(self.process.pid)], capture_output=True,
                                 text=True).stdout
        expect(running.startswith(f"{self.built / "runtime" / "bin" / "java"} "),
               "the core does not run on the distribution's own Java runtime")
        listening = subprocess.run(["lsof", "-a", "-nP", "-iTCP", "-sTCP:LISTEN", "-p", str(self.process.pid)],
                                   capture_output=True, text=True).stdout
        expect(" IPv4 " in listening and " IPv6 " not in listening, "the core does not listen on IPv4 alone")

        # Parsing, the archive, SQLite, classification and the larger screens, on the runtime's eight modules.
        client = self.answers(port)
        expect(len(SAMPLES) == 4, f"samples/ holds {len(SAMPLES)} formats with an early cut, not four")
        self.imports(client, SAMPLES)
        for method in ("screen.transactions", "screen.spending"):
            expect(self.rows(client, method) > 0, f"{method} shows no rows after the import")

        asked = time.monotonic()
        self.process.terminate()
        try:
            status = self.process.wait(devcore.GRACE + 5)
        except subprocess.TimeoutExpired:
            raise Failure(f"the core was still running {devcore.GRACE + 5} seconds after SIGTERM") from None
        took = time.monotonic() - asked
        expect(status == 128 + signal.SIGTERM and took < devcore.GRACE,
               f"the core did not stop in order within its grace after SIGTERM: exit status {status} after "
               f"{took:.1f} seconds")

    # ---- install-core and uninstall-core

    def locations(self) -> list[str | Path]:
        return ["--prefix", self.prefix, "--home", self.home, "--agents-dir", self.agents]

    def install(self, *args: str | Path, **settings: str) -> subprocess.CompletedProcess[str]:
        return command(SCRIPTS / "install-core", *args, **self.settings(**settings))

    def uninstall(self, *args: str | Path) -> subprocess.CompletedProcess[str]:
        return command(SCRIPTS / "uninstall-core", *args, **self.settings())

    def would_run(self, done: subprocess.CompletedProcess[str]) -> list[str]:
        """The launchctl calls a script says it would have made."""
        said = f"would run: {shlex.quote(str(self.fake))} "
        return [line.removeprefix(said) for line in done.stdout.splitlines() if line.startswith(said)]

    def calls(self) -> list[str]:
        """What the fake launchctl was asked since the last look, a run of the same call as one."""
        record = self.state / fake_launchctl.CALLS
        lines = record.read_text(encoding="utf-8").splitlines() if record.exists() else []
        new, self.heard = lines[self.heard:], len(lines)
        return [line for at, line in enumerate(new) if at == 0 or line != new[at - 1]]

    def installed_core(self) -> int | None:
        """The process of the core the fake launchctl started, while it runs."""
        return fake_launchctl.running(self.state, LABEL)

    def an_install_is_refused(self) -> None:
        repository = self.tmp / "repository"
        (repository / ".git").mkdir(parents=True)
        self.built_from("uncommitted")
        agents = ["--agents-dir", self.agents]
        for what, dist, args, words in (
                ("an install with nothing built", self.tmp / "no-dist", self.locations(),
                 ("no distribution", "build-dist")),
                ("an install of uncommitted changes", self.dist, self.locations(),
                 ("uncommitted changes", "--allow-uncommitted")),
                ("a program folder in a git tree", self.dist,
                 ["--allow-uncommitted", "--prefix", repository / "BudgetCore", "--home", self.home, *agents],
                 ("inside the git working tree", "server's key")),
                ("a home in a git tree", self.dist,
                 ["--allow-uncommitted", "--prefix", self.prefix, "--home", repository / "home", *agents],
                 ("inside the git working tree", "budget data")),
                ("a claude that is no program", self.dist,
                 ["--allow-uncommitted", "--claude", self.tmp / "no-claude", *self.locations()],
                 ("--claude", "not a program"))):
            self.expect_refused(self.install(*args, BUDGET_DIST_DIR=str(dist)), what, *words)
            left = [folder.name for folder in (self.prefix.parent, self.home, self.agents) if folder.exists()]
            expect(not left and names(repository) == [".git"] and self.program.exists() and not self.calls(),
                   f"{what} was refused and still wrote or removed something, or ran launchctl")

    def without_launchctl_everything_is_written_and_nothing_started(self) -> None:
        distribution = files(self.program)
        done = self.install("--no-launchctl", "--allow-uncommitted", *self.locations())
        expect(done.returncode == 0, f"install-core exited {done.returncode}: {done.stderr.strip()}")
        expect(self.would_run(done) == [self.start] and not self.calls() and not self.log.exists(),
               f"a first install without launchctl would run {self.would_run(done)}, or ran something")

        expect(names(self.prefix.parent) == ["BudgetCore"],
               "the program folder's own folder holds more than the program folder")
        expect(files(self.prefix) == distribution, "the program folder is not a copy of the distribution")
        expect(mode(self.prefix) == 0o700 and os.access(self.prefix / "bin" / "budget-core", os.X_OK),
               "the program folder is open to others, or its launcher cannot be run")
        expect(not self.dist.exists() and f"Removed {self.program}" in done.stdout,
               "the distribution, which holds the server's key, outlived its install, or its removal was not said")

        expect(names(self.home) == ["core.yaml", "logs"] and not names(self.log.parent),
               "a new home holds more than core.yaml and logs/")
        # The claude on the PATH, which here is the stand-in, is the program the new core.yaml names.
        entry = devcore.assistant(self.claude)
        starter = devcore.STARTER_CONFIG.read_text(encoding="utf-8").splitlines()
        expect(self.config.read_text(encoding="utf-8").splitlines()
               == [entry if line.startswith("# assistant:") else line for line in starter] and entry not in starter
               and f"by running {self.claude}" in done.stdout,
               "core.yaml is not the starter file with the claude on the PATH as its assistant, or that was not said")
        expect((mode(self.home), mode(self.log.parent), mode(self.config)) == (0o700, 0o700, 0o600),
               "the home, its logs/ or its core.yaml is open to others")

        with self.plist.open("rb") as file:
            agent = plistlib.load(file)
        expect(agent == {"Label": "local.budget.core",
                         "ProgramArguments": [str(self.prefix / "bin" / "budget-core"), "--home", str(self.home)],
                         "RunAtLoad": True, "KeepAlive": True, "ExitTimeOut": 40,
                         "StandardOutPath": str(self.log), "StandardErrorPath": str(self.log)},
               f"the agent's file holds {agent}")
        expect(names(self.agents) == [self.plist.name], "the agents folder holds more than the agent's file")

        # The starter file listens on every address, on the port a real core may hold: as the user edits it.
        self.config.unlink()
        devcore.write_config(self.home, 0)
        config = digest(self.config)
        done = self.uninstall("--no-launchctl", *self.locations())
        expect(done.returncode == 0, f"uninstall-core exited {done.returncode}: {done.stderr.strip()}")
        expect(self.would_run(done) == [self.stop] and not self.calls(),
               f"an uninstall without launchctl would run {self.would_run(done)}, or ran something")
        expect(not names(self.prefix.parent) and not names(self.agents) and digest(self.config) == config,
               "the uninstall left a program folder or the agent's file, or changed the home")

    def it_installs_and_the_core_answers(self) -> None:
        self.built_from("0" * 40)
        config = digest(self.config)
        done = self.install(*self.locations())
        client = self.runs(done, "the install", self.start)
        expect(names(self.prefix.parent) == ["BudgetCore"] and not self.dist.exists(),
               "a first install left more than the program folder, or the distribution")
        expect(f"add this line to {self.config}" in done.stdout and devcore.assistant(self.claude) in done.stdout
               and digest(self.config) == config,
               "for a core.yaml that was there, the install did not print the assistant line, or it changed the file")
        # One sample in its database: what an upgrade must keep.
        self.imports(client, SAMPLES[:1])
        self.transactions = self.rows(client, "screen.transactions")
        expect(self.transactions > 0, "the installed core shows no transactions after an import")

    def runs(self, done: subprocess.CompletedProcess[str], what: str, *calls: str) -> rpc.Client:
        """The script succeeded by calling launchctl just so, and the core it says is running answers."""
        expect(done.returncode == 0, f"{what} exited {done.returncode}: {done.stderr.strip()}")
        heard = self.calls()
        expect(heard == list(calls), f"{what} called launchctl with {heard}")
        said = LISTENS.search(done.stdout)
        expect(said is not None and self.installed_core() is not None,
               f"{what} did not say where the core listens, or no core is running: {done.stdout.strip()}")
        return self.answers(int(said[1]))

    def an_upgrade_keeps_the_previous_and_the_home(self) -> None:
        config = digest(self.config)
        other = self.tmp / "bin" / "claude-too"
        shutil.copy(self.claude, other)
        for commit, claude in (("1" * 40, ["--no-claude"]), ("2" * 40, ["--claude", other])):
            was = (self.prefix / "VERSION").read_text(encoding="utf-8")
            before = self.installed_core()
            self.built_from(commit)
            distribution = files(self.program)
            done = self.install(*claude, *self.locations())
            client = self.runs(done, "the upgrade", self.stop, self.waited, self.start)
            expect((devcore.assistant(other) in done.stdout) == (claude[0] == "--claude")
                   and ("assistant" in done.stdout) == (claude[0] == "--claude"),
                   f"an upgrade with {claude[0]} did not print the assistant line for that program and no other")
            expect(not alive(before) and self.installed_core() != before,
                   "the core of the version before was not stopped by the upgrade")
            expect(names(self.prefix.parent) == ["BudgetCore", self.previous.name] and not self.dist.exists(),
                   "an upgrade leaves more than the program folder and the one before it, or the distribution")
            expect((self.prefix / "VERSION").read_text(encoding="utf-8") == f"{self.version} {commit}\n"
                   and (self.previous / "VERSION").read_text(encoding="utf-8") == was,
                   "after an upgrade the program folder is not the new one, or .previous not the one before")
            expect(files(self.prefix) == distribution and mode(self.prefix) == mode(self.previous) == 0o700,
                   "the upgraded program folder is not a copy of the distribution, or is open to others")
            expect(digest(self.config) == config, "an upgrade changed the home's core.yaml")
            shown = self.rows(client, "screen.transactions")
            expect(shown == self.transactions, f"the core showed {self.transactions} transactions before the "
                   f"upgrade and shows {shown} after: the database is not the one it had")

    def an_upgrade_that_does_not_start_says_how_to_go_back(self) -> None:
        good = self.config.read_bytes()
        was = (self.prefix / "VERSION").read_text(encoding="utf-8")
        self.config.write_bytes(good + b"surprise: true\n")
        self.built_from("3" * 40)
        failed = self.install(*self.locations())
        fake = shlex.quote(str(self.fake))
        back = [f"{fake} {self.stop}",
                f"rm -rf {shlex.quote(str(self.prefix))} && mv {shlex.quote(str(self.previous))} "
                f"{shlex.quote(str(self.prefix))}",
                f"{fake} {self.start}"]
        said = failed.stderr.splitlines()
        expect(failed.returncode == 1 and failed.stderr.startswith("install-core: the core did not start.")
               and any(line.startswith("budget-core: ") and "surprise" in line for line in said)
               and [line.strip() for line in said[-3:]] == back,
               f"an upgrade to a core that refuses its core.yaml exited {failed.returncode} without the log's "
               f"line and the three commands that go back: {failed.stderr.strip()}")
        expect(self.calls() == [self.stop, self.waited, self.start] and self.installed_core() is None,
               "the failed upgrade did not stop the old core and try the new one, or a core is running")

        # The three commands as the user would type them, once the file is mended. Unlike launchd, the fake does
        # not keep starting a core that stops, so it has nothing to unload and says so.
        self.config.write_bytes(good)
        offset = install_core.size(self.log)
        for line, status in zip(back, (3, 0, 0)):
            done = subprocess.run(line, shell=True, capture_output=True, text=True, env=steps.env())
            expect(done.returncode == status, f"'{line}' exited {done.returncode}: {done.stderr.strip()}")
        _, _, port = install_core.started(self.log, offset)
        expect((self.prefix / "VERSION").read_text(encoding="utf-8") == was and not self.previous.exists()
               and self.rows(self.answers(port), "screen.transactions") == self.transactions
               and self.calls() == [self.stop, self.start],
               "going back did not leave the version before running on the same database")

    def it_uninstalls(self) -> None:
        other = self.tmp / "not-a-core"
        other.mkdir()
        (other / "notes").write_text("of the user's\n", encoding="utf-8")
        refused = self.uninstall("--prefix", other, "--home", self.home, "--agents-dir", self.agents)
        self.expect_refused(refused, "removing a folder that is no core", "does not hold an installed core")
        expect((other / "notes").exists() and self.plist.exists() and self.installed_core() is not None
               and not self.calls(), "an uninstall that was refused removed or stopped something")

        config = digest(self.config)
        core = self.installed_core()
        done = self.uninstall(*self.locations())
        expect(done.returncode == 0, f"uninstall-core exited {done.returncode}: {done.stderr.strip()}")
        expect(self.calls() == [self.stop, self.waited] and not alive(core),
               "the uninstall did not stop the core and wait until it had gone")
        expect(not names(self.prefix.parent) and not names(self.agents),
               "the uninstall left a program folder or the agent's file")
        expect(digest(self.config) == config and {"archive", "budget.sqlite3", "logs"} < set(names(self.home))
               and str(self.home) in done.stdout and "holds the data" in done.stdout,
               "the uninstall changed the home, or did not say where it is and that it holds the data")

    # ---- and nothing else

    def nothing_outside_changed(self) -> None:
        expect(self.process.poll() is not None and self.installed_core() is None, "a core is still running")
        own, status, dist = self.before
        now, status_now, dist_now = self.outside()
        for root in own.keys() | now.keys():
            was, become = own.get(root, {}), now.get(root, {})
            changed = sum(1 for path in was.keys() | become.keys() if was.get(path) != become.get(path))
            # No names: the folder may be the user's PKI folder or a real core's home.
            expect(not changed, f"{changed} paths in {root} were made, removed or modified during the run. If a "
                   "core of yours or another program was at work there, run this again while it is idle.")
        expect(status_now == status and dist_now == dist,
               "the run changed what git status says of the working tree, or made dist/ in it")
        loose = [name for name in git("ls-files", "--cached", "--others", "-z").split("\0")
                 if name.endswith(KEY_SUFFIXES)]
        expect(not loose, f"{len(loose)} certificate or key files are in the working tree")
        self.took = time.monotonic() - self.began


def main(argv: Sequence[str]) -> int:
    return steps.main("e2e-dist", "The test of the distribution and its install scripts.", Distribution, argv)


if __name__ == "__main__":
    run("e2e-dist", main)
