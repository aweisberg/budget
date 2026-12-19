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

"""A stand-in for the claude program, for scripts/e2e. No test runs the real one.

Run as the core runs claude, with a folder of the test's before the arguments. It refuses, with the reason in
refused.txt and exit status 64, unless it is run as 06 §6 says: with the flags, a model and an effort the
program takes among them, in an empty working folder, and
with no digit on standard input outside a date, an amount, the numbers the core gave its lines and the words
that are Claude's own or the user's (what was looked for, a question, an answer). Then it keeps its process
id, its working folder and the model and the effort it was run with as run.json, and what it was sent as
prompt.txt, and answers: with exit status 3 when
the folder holds `fails`, and otherwise with answer.json, which it waits for and takes, so that every run
needs an answer of its own. What it says when it refuses holds nothing it was sent."""

import json
import os
import sys
import time
from collections.abc import Iterator, Sequence
from pathlib import Path

FLAGS = ["-p", "--output-format", "json", "--tools", "", "--strict-mcp-config", "--no-session-persistence"]
EFFORTS = ("low", "medium", "high", "xhigh", "max")
ANSWER, FAILS, PROMPT, REFUSED, RUN = "answer.json", "fails", "prompt.txt", "refused.txt", "run.json"
WAIT = 60  # seconds for the test to leave an answer
UNMASKED = ("date", "amount", "decided", "named", "looked_for", "question", "answer")


def texts(value: object, key: str | None = None) -> Iterator[str]:
    """Every text of a line of the prompt that the mask is to have been through."""
    match value:
        case str() if key not in UNMASKED:
            yield value
        case dict():
            for name, inner in value.items():
                yield from texts(inner, name)
        case list():
            for inner in value:
                yield from texts(inner, key)


def wrong(args: Sequence[str], prompt: str) -> str | None:
    """What is wrong with how it was run, or None."""
    match args:
        case [*flags, "--json-schema", schema, "--system-prompt", system, "--model", model, "--effort", effort] if (
                flags == FLAGS and system.strip() and model.strip() and effort in EFFORTS):
            try:
                json.loads(schema)
            except ValueError:
                return "the schema is not JSON"
        case _:
            return f"it was run with {list(args)}"
    if os.listdir("."):
        return f"its working folder holds {sorted(os.listdir("."))}"
    for number, line in enumerate(prompt.splitlines(), start=1):
        for text in texts(json.loads(line) if line.startswith("{") else line):
            if any(char.isdigit() for char in text):
                return f"line {number} of what it was sent holds a digit in a text that is masked"
    return None


def keep(file: Path, text: str) -> None:
    """Whole or not at all, since the test reads it while this runs."""
    written = file.with_name(f".{file.name}")
    written.write_text(text, encoding="utf-8")
    written.replace(file)


def main(argv: Sequence[str]) -> int:
    folder = Path(argv[0])
    prompt = sys.stdin.read()
    if (why := wrong(argv[1:], prompt)) is not None:
        keep(folder / REFUSED, why)
        print(f"the stand-in for claude refuses: {why}", file=sys.stderr)
        return 64
    keep(folder / RUN, json.dumps(
        {"pid": os.getpid(), "folder": os.getcwd(), "model": argv[-3], "effort": argv[-1]}))
    keep(folder / PROMPT, prompt)
    if (folder / FAILS).exists():
        print("the stand-in for claude was told to fail", file=sys.stderr)
        return 3
    deadline = time.monotonic() + WAIT
    while not (folder / ANSWER).exists():
        if time.monotonic() > deadline:
            print("no answer was left for the stand-in for claude", file=sys.stderr)
            return 4
        time.sleep(0.05)
    answer = (folder / ANSWER).read_text(encoding="utf-8")
    (folder / ANSWER).unlink()
    sys.stdout.write(answer)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
