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

package budget.core.budget;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * What each category comes to over one period, in signed cents as the ledger holds them: money out is
 * negative. A null category id is the uncategorised line. A category with nothing dated in the period is not
 * in {@code byCategory}; one whose amounts there cancel is, at zero.
 */
public record CategoryTotals(Map<Long, Long> byCategory) {
    public CategoryTotals {
        byCategory = Collections.unmodifiableMap(new HashMap<>(byCategory));
    }

    /** Zero when nothing of the category is dated in the period. */
    public long cents(Long categoryId) {
        return byCategory.getOrDefault(categoryId, 0L);
    }

    /** Whether anything of the category is dated in the period, also when it sums to nothing. */
    public boolean any(Long categoryId) {
        return byCategory.containsKey(categoryId);
    }
}
