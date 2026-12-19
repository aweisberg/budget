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

"""scripts/lib/steps.py, which runs scripts/e2e and scripts/e2e-dist: what a run leaves and says when a step
fails, and when none does."""

import contextlib
import io
import re
import shutil
import signal
import unittest
from collections.abc import Callable
from pathlib import Path

from tests import support  # noqa: F401, it puts scripts/lib on the path
import common
import steps


class Steps:
    """A test of three steps: a core writes its log, the step under test, and one that must not be reached."""

    tmp: Path
    step: Callable[[], None]
    ran: list[str]
    closed: bool

    def __init__(self, tmp: Path, step: Callable[[], None]) -> None:
        self.tmp = tmp
        self.step = step
        self.ran = []
        self.closed = False

    def steps(self) -> list[Callable[[], None]]:
        return [self.a_core_writes, self.the_step_runs, self.the_run_goes_on]

    def a_core_writes(self) -> None:
        self.ran.append("writes")
        (self.tmp / "home" / "logs").mkdir(parents=True)
        (self.tmp / "core.log").write_text("".join(f"line {n}\n" for n in range(1, 201)), encoding="utf-8")
        (self.tmp / "home" / "logs" / "core.log").write_text("started\nrefused a call\n", encoding="utf-8")
        (self.tmp / "quiet.log").write_text("", encoding="utf-8")
        (self.tmp / "core.yaml").write_text("listen: 127.0.0.1\n", encoding="utf-8")

    def the_step_runs(self) -> None:
        self.ran.append("runs")
        self.step()

    def the_run_goes_on(self) -> None:
        self.ran.append("goes on")

    def close(self) -> None:
        self.closed = True
        with (self.tmp / "core.log").open("a", encoding="utf-8") as log:
            log.write("stopped\n")

    def summary(self) -> str:
        return "nothing found"


class StepsTest(unittest.TestCase):
    test: Steps

    def run_steps(self, step: Callable[[], None], *argv: str) -> tuple[str, Path]:
        """What the run printed, or what it failed with, and its folder as that names it."""
        handlers = {signum: signal.getsignal(signum) for signum in common.STOPPING}
        self.addCleanup(lambda: [signal.signal(signum, handler) for signum, handler in handlers.items()])

        def make(tmp: Path) -> Steps:
            self.addCleanup(shutil.rmtree, tmp, ignore_errors=True)
            self.test = Steps(tmp, step)
            return self.test

        out = io.StringIO()
        try:
            with contextlib.redirect_stdout(out):
                self.assertEqual(steps.main("e2e-test", "A test of the steps.", make, argv), 0)
            said = out.getvalue()
        except common.Failure as e:
            self.assertEqual((e.status, out.getvalue()), (1, ""))
            said = str(e)
        self.assertTrue(self.test.closed)
        return said, self.test.tmp

    def test_a_run_that_passes_says_so_in_a_line_and_removes_its_folder_unless_told_to_keep_it(self) -> None:
        said, tmp = self.run_steps(lambda: None)
        self.assertEqual((said, self.test.ran, tmp.exists()),
                         ("e2e-test: 3 steps, ok (nothing found)\n", ["writes", "runs", "goes on"], False))
        said, tmp = self.run_steps(lambda: None, "--keep")
        self.assertEqual((said, tmp.is_dir()), (f"e2e-test: 3 steps, ok (nothing found); kept {tmp}\n", True))

    def test_a_step_that_fails_is_named_and_its_folder_is_kept_with_the_end_of_each_log_printed(self) -> None:
        def refuses() -> None:
            raise common.Failure("the core answered 500")

        said, tmp = self.run_steps(refuses)
        self.assertEqual(self.test.ran, ["writes", "runs"])
        self.assertTrue(tmp.is_dir() and tmp.name.startswith("budget-e2e-test-"))
        self.assertEqual(said.splitlines(), [
            "failed at the step runs: the core answered 500", f"kept {tmp}", "",
            f"the last 60 of the 201 lines of {tmp / "core.log"}:", *(f"line {n}" for n in range(142, 201)), "stopped",
            "", f"the last 2 of the 2 lines of {tmp / "home" / "logs" / "core.log"}:", "started", "refused a call"])

    def test_whatever_else_a_step_raises_is_named_in_full_and_treated_the_same(self) -> None:
        def drops() -> None:
            try:
                raise ConnectionResetError("reset by peer")
            except OSError as e:
                raise RuntimeError("Remote end closed connection without response") from e

        said, tmp = self.run_steps(drops)
        first, *rest = said.splitlines()
        self.assertEqual((first, self.test.ran, tmp.is_dir()),
                         ("failed at the step runs: Traceback (most recent call last):", ["writes", "runs"], True))
        kept = rest.index(f"kept {tmp}")
        raised = "\n".join(rest[:kept])
        for words in ("ConnectionResetError: reset by peer", "in drops", "in the_step_runs",
                      "RuntimeError: Remote end closed connection without response"):
            self.assertIn(words, raised)
        self.assertRegex("\n".join(rest[kept:]), re.escape(str(tmp / "core.log")) + r":\nline 142\n(.*\n)*stopped\n")

    def test_a_run_that_is_stopped_removes_its_folder(self) -> None:
        def stopped() -> None:
            raise KeyboardInterrupt

        with self.assertRaises(KeyboardInterrupt):
            self.run_steps(stopped)
        self.assertEqual((self.test.closed, self.test.tmp.exists()), (True, False))


if __name__ == "__main__":
    unittest.main()
