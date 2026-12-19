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

import java.time.YearMonth;
import java.util.List;

/**
 * Looking ahead from the current month (03 §4.2): what discretionary has left in it, what it usually spends in
 * a month, and a line for each month after it.
 *
 * @param current the month looked ahead from
 * @param planStart the month the plan begins in, null without a plan
 * @param discretionary the figures of discretionary in {@code current}; null when that month has no total,
 *     and then there are no lines
 * @param usual null when no whole month of the plan is before {@code current}; it is without the parts of spread
 *     purchases, which are known month by month and not part of what is usually spent
 */
public record Ahead(YearMonth current, YearMonth planStart, BudgetFigures discretionary, Usual usual,
        List<Line> months) {
    public Ahead {
        months = List.copyOf(months);
    }

    /** What discretionary spent in a month, as the mean of {@code months}, to the nearest cent. */
    public record Usual(long cents, MonthRange months) {}

    /**
     * One month ahead. {@code adds} is its total less what is budgeted in it; {@code spread} is what the parts
     * of spread purchases dated in it take from discretionary, which is spent already; {@code ahead} is what
     * discretionary would have left by its end if nothing more were spent from it, and {@code likely} the same
     * if it is spent at the usual rate, null without one.
     */
    public record Line(YearMonth month, long total, long budgeted, long adds, long spread, long ahead,
            Long likely) {}
}
