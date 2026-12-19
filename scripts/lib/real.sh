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

# Sourced by the scripts that run a test class tagged real over the user's own exports.
# Before sourcing, a script sets root (the repository) and name (its own, for messages).
#
# real_folder sets folder to $BUDGET_REAL_DATA, default ~/budget-data/exports, resolved; exits 2 without one.
# real_run CLASS [-Dname=value...] runs that class of the tools module and prints the summary it wrote:
# labels, check ids, line numbers, counts and shapes only. It returns 1 when the build or an item failed.

real_folder() {
    folder=${BUDGET_REAL_DATA:-$HOME/budget-data/exports}
    if [ ! -d "$folder" ]; then
        echo "$name: no folder at $folder (set BUDGET_REAL_DATA)" >&2
        exit 2
    fi
    folder=$(cd "$folder" && pwd -P)
}

real_run() {
    local class=$1 log summary reports status
    shift
    . "$root/scripts/lib/java.sh"
    require_java "$name" || exit 2

    log=$(mktemp "${TMPDIR:-/tmp}/budget-$name.XXXXXX")
    summary=$(mktemp "${TMPDIR:-/tmp}/budget-$name-summary.XXXXXX")
    trap "rm -f '$log' '$summary'" EXIT

    reports="$root/tools/target/surefire-reports"
    rm -rf "$reports"
    BUDGET_REAL_DATA="$folder" "$root/mvnw" -q -B -f "$root/pom.xml" -pl tools -am \
        -Dbudget.test.groups=real -Dbudget.test.excludedGroups=none \
        -Dsurefire.failIfNoSpecifiedTests=false -Dtest="$class" \
        -Dbudget.real.summary="$summary" "$@" \
        test >"$log" 2>&1
    status=$?

    if [ ! -s "$summary" ]; then
        if [ -e "$reports/budget.tools.scrub.$class.txt" ] &&
            grep -q 'Tests run:.*Skipped: [1-9]' "$reports/budget.tools.scrub.$class.txt"; then
            echo "$name: the run was skipped"
        else
            echo "$name: build failed"
            maven_errors "$log" | grep -v "$class"
        fi
        return 1
    fi
    cat "$summary"
    if [ $status -ne 0 ] || grep -q '^[0-9a-z][^:]*: FAILED' "$summary"; then
        return 1
    fi
    return 0
}
