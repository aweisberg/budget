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

"""scripts/install-tui run the way the user runs it, into a temporary prefix from a temporary PKI folder."""

import json
import os
import shutil
import socket
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from tests import support
from tests.support import REPO

PACKAGE = REPO / "tui" / "budget_tui"
CLIENT = "tui-test"
UNISSUED = "tui-unissued"
OWN_SETTINGS = ("BUDGET_PKI_DIR", "BUDGET_TUI_HOME", "PYTHONPATH")


def unused_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def mode(path: Path) -> int:
    return stat.S_IMODE(path.stat().st_mode)


def tree(folder: Path) -> set[str]:
    """Every file and folder under `folder`, relative to it, apart from what Python caches when the client runs."""
    return {str(path.relative_to(folder)) for path in folder.rglob("*") if "__pycache__" not in path.parts}


class InstallTest(unittest.TestCase):
    pki: Path
    port: int
    tmp: Path
    prefix: Path
    folder: Path
    launcher: Path

    @classmethod
    def setUpClass(cls) -> None:
        made = Path(cls.enterClassContext(tempfile.TemporaryDirectory(prefix="budget-tui-install-")))
        cls.pki = made / "pki"
        cls.port = unused_port()
        shutil.copytree(support.pki().folder, cls.pki)
        (cls.pki / "pki.yaml").write_text(
            "# both list forms, and a name the client must not pick\n"
            "server:\n"
            "  names:\n"
            "    - localhost   # the first name is the one an install uses\n"
            "    - budget-box.local\n"
            f"  port: {cls.port}\n"
            f"clients: [{CLIENT}, '{UNISSUED}']\n", encoding="utf-8")

    def setUp(self) -> None:
        self.tmp = Path(self.enterContext(tempfile.TemporaryDirectory(prefix="budget-tui-install-"))).resolve()
        self.prefix = self.tmp / "prefix"
        self.folder = self.prefix / "share" / "budget-tui"
        self.launcher = self.prefix / "bin" / "budget"

    def env(self, **changes: str) -> dict[str, str]:
        """The environment without the settings the script and the client read, then with `changes`."""
        env = {key: value for key, value in os.environ.items() if key not in OWN_SETTINGS}
        return env | {"BUDGET_PYTHON": sys.executable, "BUDGET_PKI_DIR": str(self.pki)} | changes

    def install(self, *args: str, **env: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run([REPO / "scripts" / "install-tui", *args], capture_output=True, text=True,
                              env=self.env(**env))

    def installed(self, *args: str) -> None:
        done = self.install(CLIENT, "--prefix", str(self.prefix), *args)
        self.assertEqual((done.returncode, done.stderr), (0, ""))

    def assert_refused(self, done: subprocess.CompletedProcess[str], *words: str) -> None:
        """Exit 2 with one line that holds each of `words`, and nothing installed."""
        self.assertEqual(done.returncode, 2, done.stderr)
        self.assertEqual(done.stderr.count("\n"), 1, done.stderr)
        for word in words:
            self.assertIn(word, done.stderr)
        self.assertEqual(done.stdout, "")
        self.assertFalse(self.prefix.exists())

    def test_installs_the_client_its_certificates_and_the_launcher(self) -> None:
        done = self.install(CLIENT, "--prefix", str(self.prefix))
        self.assertEqual((done.returncode, done.stderr), (0, ""))
        self.assertIn(str(self.folder), done.stdout)
        self.assertIn(str(self.launcher), done.stdout)

        modules = {module.name for module in PACKAGE.glob("*.py")}
        self.assertIn("__main__.py", modules)
        certificates = {"ca.pem": self.pki / "ca.pem", f"{CLIENT}.pem": self.pki / "clients" / f"{CLIENT}.pem",
                        f"{CLIENT}.key.pem": self.pki / "clients" / f"{CLIENT}.key.pem"}
        self.assertEqual(tree(self.folder), {"client.json", "budget_tui", *certificates,
                                             *(f"budget_tui/{name}" for name in modules)})
        for name in modules:
            self.assertEqual((self.folder / "budget_tui" / name).read_bytes(), (PACKAGE / name).read_bytes(), name)
        for name, source in certificates.items():
            self.assertEqual((self.folder / name).read_bytes(), source.read_bytes(), name)
        self.assertEqual(json.loads((self.folder / "client.json").read_text(encoding="utf-8")),
                         {"url": f"https://localhost:{self.port}/rpc", "ca": "ca.pem", "cert": f"{CLIENT}.pem",
                          "key": f"{CLIENT}.key.pem"})

        for path in (self.folder, *self.folder.rglob("*")):
            self.assertEqual(mode(path), 0o700 if path.is_dir() else 0o600, path)
        self.assertEqual(mode(self.launcher), 0o700)
        self.assertEqual(tree(self.prefix / "bin"), {"budget"})
        self.assertEqual([path.name for path in (self.prefix / "share").iterdir()], ["budget-tui"])
        self.assertIn(sys.executable, self.launcher.read_text(encoding="utf-8"))

    def test_the_launcher_runs_the_installed_copy(self) -> None:
        self.installed()
        elsewhere = self.tmp / "elsewhere"
        decoy = elsewhere / "budget_tui"
        decoy.mkdir(parents=True)
        (decoy / "__init__.py").write_text("raise SystemExit('the launcher ran a budget_tui from the current folder')")
        done = subprocess.run([self.launcher, "--version"], capture_output=True, text=True, cwd=elsewhere,
                              env=self.env(PYTHONPATH=str(elsewhere)))
        self.assertEqual((done.returncode, done.stderr), (0, ""))
        version, protocol, core = done.stdout.splitlines()
        self.assertStartsWith(version, "budget-tui ")
        self.assertEqual(protocol, "protocol 1")
        self.assertStartsWith(core, f"core not reachable: could not connect to https://localhost:{self.port}/rpc "
                                    f"with client certificate {CLIENT}.pem: connection refused")

    def test_a_second_run_upgrades_in_place(self) -> None:
        self.installed()
        before = tree(self.prefix)
        (self.folder / "budget_tui" / "removed_since.py").write_text("")
        (self.folder / "budget_tui" / "cli.py").write_text("raise SystemExit('the old version')")
        (self.folder / "tui-before.pem").write_text("")
        self.launcher.write_text("#!/bin/sh\nexit 9\n")

        self.installed("--url", "https://budget-box.local:9000/rpc")
        self.assertEqual(tree(self.prefix), before)
        self.assertEqual((self.folder / "budget_tui" / "cli.py").read_bytes(), (PACKAGE / "cli.py").read_bytes())
        self.assertEqual(json.loads((self.folder / "client.json").read_text(encoding="utf-8"))["url"],
                         "https://budget-box.local:9000/rpc")
        for path in (self.folder, *self.folder.rglob("*")):
            self.assertEqual(mode(path), 0o700 if path.is_dir() else 0o600, path)
        self.assertEqual(mode(self.launcher), 0o700)
        self.assertIn("budget_tui", self.launcher.read_text(encoding="utf-8"))

    def test_defaults_to_the_home_folder(self) -> None:
        home = self.tmp / "home"
        shutil.copytree(self.pki, home / "budget-secrets" / "pki")
        env = self.env(HOME=str(home))
        del env["BUDGET_PKI_DIR"]
        done = subprocess.run([REPO / "scripts" / "install-tui", CLIENT], capture_output=True, text=True, env=env)
        self.assertEqual((done.returncode, done.stderr), (0, ""))
        self.assertTrue((home / ".local" / "share" / "budget-tui" / "client.json").is_file())
        self.assertTrue((home / ".local" / "share" / "budget-tui" / f"{CLIENT}.key.pem").is_file())
        self.assertEqual(mode(home / ".local" / "bin" / "budget"), 0o700)
        self.assertFalse(self.prefix.exists())

    def test_refuses_a_client_the_pki_folder_does_not_list(self) -> None:
        self.assert_refused(self.install("tui-nobody", "--prefix", str(self.prefix)),
                            "install-tui: ", "lists no client 'tui-nobody'", f"{CLIENT}, {UNISSUED}")
        self.assert_refused(self.install("Not_A_Name", "--prefix", str(self.prefix)),
                            "install-tui: ", "'Not_A_Name' is not a client name")

    def test_refuses_a_client_without_a_certificate(self) -> None:
        self.assert_refused(self.install(UNISSUED, "--prefix", str(self.prefix)), "install-tui: missing ",
                            str(self.pki / "clients" / f"{UNISSUED}.pem"),
                            str(self.pki / "clients" / f"{UNISSUED}.key.pem"),
                            f"scripts/pki issue-client {UNISSUED}")

    def test_refuses_a_missing_pki_folder(self) -> None:
        nowhere = self.tmp / "no-pki"
        self.assert_refused(self.install(CLIENT, "--prefix", str(self.prefix), BUDGET_PKI_DIR=str(nowhere)),
                            f"install-tui: no pki.yaml in {nowhere}", "BUDGET_PKI_DIR")

    def test_refuses_a_url_that_is_not_https(self) -> None:
        self.assert_refused(self.install(CLIENT, "--prefix", str(self.prefix), "--url", "http://localhost:8443/rpc"),
                            "install-tui: --url must be an https:// URL")

    def test_refuses_an_install_folder_inside_a_git_tree(self) -> None:
        repository = self.tmp / "repository"
        (repository / ".git").mkdir(parents=True)
        (repository / "tools").mkdir()
        linked = self.tmp / "linked"
        linked.symlink_to(repository / "tools")
        for prefix in (repository / "tools" / "prefix", linked / "prefix"):
            with self.subTest(prefix=prefix):
                self.assert_refused(self.install(CLIENT, "--prefix", str(prefix)), "install-tui: ",
                                    f"inside the git working tree {repository}")
        self.assertEqual(tree(repository), {".git", "tools"})

    def test_refuses_a_python_older_than_the_client_needs(self) -> None:
        done = self.install(CLIENT, "--prefix", str(self.prefix), BUDGET_PYTHON="/usr/bin/python3")
        self.assert_refused(done, "The terminal client needs Python 3.15 or newer with TLS 1.3, but ",
                            "/usr/bin/python3")

    def test_usage(self) -> None:
        done = self.install()
        self.assertEqual(done.returncode, 2)
        self.assertIn("usage: scripts/install-tui", done.stderr)
        self.assertFalse(self.prefix.exists())


if __name__ == "__main__":
    unittest.main()
