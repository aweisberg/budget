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

package budget.core.store;

import budget.core.budget.BudgetRow;
import budget.core.budget.PlanTotal;

/**
 * What a {@code budget} row of the log says, made as the stores make it, for a test of any package to compare
 * with {@link ChangeEntry#detail()}. The JSON of each form is pinned in {@link ChangeDetailTest} alone.
 */
public final class Logged {
    private Logged() {}

    /** An edit of a budget row: {@code before} null for a new row, {@code after} null for one removed. */
    public static ChangeDetail budget(BudgetRow before, BudgetRow after) {
        return ChangeDetail.BudgetEdit.of(before, after);
    }

    /** The same of a total of the plan. */
    public static ChangeDetail total(PlanTotal before, PlanTotal after) {
        return ChangeDetail.BudgetEdit.of(before, after);
    }
}
