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

/** A {@code plan_total} row (03 §4.2): what may be spent in a month, from {@code startMonth} until a later row. */
public record PlanTotal(YearMonth startMonth, long amountCents) {
    public static final String NEGATIVE = "A total cannot be less than zero.";

    public PlanTotal {
        Objects.requireNonNull(startMonth, "startMonth");
        if (amountCents < 0) {
            throw new DomainException(NEGATIVE);
        }
    }
}
