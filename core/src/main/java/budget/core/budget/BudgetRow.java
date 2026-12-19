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

import budget.core.model.DomainException;
import java.time.YearMonth;
import java.util.Objects;

/**
 * A {@code budget} row (03 §4): from {@code startMonth} on, until a later row of the category replaces it, the
 * category's monthly target is {@code amountCents}, and {@code keeps} says what becomes of what a month
 * leaves (03 §4.2). A null amount ends the budget; such a row keeps nothing.
 */
public record BudgetRow(long categoryId, YearMonth startMonth, Long amountCents, Keeps keeps) {
    public static final String NEGATIVE = "A budget cannot be less than zero.";

    public BudgetRow {
        Objects.requireNonNull(startMonth, "startMonth");
        Objects.requireNonNull(keeps, "keeps");
        if (amountCents != null && amountCents < 0) {
            throw new DomainException(NEGATIVE);
        }
        keeps = amountCents == null ? Keeps.MONTH : keeps;
    }

    /** The row that ends the category's budget from {@code startMonth}. */
    public static BudgetRow end(long categoryId, YearMonth startMonth) {
        return new BudgetRow(categoryId, startMonth, null, Keeps.MONTH);
    }

    /** The row that says the same from another month. */
    public BudgetRow from(YearMonth month) {
        return new BudgetRow(categoryId, month, amountCents, keeps);
    }

    public boolean ends() {
        return amountCents == null;
    }
}
