/*
 * Copyright 2026 Ariel Weisberg
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package budget.tools.scrub;

/** Changes nothing. Used to prove that reading, recomputing and writing keep a file byte for byte. */
enum IdentityMapping implements Mapping {
    INSTANCE;

    @Override
    public int shiftWeeks() {
        return 0;
    }

    @Override
    public long amount(long cents) {
        return cents;
    }

    @Override
    public String letters(String run) {
        return run;
    }

    @Override
    public String digits(String run) {
        return run;
    }

    @Override
    public boolean isIdentity() {
        return true;
    }
}
