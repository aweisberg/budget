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

import base64
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from budget_tui import paths
from budget_tui.paths import PathError, Word


class WordsTest(unittest.TestCase):
    """Reading the line, which touches no file."""

    def read(self, line: str) -> list[tuple[str, str]]:
        return [(word.text, word.pattern) for word in paths.words(line)]

    def test_spaces_separate_and_quotes_and_a_backslash_keep_one(self) -> None:
        for line, texts in (("", []), ("  ", []), ("a.csv", ["a.csv"]), (" a.csv   b.csv ", ["a.csv", "b.csv"]),
                            ("'my file.csv' b", ["my file.csv", "b"]), ('"my file.csv" b', ["my file.csv", "b"]),
                            ("my\\ file.csv b", ["my file.csv", "b"]), ("a' 'b\" \"c", ["a b c"]),
                            ("'it''s' \"it's\" it\\'s", ["its", "it's", "it's"]),
                            ('"a \\"b\\" \\\\ \\c"', ['a "b" \\ \\c']), ("'a\\b'", ["a\\b"]), ("''", []),
                            ("a '' \"\"", ["a"])):
            with self.subTest(line):
                self.assertEqual([word.text for word in paths.words(line)], texts)

    def test_only_a_star_or_a_question_mark_left_bare_is_a_pattern(self) -> None:
        self.assertEqual(self.read("2026-*.csv a?.csv"), [("2026-*.csv", "2026-*.csv"), ("a?.csv", "a?.csv")])
        self.assertEqual(self.read("'a*.csv' a\\?.csv \"*\""),
                         [("a*.csv", "a[*].csv"), ("a?.csv", "a[?].csv"), ("*", "[*]")])
        self.assertEqual(self.read("export[1].csv"), [("export[1].csv", "export[[]1].csv")])

    def test_a_tilde_is_home_only_bare_and_at_the_start(self) -> None:
        self.assertEqual([word.home for word in paths.words("~/a ~ '~/a' \\~/a a/~")],
                         [True, True, False, False, False])

    def test_a_quote_or_a_backslash_left_open_is_an_error_that_names_the_word(self) -> None:
        for line, word in (("a 'b c", "b c"), ('"b', "b"), ("b\\", "b"), ("'", "the line")):
            with self.subTest(line), self.assertRaisesRegex(PathError, f"in {word} is not finished"):
                paths.words(line)

    def test_a_path_a_shell_read_is_no_pattern(self) -> None:
        self.assertEqual(paths.literal("~/a *?[1].csv"), Word("~/a *?[1].csv", "~/a [*][?][[]1].csv", False))

    def test_the_last_word_is_what_completion_goes_on_from(self) -> None:
        for line, last in (("", (0, "")), ("a.csv", (0, "a.csv")), ("a.csv b", (6, "b")), ("a.csv ", (6, "")),
                           ("a 'my fi", (2, "my fi")), ("my\\ fi", (0, "my fi")), ("a\\ ", (0, "a "))):
            with self.subTest(line):
                self.assertEqual(paths.last(line), last)

    def test_a_path_written_back_into_the_line_reads_as_itself(self) -> None:
        for path in ("plain.csv", "my file.csv", "it's \"a\" *? \\.csv"):
            with self.subTest(path):
                self.assertEqual(paths.words("x " + paths.quoted(path)), [Word("x", "x", False), paths.literal(path)])


class FilesTest(unittest.TestCase):
    """Finding and reading the files, in an invented home."""

    home: Path

    def setUp(self) -> None:
        self.home = Path(self.enterContext(tempfile.TemporaryDirectory(prefix="budget-tui-paths-"))).resolve()
        self.enterContext(mock.patch.dict(os.environ, {"HOME": str(self.home)}))
        for name in ("march/b card.csv", "march/a.csv", "march/.hidden.csv", "march/old/c.csv", "april.csv",
                     "star*.csv"):
            path = self.home / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(name.encode())

    def found(self, line: str) -> list[str]:
        return [os.path.relpath(path, self.home) for path in paths.files(paths.words(line))]

    def test_a_tilde_a_pattern_and_a_folder(self) -> None:
        for line, names in (("~/april.csv", ["april.csv"]),
                            (f"{self.home}/march/*.csv", ["march/a.csv", "march/b card.csv"]),
                            ("~/march/?.csv ~/april.csv", ["march/a.csv", "april.csv"]),
                            ("~/march", ["march/a.csv", "march/b card.csv"]),
                            ("~/march/", ["march/a.csv", "march/b card.csv"]),
                            ("~/march/.hidden.csv", ["march/.hidden.csv"]),
                            ("~/m*", ["march/a.csv", "march/b card.csv"]),
                            ("~/march/a.csv ~/march ~/march/a.csv", ["march/a.csv", "march/b card.csv"]),
                            ("~/star\\*.csv ~/'march/b card.csv'", ["star*.csv", "march/b card.csv"]),
                            ("", [])):
            with self.subTest(line):
                self.assertEqual(self.found(line), names)

    def test_a_path_that_gives_no_file_is_an_error_that_names_it(self) -> None:
        (self.home / "empty").mkdir()
        for line, named in (("~/april.csv ~/may.csv", "~/may.csv"), ("~/*.txt", "~/*.txt"), ("~/empty", "~/empty"),
                            ("~/march/old/c.csv '~/april.csv'", "~/april.csv"), ("~/st\\?r*", "~/st?r*")):
            with self.subTest(line), self.assertRaises(PathError) as raised:
                self.found(line)
            self.assertEqual(str(raised.exception), f"No file matches {named}.")

    def test_the_files_are_sent_by_name_with_their_bytes(self) -> None:
        self.assertEqual(paths.sent("~/march ~/april.csv"),
                         [{"name": name, "data_b64": base64.b64encode(data).decode()}
                          for name, data in (("a.csv", b"march/a.csv"), ("b card.csv", b"march/b card.csv"),
                                             ("april.csv", b"april.csv"))])
        self.assertEqual(paths.sent(" "), [])

    def test_a_file_that_cannot_be_read_is_an_error_that_names_it(self) -> None:
        gone = self.home / "gone.csv"
        with self.assertRaises(PathError) as raised:
            paths.read([str(self.home / "april.csv"), str(gone)])
        self.assertEqual(str(raised.exception), f"Cannot read {gone}: No such file or directory")

    def test_files_that_are_too_much_for_one_call_are_named_with_their_sizes(self) -> None:
        with mock.patch.object(paths, "MAX_BODY", paths.ROOM + 30), self.assertRaises(PathError) as raised:
            paths.sent("~/march ~/april.csv")
        self.assertEqual(str(raised.exception),
                         "These files are too much for one import: 0.0 MB as they are sent, and the core takes "
                         "0.1 MB in one call. Import fewer at a time: a.csv (0.0 MB), b card.csv (0.0 MB), "
                         "april.csv (0.0 MB).")
        with mock.patch.object(paths, "MAX_BODY", paths.ROOM + 60):
            self.assertEqual(len(paths.sent("~/march ~/april.csv")), 3)


if __name__ == "__main__":
    unittest.main()
