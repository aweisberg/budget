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
import budget.core.classify.CategoryKind;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Puts categories, budget rows and monthly totals together into the month view and the spending report.
 * {@code categories} is every category in display order, archived ones included: an archived category keeps
 * its place in history. Budget rows of a category that is not an expense category are ignored.
 */
public final class BudgetReports {
    private final BudgetCalculator calculator;

    public BudgetReports(BudgetCalculator calculator) {
        this.calculator = calculator;
    }

    /**
     * The view of each month of {@code range}, in order. {@code totals} must reach back to the first month
     * with a transaction: what a budget carries is worked out from there, and discretionary from the month
     * the plan begins in.
     */
    public List<MonthView> months(List<Category> categories, List<BudgetRow> budgets, Plan plan,
            MonthlyTotals totals, MonthRange range) {
        Counted c = Counted.of(categories, budgets, totals);
        List<MonthView> out = new ArrayList<>();
        for (BudgetCalculator.Month m : calculator.months(plan, c.all(), c.spent(), c.spending(), range)) {
            Map<Long, MonthView.Line> budgeted = new HashMap<>();
            m.budgets().forEach((id, figures) -> budgeted.put(id, new MonthView.Line(c.expense().get(id),
                    calculator.inForce(c.rows().get(id), m.month()).orElseThrow(), figures)));
            out.add(view(m, categories, budgeted, totals));
        }
        return out;
    }

    /**
     * Looking ahead {@code months} months from {@code current} (03 §4.2). {@code totals} reach back as
     * {@link #months} needs them to. {@code spread} is what the parts of spread purchases (03 §3) come to, from
     * the months the usual spending is the mean of to the last month looked at: the parts that count as
     * spending and whose category has no budget in their month come out of discretionary.
     */
    public Ahead ahead(List<Category> categories, List<BudgetRow> budgets, Plan plan, MonthlyTotals totals,
            MonthlyTotals spread, YearMonth current, int months) {
        Counted c = Counted.of(categories, budgets, totals);
        Map<YearMonth, Long> outside = new HashMap<>();
        for (MonthlyTotals.Entry part : spread.entries()) {
            if (part.categoryId() == null || (c.expense().containsKey(part.categoryId()) && calculator.inForce(
                    c.rows().getOrDefault(part.categoryId(), List.of()), part.month()).isEmpty())) {
                outside.merge(part.month(), -part.cents(), Long::sum);
            }
        }
        return calculator.ahead(plan, c.all(), c.spent(), c.spending(), outside, current, months);
    }

    /**
     * What the calculation takes: the expense categories by id, their budget rows by category, what each
     * budgeted category spent by month, and everything that counts by month.
     */
    private record Counted(Map<Long, Category> expense, Map<Long, List<BudgetRow>> rows,
            Map<Long, Map<YearMonth, Long>> spent, Map<YearMonth, Long> spending) {
        static Counted of(List<Category> categories, List<BudgetRow> budgets, MonthlyTotals totals) {
            Map<Long, Category> expense = categories.stream().filter(c -> c.kind() == CategoryKind.EXPENSE)
                    .collect(Collectors.toMap(Category::id, c -> c));
            Map<Long, List<BudgetRow>> rows = budgets.stream().filter(r -> expense.containsKey(r.categoryId()))
                    .collect(Collectors.groupingBy(BudgetRow::categoryId));
            Map<Long, Map<YearMonth, Long>> spent = rows.keySet().stream()
                    .collect(Collectors.toMap(id -> id, totals::spent));
            Map<YearMonth, Long> spending = new HashMap<>();
            for (MonthlyTotals.Entry e : totals.entries()) {
                if (e.categoryId() == null || expense.containsKey(e.categoryId())) {
                    spending.merge(e.month(), -e.cents(), Long::sum);
                }
            }
            return new Counted(expense, rows, spent, spending);
        }

        List<BudgetRow> all() {
            return rows.values().stream().flatMap(List::stream).toList();
        }
    }

    private static MonthView view(BudgetCalculator.Month figures, List<Category> categories,
            Map<Long, MonthView.Line> budgeted, MonthlyTotals totals) {
        YearMonth month = figures.month();
        CategoryTotals inMonth = totals.over(MonthRange.of(month));
        Map<String, List<MonthView.Line>> byGroup = new LinkedHashMap<>();
        List<MonthView.Unbudgeted> unbudgeted = new ArrayList<>();
        for (Category c : categories) {
            if (c.kind() != CategoryKind.EXPENSE) {
                continue;
            }
            if (budgeted.containsKey(c.id())) {
                byGroup.computeIfAbsent(c.group(), g -> new ArrayList<>()).add(budgeted.get(c.id()));
            } else if (inMonth.any(c.id())) {
                unbudgeted.add(new MonthView.Unbudgeted(c, -inMonth.cents(c.id())));
            }
        }
        List<MonthView.Group> groups = byGroup.entrySet().stream()
                .map(g -> new MonthView.Group(g.getKey(), g.getValue(),
                        sum(g.getValue().stream().map(MonthView.Line::figures))))
                .toList();
        MonthView.Summary summary = new MonthView.Summary(sum(groups.stream().map(MonthView.Group::subtotal)),
                unbudgeted.stream().mapToLong(MonthView.Unbudgeted::spent).sum(), -inMonth.cents(null));
        return new MonthView(month, groups, unbudgeted, summary,
                of(categories, CategoryKind.TRANSFER, inMonth), of(categories, CategoryKind.EXCLUDED, inMonth),
                figures.total(), figures.discretionary());
    }

    private static BudgetFigures sum(Stream<BudgetFigures> figures) {
        return figures.reduce(BudgetFigures.ZERO, BudgetFigures::plus);
    }

    /** What the categories of one kind come to between them. */
    private static long of(List<Category> categories, CategoryKind kind, CategoryTotals totals) {
        return categories.stream().filter(c -> c.kind() == kind).mapToLong(c -> totals.cents(c.id())).sum();
    }

    /**
     * The spending report with a column for each of {@code periods}, which are in order and not empty:
     * {@code totals} holds what the categories come to in each of them, in their order. An expense category
     * has a row when it has anything in a column. {@code span} is the first and the last month with a
     * transaction, null when there is none.
     */
    public SpendingReport spending(List<Category> categories, List<Period> periods, List<CategoryTotals> totals,
            MonthRange span) {
        return report(categories, periods, totals, span, null);
    }

    /**
     * Spending over one period of any two dates (03 §4.3): the report with that one column. {@code months}
     * are the views of the months the period is measured against the budget of, in order, and empty when it
     * is not whole months; the report then says what they were budgeted, and a budgeted category has a row
     * also when it spent nothing.
     */
    public SpendingReport over(List<Category> categories, Period period, CategoryTotals totals, MonthRange span,
            List<MonthView> months) {
        return report(categories, List.of(period), List.of(totals), span,
                months.isEmpty() ? null : SpendingReport.Budgeted.of(months));
    }

    private static SpendingReport report(List<Category> categories, List<Period> periods,
            List<CategoryTotals> totals, MonthRange span, SpendingReport.Budgeted budgeted) {
        int n = periods.size();
        Map<String, List<SpendingReport.Row>> byGroup = new LinkedHashMap<>();
        for (Category c : categories) {
            if (c.kind() == CategoryKind.EXPENSE && (totals.stream().anyMatch(t -> t.any(c.id()))
                    || (budgeted != null && budgeted.byCategory().containsKey(c.id())))) {
                byGroup.computeIfAbsent(c.group(), g -> new ArrayList<>()).add(new SpendingReport.Row(
                        c, SpendingReport.Line.of(n, i -> -totals.get(i).cents(c.id()))));
            }
        }
        List<SpendingReport.Group> groups = byGroup.entrySet().stream()
                .map(g -> new SpendingReport.Group(g.getKey(), g.getValue(), SpendingReport.Line.sum(n,
                        g.getValue().stream().map(SpendingReport.Row::amounts).toList()))).toList();
        SpendingReport.Line uncategorized = SpendingReport.Line.of(n, i -> -totals.get(i).cents(null));
        SpendingReport.Line spending = SpendingReport.Line.sum(n,
                Stream.concat(groups.stream().map(SpendingReport.Group::subtotal), Stream.of(uncategorized)).toList());
        List<SpendingReport.Column> columns = periods.stream().map(p -> new SpendingReport.Column(p,
                span == null ? null : p.months().overlap(span).orElse(null))).toList();
        return new SpendingReport(columns, span, groups, uncategorized, spending,
                SpendingReport.Line.of(n, i -> of(categories, CategoryKind.TRANSFER, totals.get(i))),
                SpendingReport.Line.of(n, i -> of(categories, CategoryKind.EXCLUDED, totals.get(i))), budgeted);
    }
}
