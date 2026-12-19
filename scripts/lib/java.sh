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

# Sourced by the scripts that run Maven or Java.
# require_java NAME exports JAVA_HOME as the home of JDK 25. Without one it prints one line on stderr, under
# the script's NAME, and returns 1.
# maven_errors LOG prints what a failed Maven run wrote to LOG about the failure: its error lines up to the
# goal that failed, without the advice Maven adds, 40 at most.

require_java() {
    if ! JAVA_HOME=$(/usr/libexec/java_home -v 25 2>/dev/null); then
        echo "$1: JDK 25 not found by /usr/libexec/java_home" >&2
        return 1
    fi
    export JAVA_HOME
}

maven_errors() {
    awk '/^\[ERROR\]/ {print} /Failed to execute goal/ {exit}' "$1" |
        grep -vE '\[Help 1\]|^\[ERROR\] *$|^\[ERROR\] (To see|Re-run|For more|After correcting)|^\[ERROR\]   mvn ' |
        head -40
}
