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

"""Entry point of `python -m budget_tui`.

This file and __init__.py keep to syntax that every Python 3 parses, so that an old interpreter prints the
refusal below rather than a syntax error from the rest of the client."""

import sys

REQUIRED = (3, 15)


def refusal(version: "tuple[int, int]", executable: str) -> "str | None":
    """The one line an interpreter older than REQUIRED prints instead of running the client."""
    if version >= REQUIRED:
        return None
    wanted = "%d.%d" % REQUIRED
    return ("budget: this client needs Python %s or newer, and %s is Python %d.%d. Get one with "
            "'pyenv install %s', then 'pyenv global %s' or 'pyenv local %s'."
            % (wanted, executable, version[0], version[1], wanted, wanted, wanted))


def main() -> int:
    line = refusal(tuple(sys.version_info[:2]), sys.executable)
    if line is not None:
        sys.stderr.write(line + "\n")
        return 2
    from budget_tui import cli  # after the check: an old Python cannot parse it
    return cli.main()


if __name__ == "__main__":
    sys.exit(main())
