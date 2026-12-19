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

"""scripts/install-tui: installs the terminal client for one client certificate (07 §4, 06 §1 Baking).

The install folder holds a copy of tui/budget_tui/, the CA certificate, the client's certificate and key, and
client.json; the launcher runs that copy with the Python this script was started by."""

import argparse
import json
import os
import re
import shlex
import shutil
import sys
import tempfile
import urllib.parse
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path

from common import REPO, Failure, git_tree, pki_folder, run

PACKAGE = REPO / "tui" / "budget_tui"
CLIENT_NAME = re.compile(r"[a-z0-9-]{1,40}")
DEFAULT_PORT = 8443  # what the pki tool takes pki.yaml to mean when it names no port
REFUSED = 2

LAUNCHER = """\
#!/bin/sh
# Written by scripts/install-tui: runs the budget terminal client installed in the folder below.
python={python}
if [ ! -x "$python" ]; then
    echo "budget: the Python this client was installed with, $python, is gone." \\
        "Run scripts/install-tui again to use the current one." >&2
    exit 2
fi
PYTHONPATH={folder}
export PYTHONPATH
exec "$python" -P -m budget_tui "$@"
"""


@dataclass(frozen=True, slots=True)
class Inputs:
    """What pki.yaml says that an install needs."""

    names: list[str]
    port: int
    clients: list[str]


def read_inputs(pki: Path) -> Inputs:
    """Reads the pki.yaml the pki tool accepts: block mappings two deep, lists as `[a, b]` or as `- a` lines,
    `#` comments. The tool is the judge of the file; this only picks out the server's names and port and the
    clients."""
    file = pki / "pki.yaml"
    if not file.is_file():
        raise Failure(f"no pki.yaml in {pki}. Set BUDGET_PKI_DIR to the PKI folder, or make one with "
                      "scripts/pki init.", REFUSED)
    found: dict[str, list[str]] = {}
    top = key = ""
    for raw in file.read_text(encoding="utf-8").splitlines():
        line = re.sub(r"(^|\s)#.*$", "", raw).rstrip()
        entry = line.strip()
        if not entry:
            continue
        if entry.startswith("-"):
            found.setdefault(key, []).append(_scalar(entry[1:]))
            continue
        name, _, value = entry.partition(":")
        if line.startswith(" "):
            key = f"{top}.{name.strip()}"
        else:
            top = key = name.strip()
        value = value.strip()
        if value.startswith("[") and value.endswith("]"):
            found[key] = [_scalar(item) for item in value[1:-1].split(",") if item.strip()]
        elif value:
            found[key] = [_scalar(value)]
    names = found.get("server.names", [])
    port = found.get("server.port", [str(DEFAULT_PORT)])[0]
    if not names or not port.isdecimal():
        raise Failure(f"{file} does not name the core: it needs server.names, and server.port must be a number",
                      REFUSED)
    return Inputs(names, int(port), found.get("clients", []))


def _scalar(text: str) -> str:
    text = text.strip()
    quoted = len(text) >= 2 and text[0] == text[-1] and text[0] in "\"'"
    return text[1:-1] if quoted else text


def certificates(pki: Path, inputs: Inputs, client: str) -> dict[str, Path]:
    """The files to copy, by the name each gets in the install folder. Refuses a client the PKI folder does not
    list and one whose certificate has not been issued."""
    if not CLIENT_NAME.fullmatch(client):
        raise Failure(f"'{client}' is not a client name ([a-z0-9-]{{1,40}})", REFUSED)
    if client not in inputs.clients:
        raise Failure(f"{pki / "pki.yaml"} lists no client '{client}' (it lists: "
                      f"{", ".join(inputs.clients) or "none"}). Add it there, then run "
                      f"scripts/pki issue-client {client}.", REFUSED)
    files = {"ca.pem": pki / "ca.pem", f"{client}.pem": pki / "clients" / f"{client}.pem",
             f"{client}.key.pem": pki / "clients" / f"{client}.key.pem"}
    missing = [str(source) for source in files.values() if not source.is_file()]
    if missing:
        raise Failure(f"missing {", ".join(missing)}. Make the CA with scripts/pki init and the client's "
                      f"certificate with scripts/pki issue-client {client}.", REFUSED)
    return files


def core_url(inputs: Inputs, given: str | None) -> str:
    if given is None:
        return f"https://{inputs.names[0]}:{inputs.port}/rpc"
    parts = urllib.parse.urlsplit(given)
    if parts.scheme != "https" or not parts.hostname:
        raise Failure(f"--url must be an https:// URL, and '{given}' is not", REFUSED)
    return given


def refuse_git_tree(folder: Path) -> None:
    tree = git_tree(folder)
    if tree is not None:
        raise Failure(f"{folder} is inside the git working tree {tree}, and certificates and keys never go into "
                      "a repository. Choose another --prefix.", REFUSED)


def copy(source: Path, target: Path) -> None:
    shutil.copyfile(source, target)
    target.chmod(0o600)


def install(files: dict[str, Path], url: str, folder: Path, bin_folder: Path, python: Path) -> Path:
    """Fills a new folder beside the install folder and then swaps it in, so an upgrade leaves nothing of the
    old version behind and a failure while copying leaves the old version as it was. Returns the launcher."""
    for target in (folder, bin_folder):
        refuse_git_tree(target)
    folder.parent.mkdir(parents=True, exist_ok=True)
    staged = Path(tempfile.mkdtemp(prefix=f".{folder.name}-", dir=folder.parent))  # mode 0700
    try:
        package = staged / PACKAGE.name
        package.mkdir(mode=0o700)
        for module in sorted(PACKAGE.glob("*.py")):
            copy(module, package / module.name)
        for name, source in files.items():
            copy(source, staged / name)
        names = dict(zip(("ca", "cert", "key"), files))
        config = staged / "client.json"
        config.write_text(json.dumps({"url": url, **names}, indent=2) + "\n", encoding="utf-8")
        config.chmod(0o600)

        old = staged.with_name(staged.name + "-old")
        if folder.exists():
            folder.rename(old)
        staged.rename(folder)
        shutil.rmtree(old, ignore_errors=True)
    finally:
        shutil.rmtree(staged, ignore_errors=True)

    bin_folder.mkdir(parents=True, exist_ok=True)
    launcher = bin_folder / "budget"
    written = launcher.with_name(f".budget-{os.getpid()}")
    written.write_text(LAUNCHER.format(python=shlex.quote(str(python)), folder=shlex.quote(str(folder))),
                       encoding="utf-8")
    written.chmod(0o700)
    written.replace(launcher)
    return launcher


def main(argv: Sequence[str]) -> int:
    parser = argparse.ArgumentParser(
        prog="scripts/install-tui", description="Installs the budget terminal client for one client certificate.")
    parser.add_argument("client", metavar="<client name>", help="a client listed in the PKI folder's pki.yaml")
    parser.add_argument("--prefix", metavar="<folder>", type=Path, default=Path.home() / ".local",
                        help="install into <folder>/share/budget-tui and <folder>/bin (default ~/.local)")
    parser.add_argument("--url", metavar="<https URL>",
                        help="the core's URL (default: the first server name and the port in pki.yaml)")
    args = parser.parse_args(argv)

    pki = pki_folder()
    inputs = read_inputs(pki)
    files = certificates(pki, inputs, args.client)
    url = core_url(inputs, args.url)
    prefix = args.prefix.absolute()
    folder, bin_folder = prefix / "share" / "budget-tui", prefix / "bin"
    # sys.executable rather than the path the script was started through: a pyenv shim picks its Python by the
    # current folder and the global setting, and the launcher must go on running the one that was checked.
    launcher = install(files, url, folder, bin_folder, Path(sys.executable))

    print(f"Installed the client for '{args.client}' in {folder}; it talks to the core at {url}.")
    on_path = str(bin_folder) in os.environ.get("PATH", "").split(os.pathsep)
    print(f"Run it as: {"budget" if on_path else launcher}")
    return 0


if __name__ == "__main__":
    run("install-tui", main)
