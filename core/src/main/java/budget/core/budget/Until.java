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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * A change of a budget or of the total, as the rows it comes to and nothing else (03 §4.2).
 *
 * <p>Without a last month it holds for every month after its own: it is the row at its month, and the rows
 * that started later are gone.
 *
 * <p>With a last month it holds to that month and then gives way to what was there ("A change over a range
 * of months"): the change at its first month, and at the month after its last a row that says what was in
 * force there before, the amount and what is kept, or that there was no budget. Rows that started after the
 * first month and no later than the last are gone, the range being the change from end to end. A row that
 * starts in the month after already says what that month is and stays as it is, and none is written there
 * when it would say what the change says.
 */
public final class Until {
    private Until() {}

    /**
     * The rows of a category once {@code change} holds from its month on. A change that ends the budget is
     * no row where there is no budget to end.
     */
    public static List<BudgetRow> budget(List<BudgetRow> rows, BudgetRow change) {
        TreeMap<YearMonth, BudgetRow> byStart = byStart(rows, BudgetRow::startMonth);
        boolean budgeted = budgeted(byStart, change.startMonth());
        byStart.tailMap(change.startMonth(), false).clear();
        if (!change.ends() || budgeted) {
            byStart.put(change.startMonth(), change);
        }
        return List.copyOf(byStart.values());
    }

    /**
     * The rows of a category once {@code change} holds from its month to {@code until}. A change that ends
     * the budget is no row where there is no budget to end, as it is none without a last month.
     */
    public static List<BudgetRow> budget(List<BudgetRow> rows, BudgetRow change, YearMonth until) {
        TreeMap<YearMonth, BudgetRow> byStart = byStart(rows, BudgetRow::startMonth);
        YearMonth from = change.startMonth();
        YearMonth next = monthAfter(from, until);
        boolean budgeted = budgeted(byStart, from);
        BudgetRow follows = inForce(byStart, next).map(r -> r.from(next))
                .orElse(BudgetRow.end(change.categoryId(), next));
        byStart.subMap(from, false, next, false).clear();
        if (!change.ends() || budgeted) {
            byStart.put(from, change);
        }
        if (!follows.equals(change.from(next))) {
            byStart.putIfAbsent(next, follows);
        }
        return List.copyOf(byStart.values());
    }

    /** The plan once {@code change} holds from its month on. */
    public static Plan total(Plan plan, PlanTotal change) {
        TreeMap<YearMonth, PlanTotal> byStart = byStart(plan.totals(), PlanTotal::startMonth);
        byStart.tailMap(change.startMonth(), false).clear();
        byStart.put(change.startMonth(), change);
        return new Plan(List.copyOf(byStart.values()));
    }

    /**
     * The plan once {@code change} holds from its month to {@code until}. A month of the plan has a total, so
     * it is refused when none was in force in the month after: there is nothing for the plan to go back to.
     */
    public static Plan total(Plan plan, PlanTotal change, YearMonth until) {
        TreeMap<YearMonth, PlanTotal> byStart = byStart(plan.totals(), PlanTotal::startMonth);
        YearMonth from = change.startMonth();
        YearMonth next = monthAfter(from, until);
        PlanTotal follows = inForce(byStart, next).map(t -> new PlanTotal(next, t.amountCents()))
                .orElseThrow(() -> new DomainException(next + ", the month after, has no total to go back to. "
                        + "Set the total from " + next + " first."));
        byStart.subMap(from, false, next, false).clear();
        byStart.put(from, change);
        if (follows.amountCents() != change.amountCents()) {
            byStart.putIfAbsent(next, follows);
        }
        return new Plan(List.copyOf(byStart.values()));
    }

    private static YearMonth monthAfter(YearMonth from, YearMonth until) {
        if (until.isBefore(from)) {
            throw new IllegalArgumentException("a change holds until a month before the one it is from");
        }
        return until.plusMonths(1);
    }

    private static <R> TreeMap<YearMonth, R> byStart(List<R> rows, Function<R, YearMonth> start) {
        TreeMap<YearMonth, R> byStart = new TreeMap<>();
        rows.forEach(r -> byStart.put(start.apply(r), r));
        return byStart;
    }

    /** Whether the category has a target in the month. */
    private static boolean budgeted(TreeMap<YearMonth, BudgetRow> byStart, YearMonth month) {
        return inForce(byStart, month).filter(r -> !r.ends()).isPresent();
    }

    private static <R> Optional<R> inForce(TreeMap<YearMonth, R> byStart, YearMonth month) {
        return Optional.ofNullable(byStart.floorEntry(month)).map(Map.Entry::getValue);
    }
}
