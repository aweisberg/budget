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

import budget.core.classify.Category;
import java.time.YearMonth;
import java.util.List;

/**
 * One month of budgets (03 §4), in cents. {@code groups} hold the expense categories with a target this month,
 * by {@code grp} in category order; {@code unbudgeted} the other expense categories with transactions this
 * month. What does not count is in none of these: {@code transfers} and {@code excluded} are the month's
 * totals of the categories of those kinds, signed as the ledger holds them, so money out is negative.
 *
 * <p>In a month of the plan (03 §4.2) {@code total} is what may be spent in it and {@code discretionary} the
 * figures of what is not budgeted, whose {@code spent} is {@code unbudgeted} and {@code uncategorized} of the
 * summary together. Both are null in a month before the plan, or without one.
 */
public record MonthView(YearMonth month, List<Group> groups, List<Unbudgeted> unbudgeted, Summary summary,
        long transfers, long excluded, Long total, BudgetFigures discretionary) {
    public MonthView {
        groups = List.copyOf(groups);
        unbudgeted = List.copyOf(unbudgeted);
    }

    /** A budgeted category: the row that gives it its target this month, and its figures. */
    public record Line(Category category, BudgetRow budget, BudgetFigures figures) {}

    public record Group(String name, List<Line> lines, BudgetFigures subtotal) {
        public Group {
            lines = List.copyOf(lines);
        }
    }

    /** {@code spent} is negative when the month's refunds outweigh its charges, and zero when they cancel. */
    public record Unbudgeted(Category category, long spent) {}

    /**
     * The month's totals. Every amount in an expense category, and every uncategorised one, is in exactly one
     * of {@code budgets.spent}, {@code unbudgeted} and {@code uncategorized}, so {@link #spending} is minus
     * the sum of them all as the ledger holds them: the spends less the refunds (03 §5.5).
     *
     * <p>A credit in an expense category reduces what was spent. Uncategorised amounts are spending, so an
     * uncategorised credit, which only a card has, reduces {@code uncategorized}, which can be negative.
     *
     * @param budgets the sum over the budgeted categories
     * @param unbudgeted spent in expense categories without a target
     * @param uncategorized spent without a category
     */
    public record Summary(BudgetFigures budgets, long unbudgeted, long uncategorized) {
        public long budgeted() {
            return budgets.target();
        }

        /** In budgeted categories only; {@link #spending} is the whole. */
        public long spent() {
            return budgets.spent();
        }

        /** Of the budgets: what was budgeted and carried in, less what was spent. */
        public long remaining() {
            return budgets.remaining();
        }

        public long spending() {
            return budgets.spent() + unbudgeted + uncategorized;
        }
    }
}
