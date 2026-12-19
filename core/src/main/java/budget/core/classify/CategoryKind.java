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

package budget.core.classify;

/**
 * What a category's amounts are (03 §1). {@code TRANSFER} is money moving between the user's own accounts;
 * {@code EXCLUDED} is a reason for taking an expense out of the numbers, such as a reimbursement. Money that
 * comes in has no kind of category: it needs none (03 §5.5).
 */
public enum CategoryKind {
    EXPENSE(true),
    TRANSFER(false),
    EXCLUDED(false);

    private final boolean counts;

    CategoryKind(boolean counts) {
        this.counts = counts;
    }

    /** Whether amounts in a category of this kind are part of spending and budgets. */
    public boolean counts() {
        return counts;
    }
}
