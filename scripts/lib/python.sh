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

# Sourced by the scripts that run the terminal client or its tests.
# require_python sets PYTHON to $BUDGET_PYTHON if that is set, else to python3 on PATH. The interpreter must be
# 3.15 or newer with TLS 1.3 in its ssl module; otherwise it prints one line on stderr and returns 1.

require_python() {
    local wanted=${BUDGET_PYTHON:-python3} found
    if ! PYTHON=$(command -v "$wanted"); then
        found="'$wanted' was not found"
    elif found=$("$PYTHON" -c '
import ssl, sys
tls = "TLS 1.3" if getattr(ssl, "HAS_TLSv1_3", False) else "no TLS 1.3"
print("Python %d.%d.%d (%s, %s)" % (tuple(sys.version_info[:3]) + (ssl.OPENSSL_VERSION, tls)))
sys.exit(0 if sys.version_info >= (3, 15) and tls == "TLS 1.3" else 1)' 2>&1); then
        return 0
    else
        found="$PYTHON is ${found##*$'\n'}"
    fi
    echo "The terminal client needs Python 3.15 or newer with TLS 1.3, but $found." \
        "Get one with 'pyenv install 3.15', then 'pyenv global 3.15' or 'pyenv local 3.15'," \
        "or set BUDGET_PYTHON to one." >&2
    return 1
}
