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

"""scripts/build-dist: the core as a folder that runs by itself (09 §5), with the CA certificate and the server's
certificate and key in its jar (06 §1, Baking).

The two files go from the PKI folder straight into the copy of the server jar in the new folder. They are never
a file anywhere else, and never in a source folder."""

import argparse
import contextlib
import re
import shutil
import subprocess
import tempfile
import zipfile
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path

import devcore
from common import REPO, Failure, dist_folder, pki_folder, run

NAME = "budget-core"
VERSION_FILE = "VERSION"
LAUNCHER = Path("bin") / NAME
UNCOMMITTED = "uncommitted"
BAKED = ("ca.pem", "server.p12")
MIN_DAYS = 7
SERVER_LINE = re.compile(r"^server\.pem\s.* not after (\S+)\s+(?:(\d+) days left|expired)$", re.MULTILINE)
# jackson-databind names java.beans, which it looks for and does without (its module requires java.desktop
# "static"). The runtime is a third smaller without it.
NOT_NEEDED = {"java.desktop"}
REFUSED = 2

LAUNCHER_TEXT = """\
#!/bin/sh
# Written by scripts/build-dist: starts the core with the Java runtime beside it.
# Usage: budget-core [--home <folder>]   (the home defaults to $BUDGET_HOME, else ~/Budget)
here=$(cd "$(dirname "$0")/.." && pwd -P) || exit 2
exec "$here/runtime/bin/java" --enable-native-access=ALL-UNNAMED -cp "$here/lib/*" budget.server.Main "$@"
"""


@dataclass(frozen=True, slots=True)
class Built:
    version: str
    modules: list[str]


def certificate_end(pki: Path) -> str:
    """Refuses a PKI folder that cannot be baked; else the day its server certificate ends."""
    if not pki.is_dir():
        raise Failure(f"the PKI folder {pki} does not exist. Set BUDGET_PKI_DIR to the PKI folder, or make one "
                      "with scripts/pki init.", REFUSED)
    missing = [name for name in (*BAKED, "server.pem") if not (pki / name).is_file()]
    if missing:
        raise Failure(f"{pki} has no {", ".join(missing)}. Make the CA with scripts/pki init and the server's "
                      "certificate with scripts/pki issue-server.", REFUSED)
    shown = subprocess.run([REPO / "scripts" / "pki", "--dir", pki, "show"], capture_output=True, text=True)
    found = SERVER_LINE.search(shown.stdout) if shown.returncode == 0 else None
    if found is None:
        raise Failure(f"scripts/pki show did not show the server certificate in {pki}: "
                      f"{shown.stderr.strip() or shown.stdout.strip()}", REFUSED)
    end, days = found.groups()
    if days is None:
        raise Failure(f"the server certificate in {pki} expired on {end}. Renew it with scripts/pki "
                      "issue-server.", REFUSED)
    if int(days) < MIN_DAYS:
        raise Failure(f"the server certificate in {pki} has {days} whole days left (it ends on {end}), and a "
                      f"core is not built with fewer than {MIN_DAYS}. Renew it with scripts/pki issue-server.",
                      REFUSED)
    return end


def commit() -> str:
    """The commit the working tree is at, or "uncommitted" when it holds anything git has not."""
    def git(*args: str) -> str:
        done = subprocess.run(["git", "-C", REPO, *args], capture_output=True, text=True)
        if done.returncode != 0:
            raise Failure(f"git {args[0]} failed: {done.stderr.strip()}")
        return done.stdout.strip()

    return UNCOMMITTED if git("status", "--porcelain") else git("rev-parse", "HEAD")


def tool(name: str, *args: str | Path) -> str:
    """Runs one of the JDK's tools and gives what it printed."""
    done = subprocess.run([devcore.java_home() / "bin" / name, *args], capture_output=True, text=True)
    if done.returncode != 0:
        raise Failure(f"{name} failed: {(done.stderr or done.stdout).strip()}")
    return done.stdout


def refuse_jdk_that_cannot_link() -> None:
    java_home = devcore.java_home()
    if not (java_home / "jmods").is_dir() and "run-time image enabled" not in tool("jlink", "--help"):
        raise Failure(f"the JDK at {java_home} cannot make a Java runtime: jlink needs its jmods folder, and it "
                      "has none. Install a JDK 25 that has one, such as Oracle's, so that /usr/libexec/java_home "
                      "-v 25 finds it.", REFUSED)


def build(pki: Path, folder: Path) -> Built:
    """Fills `folder`, which is new and empty: lib/ with the jars, runtime/ with the Java they need, and the
    launcher. A clean build, so the jars hold what the sources say and nothing an earlier build left."""
    needs = devcore.maven("server", "clean", "package", "-Dmaven.test.skip=true")
    own, = (REPO / "server" / "target").glob("server-*.jar")
    lib = folder / "lib"
    lib.mkdir()
    for jar in (own, *needs):
        shutil.copyfile(jar, lib / jar.name)
    baked = lib / own.name
    baked.chmod(0o600)
    with zipfile.ZipFile(baked, "a") as jar:
        for name in BAKED:
            jar.write(pki / name, f"pki/{name}")

    feature = tool("java", "--version").split()[1].partition(".")[0]
    found = tool("jdeps", "--print-module-deps", "--ignore-missing-deps", "--multi-release", feature,
                 *sorted(lib.glob("*.jar")))
    modules = sorted(set(found.strip().split(",")) - NOT_NEEDED)
    tool("jlink", "--add-modules", ",".join(modules), "--no-header-files", "--no-man-pages", "--strip-debug",
         "--output", folder / "runtime")

    launcher = folder / LAUNCHER
    launcher.parent.mkdir()
    launcher.write_text(LAUNCHER_TEXT, encoding="utf-8")
    launcher.chmod(0o755)
    # Asked of the new folder itself, so a runtime that cannot start the core stops the build here.
    said = subprocess.run([launcher, "--version"], capture_output=True, text=True)
    if said.returncode != 0 or not said.stdout.startswith(f"{NAME} "):
        raise Failure(f"what was built does not run: {launcher.name} --version exited {said.returncode}: "
                      f"{(said.stderr or said.stdout).strip()}")
    return Built(said.stdout.split()[1], modules)


def main(argv: Sequence[str]) -> int:
    argparse.ArgumentParser(
        prog="scripts/build-dist",
        description="Builds the core, with its own Java runtime and its certificates, into dist/budget-core.",
    ).parse_args(argv)

    pki = pki_folder()
    end = certificate_end(pki)
    refuse_jdk_that_cannot_link()
    state = commit()

    dist = dist_folder()
    target = dist / NAME
    dist.mkdir(parents=True, exist_ok=True)
    try:
        staged = Path(tempfile.mkdtemp(prefix=f".{NAME}-", dir=dist))  # mode 0700: the jar holds the server's key
        try:
            built = build(pki, staged)
            (staged / VERSION_FILE).write_text(f"{built.version} {state}\n", encoding="utf-8")
            if target.exists():
                shutil.rmtree(target)
            staged.rename(target)
        finally:
            shutil.rmtree(staged, ignore_errors=True)
    finally:
        with contextlib.suppress(OSError):
            dist.rmdir()  # only when nothing was built into it

    source = "uncommitted changes" if state == UNCOMMITTED else f"commit {state[:12]}"
    print(f"Built {target}: {NAME} {built.version} from {source}.\n"
          f"  Java runtime  {", ".join(built.modules)}\n"
          f"  certificates  from {pki}; the server's ends {end}\n"
          "Install it on this Mac with scripts/install-core.")
    return 0


if __name__ == "__main__":
    run("build-dist", main)
