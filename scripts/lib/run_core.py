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

"""scripts/dev/run-core: a core from the build tree, in the foreground, with throwaway certificates (09 §5)."""

import argparse
import os
import shlex
import shutil
import sys
import tempfile
from collections.abc import Sequence
from pathlib import Path

import devcore
from common import REPO, Failure, finish_undisturbed, git_tree, run, stop_like_ctrl_c

sys.path.insert(0, str(REPO / "tui"))
from budget_tui import rpc  # noqa: E402 (the client from the source tree, found through the line above)


def hello(folder: Path) -> None:
    """Calls the core with the client certificate just made, so what is printed next is known to work."""
    config = rpc.load_config(folder)
    try:
        rpc.Client(config["url"], config["ca"], config["cert"], config["key"]).call("system.hello", {})
    except (rpc.RpcError, rpc.TransportError) as e:
        raise Failure(f"the core started but does not answer: {e}") from e


def run_tui(folder: Path, *args: str) -> str:
    """The command line that runs run-tui from the current folder against the core of `folder`."""
    path = REPO / "scripts" / "dev" / "run-tui"
    if path.is_relative_to(Path.cwd()):
        path = path.relative_to(Path.cwd())
    chosen = ["--dir", str(folder)] if len(devcore.running()) > 1 else []
    return " ".join([shlex.quote(str(path)), *map(shlex.quote, chosen), *args])


def said(core: devcore.Core, folder: Path, home: Path, kept: bool, own: devcore.Certificates | None, lan: bool,
         fixed: bool, claude: Path | None) -> str:
    """What run-core prints once its core answers."""
    pki = f"{own.folder}  (yours: nothing in it is changed)" if own else f"{folder / devcore.PKI_FOLDER}  (temporary)"
    return "\n".join([f"budget-core {core.version} is running at {core.url}",
                      f"  home          {home}{"" if kept else "  (temporary)"}",
                      f"  certificates  {pki}",
                      f"  Claude        {claude or "not set up  (--claude, or BUDGET_CLAUDE=<program>)"}",
                      *(own.for_safari(core.port, fixed) if own is not None and lan else []),
                      f"Open the client:  {run_tui(folder)}",
                      f"Import files:     {run_tui(folder, "import", "FILE...")}",
                      f"Ctrl-C stops the core and removes {folder}."])


def main(argv: Sequence[str]) -> int:
    parser = argparse.ArgumentParser(
        prog="scripts/dev/run-core",
        description="Runs a core from the build tree until Ctrl-C: on loopback with throwaway certificates, or "
                    "with --pki with certificates of yours, and with --lan on the home network.")
    parser.add_argument("--port", type=int, default=0, help="the port to listen on (default: a free one)")
    parser.add_argument("--home", metavar="<folder>", type=Path,
                        help="keep the data in this folder, which is not removed, instead of a temporary one")
    parser.add_argument("--claude", action="store_true",
                        help="have the core ask Claude after an import, by running the claude on the PATH; "
                             "BUDGET_CLAUDE=<program> names another program, with or without this")
    parser.add_argument("--pki", metavar="<folder>", type=Path,
                        help="use the certificates of this PKI folder, as scripts/pki made it, instead of "
                             "throwaway ones; nothing in it is changed. Needs --client")
    parser.add_argument("--client", metavar="<name>",
                        help="with --pki: the client certificate of that folder that run-tui uses")
    parser.add_argument("--lan", action="store_true",
                        help="with --pki: listen on every address of this Mac instead of 127.0.0.1, so that "
                             "another device on the home network reaches the core")
    args = parser.parse_args(argv)
    if not 0 <= args.port <= 65535:
        raise Failure(f"--port must be from 0 to 65535, and {args.port} is not", 2)
    if args.lan and args.pki is None:
        raise Failure(f"--lan needs --pki <folder>: the throwaway certificates name the core {devcore.HOST} and "
                      "nothing else, and no other device reaches this Mac by that name.", 2)
    if args.client is not None and args.pki is None:
        raise Failure("--client names a client certificate of the folder --pki gives; without --pki the client "
                      f"is {devcore.CLIENT}.", 2)
    named = os.environ.get("BUDGET_CLAUDE")
    claude = devcore.claude_program(named) if named or args.claude else None
    if claude is None and named:
        raise Failure(f"BUDGET_CLAUDE names {named}, which is not a program that can be run", 2)
    if claude is None and args.claude:
        raise Failure("--claude: there is no claude on the PATH. Name the program with BUDGET_CLAUDE=<program>.", 2)
    kept = args.home.absolute() if args.home else None
    if kept is not None and (tree := git_tree(kept)) is not None:
        raise Failure(f"{kept} is inside the git working tree {tree}, and budget data never goes into a "
                      "repository. Choose another --home.", 2)
    own = devcore.certificates(args.pki.absolute(), args.client, args.lan) if args.pki else None

    stop_like_ctrl_c()
    folder: Path | None = None
    core: devcore.Core | None = None
    listening: Path | None = None  # the home whose core.yaml says to listen beyond loopback, while the core runs
    try:
        folder = Path(tempfile.mkdtemp(prefix=devcore.FOLDER_PREFIX))
        home = kept or folder / "home"
        # First: it refuses a home that is not a development core's.
        devcore.write_config(home, args.port, claude, devcore.EVERYWHERE if args.lan else devcore.LOOPBACK)
        listening = home if args.lan else None
        build = devcore.build()
        if own is None:
            devcore.make_pki(folder / devcore.PKI_FOLDER, devcore.CLIENT)
            core = devcore.start(build, home, folder / devcore.PKI_FOLDER)
            devcore.write_state(folder, core)
        else:
            core = devcore.start(build, home, own.folder, name=own.name)
            devcore.write_state(folder, core, own.folder, own.client)
        hello(folder)
        print(said(core, folder, home, kept is not None, own, args.lan, args.port != 0, claude), flush=True)
        status = core.process.wait()
        print(f"run-core: the core stopped by itself (exit status {status})", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        return 0
    finally:
        finish_undisturbed()
        if core is not None:
            core.stop()
        if listening is not None:
            devcore.rest_on_loopback(listening)  # the rule for homes (devcore.write_config)
        if folder is not None:
            shutil.rmtree(folder, ignore_errors=True)


if __name__ == "__main__":
    run("run-core", main)
