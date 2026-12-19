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

/** How one run replaces dates, amounts and tokens. The same input always gives the same output. */
public interface Mapping {
    /** Whole weeks every date moves back. */
    int shiftWeeks();

    /** A positive number of cents to a positive number with the same count of digits. */
    long amount(long cents);

    /** A maximal letter run that is not on the allow-list. */
    String letters(String run);

    /** A maximal digit run. */
    String digits(String run);

    /** True only for the identity mapping, whose output is the input and so is not leak-checked. */
    default boolean isIdentity() {
        return false;
    }

    static Mapping identity() {
        return IdentityMapping.INSTANCE;
    }
}
