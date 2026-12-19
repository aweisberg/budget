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

"""The files a `files` field names (05 §6): one line of paths separated by spaces.

A single or a double quote keeps what is in it as it is, and a backslash the character after it, so a path may hold
a space. Outside them `*` and `?` match as in a shell, and a `~` that begins a path is the home folder. A folder
stands for the regular files directly in it that are not hidden. Reading the line into words touches nothing;
finding the files and reading them does."""

import base64
import glob
import os
from collections.abc import Iterable, Iterator
from dataclasses import dataclass

from budget_tui.protocol import FileValue

# A body over this is refused by the core with HTTP 413 (05 §2).
MAX_BODY = 32 * 1024 * 1024
# What the request is beyond its files' data: the envelope, the client, and each file's name and punctuation.
ROOM = 64 * 1024
WILD = "*?"
MEGABYTE = 1024 * 1024


class PathError(Exception):
    """A line that names no files to send: its text is what the field says."""


@dataclass(frozen=True, slots=True)
class Word:
    """One path of the line. `text` is the path as it reads without its quotes. `pattern` is the same for glob:
    only a `*` or a `?` that was neither quoted nor escaped matches anything but itself. `home` says that it
    begins with a `~` that was neither."""
    text: str
    pattern: str
    home: bool


def literal(path: str) -> Word:
    """A path that a shell has already read: nothing in it is a pattern."""
    return Word(path, glob.escape(path), False)


def _scan(line: str) -> Iterator[tuple[int, int, list[tuple[str, bool]], bool]]:
    """Each word of the line: where it starts and ends, its characters, each with whether it was quoted or
    escaped, and whether the line ends before the word does, inside a quote or after a backslash."""
    word: list[tuple[str, bool]] | None = None
    start, quote, at = 0, "", 0
    while at < len(line):
        ch = line[at]
        following = line[at + 1:at + 2]
        if quote:
            if ch == quote:
                quote = ""
            elif ch == "\\" and quote == '"' and following and following in '"\\':
                word.append((following, True))
                at += 1
            else:
                word.append((ch, True))
        elif ch.isspace():
            if word is not None:
                yield start, at, word, False
                word = None
        else:
            if word is None:
                word, start = [], at
            if ch in "'\"":
                quote = ch
            elif ch != "\\":
                word.append((ch, False))
            elif following:
                word.append((following, True))
                at += 1
            else:
                quote = ch
        at += 1
    if word is not None:
        yield start, len(line), word, bool(quote)


def words(line: str) -> list[Word]:
    """The paths of the line, in order; a pair of quotes with nothing in it is none. Raises PathError for a quote
    that is not closed."""
    out: list[Word] = []
    for _, _, chars, unfinished in _scan(line):
        text = "".join(ch for ch, _ in chars)
        if unfinished:
            raise PathError(f"A quote or a backslash in {text or "the line"} is not finished.")
        if text:
            out.append(Word(text, "".join(ch if ch in WILD and not kept else glob.escape(ch) for ch, kept in chars),
                            chars[:1] == [("~", False)]))
    return out


def last(line: str) -> tuple[int, str]:
    """Where the last word of the line starts and how it reads without its quotes, for completing it: the word
    the line ends in, or an empty one at its end when it ends in a space. A quote left open still holds it."""
    *_, (start, end, chars, _) = [(len(line), len(line), [], False), *_scan(line)]
    return (start, "".join(ch for ch, _ in chars)) if end == len(line) else (len(line), "")


def quoted(path: str) -> str:
    """The path as a word of the line that reads as itself."""
    return "".join("\\" + ch if ch.isspace() or ch in "'\"\\" + WILD else ch for ch in path)


def files(named: Iterable[Word]) -> list[str]:
    """The files the words name, each once, in the order named: what a word matches by name, and of a folder
    among them its files. Raises PathError, naming the word, for one that gives no file."""
    out: dict[str, None] = {}
    for word in named:
        pattern = word.pattern
        if word.home:
            head, slash, rest = pattern.partition(os.sep)
            pattern = glob.escape(os.path.expanduser(head)) + slash + rest
        try:
            found = [file for match in sorted(glob.glob(pattern)) for file in _within(match)]
        except OSError as e:
            raise PathError(f"Cannot read {word.text}: {e.strerror or e}") from e
        if not found:
            raise PathError(f"No file matches {word.text}.")
        out |= dict.fromkeys(found)
    return list(out)


def _within(path: str) -> list[str]:
    """The file itself, or of a folder the regular files directly in it that are not hidden, by name."""
    if not os.path.isdir(path):
        return [path]
    inside = (os.path.join(path, name) for name in sorted(os.listdir(path)) if not name.startswith("."))
    return [file for file in inside if os.path.isfile(file)]


def read(paths: Iterable[str]) -> list[FileValue]:
    """The files as a `files` field sends them. Raises PathError for one that cannot be read, naming it, and for
    files that are together more than the core takes in one call, naming them with their sizes."""
    values: list[FileValue] = []
    sizes: list[str] = []
    for path in paths:
        try:
            with open(path, "rb") as f:
                data = f.read()
        except OSError as e:
            raise PathError(f"Cannot read {path}: {e.strerror or e}") from e
        values.append(FileValue(name=os.path.basename(path), data_b64=base64.b64encode(data).decode("ascii")))
        sizes.append(f"{values[-1]["name"]} ({megabytes(len(data))})")
    if (sent := sum(len(value["data_b64"]) for value in values)) > MAX_BODY - ROOM:
        raise PathError(f"These files are too much for one import: {megabytes(sent)} as they are sent, and the "
                        f"core takes {megabytes(MAX_BODY)} in one call. Import fewer at a time: "
                        f"{", ".join(sizes)}.")
    return values


def megabytes(size: int) -> str:
    return f"{size / MEGABYTE:.1f} MB"


def sent(line: str) -> list[FileValue]:
    """What a `files` field with this line sends; nothing for an empty line."""
    return read(files(words(line)))
