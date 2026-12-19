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

import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.budget.WhatIfMonth.Left;
import budget.core.budget.WhatIfMonth.Line;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a month would have left without its marked spending (03 §4.4), from figures written out here. */
class WhatIfMonthTest {
    private static final YearMonth MONTH = YearMonth.of(2026, 3);
    private static final Category DINING = category(1, "Dining Out", "Lifestyle");
    private static final Category GROCERIES = category(2, "Groceries", "Living");
    private static final Category SUBSCRIPTIONS = category(3, "Subscriptions", "Living");
    private static final long UNBUDGETED = 9;
    /** Left: Dining Out -80.58, Groceries -297.38, Subscriptions 20.20; the three between them -357.76. */
    private static final List<MonthView.Group> GROUPS = List.of(
            group("Lifestyle", line(DINING, 15000, 0, 23058)),
            group("Living", line(GROCERIES, 25000, -17866, 36872), line(SUBSCRIPTIONS, 1500, 520, 0)));
    /** 450.00 left. */
    private static final BudgetFigures DISCRETIONARY = new BudgetFigures(100000, 5000, 60000);

    private static Category category(long id, String name, String group) {
        return new Category(id, new CategorySpec(name, group, CategoryKind.EXPENSE, (int) id), false);
    }

    private static MonthView.Line line(Category category, long target, long carryIn, long spent) {
        return new MonthView.Line(category, new BudgetRow(category.id(), MONTH, target, Keeps.ALWAYS),
                new BudgetFigures(target, carryIn, spent));
    }

    private static MonthView.Group group(String name, MonthView.Line... lines) {
        return new MonthView.Group(name, List.of(lines), List.of(lines).stream().map(MonthView.Line::figures)
                .reduce(BudgetFigures.ZERO, BudgetFigures::plus));
    }

    /** The month of {@link #GROUPS}: of the plan with {@link #DISCRETIONARY}, before it without. */
    private static MonthView month(BudgetFigures discretionary) {
        BudgetFigures budgets = GROUPS.stream().map(MonthView.Group::subtotal)
                .reduce(BudgetFigures.ZERO, BudgetFigures::plus);
        return new MonthView(MONTH, GROUPS, List.of(), new MonthView.Summary(budgets, 0, 0), 0, 0,
                discretionary == null ? null : 141500L, discretionary);
    }

    /** What is marked by category id, null for no category, in signed cents. */
    private static CategoryTotals marked(Object... idsAndCents) {
        Map<Long, Long> out = new HashMap<>();
        for (int i = 0; i < idsAndCents.length; i += 2) {
            out.put((Long) idsAndCents[i], (Long) idsAndCents[i + 1]);
        }
        return new CategoryTotals(out);
    }

    @Test
    void eachBudgetThatHoldsMarkedSpendingAndTheTotalHaveItBackInTheMonthsOrder() {
        MonthView view = month(null);
        WhatIfMonth w = WhatIfMonth.of(view, 3, marked(GROCERIES.id(), -17818L, DINING.id(), -8679L));
        assertEquals(new WhatIfMonth(3, 26497, List.of(new Line(DINING, new Left(-8058, 621)),
                new Line(GROCERIES, new Left(-29738, -11920))), null, new Left(-35776, -9279)), w);
        assertEquals(month(null), view, "the month's own figures are as they were");
    }

    /** Before the plan nothing has anything left for spending outside the budgets to come back to. */
    @Test
    void withoutATotalWhatNoBudgetHoldsIsInTheSumAndInNoRow() {
        WhatIfMonth w = WhatIfMonth.of(month(null), 3,
                marked(GROCERIES.id(), -17818L, UNBUDGETED, -2000L, null, -40624L));
        assertEquals(new WhatIfMonth(3, 60442, List.of(new Line(GROCERIES, new Left(-29738, -11920))), null,
                new Left(-35776, -17958)), w);
    }

    @Test
    void underAPlanWhatNoBudgetHoldsComesBackToDiscretionaryAndAllOfItToTheTotal() {
        WhatIfMonth w = WhatIfMonth.of(month(DISCRETIONARY), 4,
                marked(GROCERIES.id(), -17818L, DINING.id(), -8679L, UNBUDGETED, -2000L, null, -40624L));
        assertEquals(new WhatIfMonth(4, 69121, List.of(new Line(DINING, new Left(-8058, 621)),
                new Line(GROCERIES, new Left(-29738, -11920))), new Left(45000, 87624), new Left(9224, 78345)), w);

        assertEquals(new WhatIfMonth(1, 8679, List.of(new Line(DINING, new Left(-8058, 621))), null,
                new Left(9224, 17903)), WhatIfMonth.of(month(DISCRETIONARY), 1, marked(DINING.id(), -8679L)),
                "discretionary has no row when all that is marked is in budgets");
        assertEquals(new WhatIfMonth(1, 40624, List.of(), new Left(45000, 85624), new Left(9224, 49848)),
                WhatIfMonth.of(month(DISCRETIONARY), 1, marked(null, -40624L)));
    }
}
