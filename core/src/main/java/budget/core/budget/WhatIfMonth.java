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
import java.util.ArrayList;
import java.util.List;

/**
 * What a month would have left without the spending marked what if (03 §4.4). It stands beside the month's
 * figures and is made from them: nothing here goes back into a {@link MonthView}, so a mark changes no figure
 * and nothing of it is carried into another month.
 *
 * <p>{@code count} transactions are marked and {@code spent} is what they come to as spending. {@code lines}
 * are the budgeted categories that hold some of it, in the month's order. {@code discretionary} is null
 * unless the month is of the plan (03 §4.2) and some of it is in no budget. {@code total} is of the month's
 * list of budgets: the budgets, and in a month of the plan discretionary with them, so there all of
 * {@code spent} comes back to it. In a month without a total, marked spending that no budget holds is in
 * {@code spent} and nowhere else: nothing there has anything left for it to come back to.
 */
public record WhatIfMonth(int count, long spent, List<Line> lines, Left discretionary, Left total) {
    public WhatIfMonth {
        lines = List.copyOf(lines);
    }

    /** What is left as things are, and what would be left had the marked spending not been spent. */
    public record Left(long asItIs, long without) {
        private static Left of(BudgetFigures figures, long marked) {
            return new Left(figures.remaining(), figures.remaining() + marked);
        }
    }

    public record Line(Category category, Left left) {}

    /**
     * {@code marked} is what the month's marked transactions come to by category, in signed cents as the
     * ledger holds them and with those of no category under null; {@code count} is how many they are.
     */
    public static WhatIfMonth of(MonthView view, int count, CategoryTotals marked) {
        List<Line> lines = new ArrayList<>();
        long inBudgets = 0;
        for (MonthView.Group group : view.groups()) {
            for (MonthView.Line line : group.lines()) {
                long spent = -marked.cents(line.category().id());
                if (spent != 0) {
                    lines.add(new Line(line.category(), Left.of(line.figures(), spent)));
                    inBudgets += spent;
                }
            }
        }
        long spent = -marked.byCategory().values().stream().mapToLong(Long::longValue).sum();
        BudgetFigures budgets = view.summary().budgets();
        BudgetFigures discretionary = view.discretionary();
        if (discretionary == null) {
            return new WhatIfMonth(count, spent, lines, null, Left.of(budgets, inBudgets));
        }
        return new WhatIfMonth(count, spent, lines,
                spent == inBudgets ? null : Left.of(discretionary, spent - inBudgets),
                Left.of(budgets.plus(discretionary), spent));
    }
}
