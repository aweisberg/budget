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
import contextlib
import io
import sys
import unittest
from pathlib import Path
from unittest import mock

from budget_tui import __main__ as guard

PACKAGE = Path(guard.__file__).parent


class GuardTest(unittest.TestCase):
    def test_an_old_python_is_refused_in_one_line(self) -> None:
        line = guard.refusal((3, 9), "/opt/old/bin/python3")
        self.assertNotIn("\n", line)
        for words in ("Python 3.15 or newer", "/opt/old/bin/python3 is Python 3.9", "pyenv install 3.15",
                      "pyenv global 3.15", "pyenv local 3.15"):
            self.assertIn(words, line)

    def test_new_enough_pythons_are_not_refused(self) -> None:
        for version in ((3, 15), (3, 16), (4, 0)):
            self.assertIsNone(guard.refusal(version, "python3"))
        self.assertIsNotNone(guard.refusal((3, 14), "python3"))
        self.assertIsNotNone(guard.refusal((2, 7), "python"))

    def test_refusal_exits_2_before_the_client_is_imported(self) -> None:
        err = io.StringIO()
        with (mock.patch.object(sys, "version_info", (3, 9, 6, "final", 0)),
              mock.patch.dict(sys.modules, {"budget_tui.cli": None}), contextlib.redirect_stderr(err)):
            self.assertEqual(guard.main(), 2)
        self.assertEqual(err.getvalue().count("\n"), 1)
        self.assertIn("needs Python 3.15", err.getvalue())

    def test_the_files_an_old_python_reads_first_are_in_old_syntax(self) -> None:
        for name in ("__init__.py", "__main__.py"):
            with self.subTest(name):
                ast.parse((PACKAGE / name).read_text(encoding="utf-8"), feature_version=(3, 7))


if __name__ == "__main__":
    unittest.main()
