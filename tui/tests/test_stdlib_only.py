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

import ast
import sys
import unittest
from collections.abc import Iterator
from pathlib import Path

PACKAGE = Path(__file__).resolve().parent.parent / "budget_tui"
STDLIB = sys.stdlib_module_names


def top_level_imports(source: str) -> Iterator[str]:
    """The top-level package of every absolute import in the source, lazy imports included."""
    for node in ast.walk(ast.parse(source)):
        match node:
            case ast.Import(names=names):
                yield from (alias.name.split(".")[0] for alias in names)
            case ast.ImportFrom(module=str(module), level=0):
                yield module.split(".")[0]


def violations(package: Path) -> list[str]:
    return [f"{path.relative_to(package.parent)} imports {name}"
            for path in sorted(package.rglob("*.py"))
            for name in top_level_imports(path.read_text(encoding="utf-8"))
            if name not in STDLIB and name != "budget_tui"]


class StdlibOnlyTest(unittest.TestCase):
    def test_package_imports_only_stdlib(self) -> None:
        self.assertEqual(violations(PACKAGE), [])

    def test_detects_third_party_import(self) -> None:
        names = list(top_level_imports("import os\nfrom requests import get\nfrom . import rpc\n"))
        self.assertEqual(names, ["os", "requests"])
        self.assertEqual(list(top_level_imports("lazy import requests\nlazy from yaml import load\n")),
                         ["requests", "yaml"])
        self.assertNotIn("requests", STDLIB)


if __name__ == "__main__":
    unittest.main()
