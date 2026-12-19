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

# Sourced by the scripts that run the web client's tests (docs/design/10-web.md §6).
# require_jsc sets JSC to $BUDGET_JSC if that is set, else to the JavaScriptCore shell that is part of macOS.
# Where it cannot be run it prints one line on stderr and returns 1.
# web_tests ROOT MODE runs web/tests/all.js; MODE is check, or update to rewrite the snapshots. The shell has
# no way to list a folder, so the tests are given the names of what they read: the golden files of the
# protocol, the page's source files and the snapshots.

require_jsc() {
    JSC=${BUDGET_JSC:-/System/Library/Frameworks/JavaScriptCore.framework/Versions/Current/Helpers/jsc}
    if [ ! -x "$JSC" ]; then
        echo "The web client's tests need the JavaScriptCore shell of macOS, and $JSC is not a program." \
            "Set BUDGET_JSC to one." >&2
        return 1
    fi
}

web_tests() {
    local root=$1 mode=$2 names=() f
    for f in "$root"/protocol/golden/*.json; do names+=("golden:${f##*/}"); done
    while IFS= read -r f; do names+=("web:${f#./}"); done < <(
        cd "$root/web" && find . -type f \( -name '*.js' -o -name '*.html' -o -name '*.css' \) | sort)
    for f in "$root"/web/tests/snapshots/*.txt; do
        [ -e "$f" ] && names+=("snapshot:${f##*/}")
    done
    "$JSC" -m "$root/web/tests/all.js" -- "$root" "$mode" "${names[@]}"
}
