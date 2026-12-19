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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The budget calculation of 03 §4 and, under a plan, §4.2: what each budget has and has left, and what
 * discretionary does. Every figure is worked out forward on every call, a budget's from its first budgeted
 * month and discretionary's from the month the plan begins in, and kept nowhere, so a correction to an old
 * month reaches every later one.
 */
public final class BudgetCalculator {
    /** How many whole months before the current one the usual spending of discretionary is the mean of. */
    public static final int USUAL_MONTHS = 6;

    /**
     * One month of budgets. {@code budgets} are the figures of each category with a target in the month, by
     * category id. In a month of the plan {@code total} is what may be spent in it and {@code discretionary}
     * the figures of what is not budgeted: its target is the total less the budgets, and its carry is all that
     * the plan has left so far that no budget keeps. Both are null in a month before the plan, or without one.
     */
    public record Month(YearMonth month, Map<Long, BudgetFigures> budgets, Long total, BudgetFigures discretionary) {
        public Month {
            budgets = Map.copyOf(budgets);
        }

        /** The sum over the categories with a target in the month. */
        public BudgetFigures budgeted() {
            return sum(budgets);
        }
    }

    /**
     * Each month of {@code range}, in order. {@code rows} are the budget rows of the categories that take a
     * budget, in any order, at most one per category and start month; {@code spent} is what each category
     * spent by month, by category id; {@code spending} is everything that counts by month (03 §5.5), which
     * includes what the budgeted categories spent. A category or a month is absent where nothing was spent.
     */
    public List<Month> months(Plan plan, Collection<BudgetRow> rows, Map<Long, Map<YearMonth, Long>> spent,
            Map<YearMonth, Long> spending, MonthRange range) {
        YearMonth planStart = plan.start().orElse(null);
        Map<YearMonth, Map<Long, BudgetFigures>> budgets = new HashMap<>();
        rows.stream().collect(Collectors.groupingBy(BudgetRow::categoryId)).forEach((category, its) ->
                category(its, spent.getOrDefault(category, Map.of()), range, planStart).forEach((month, figures) ->
                        budgets.computeIfAbsent(month, m -> new HashMap<>()).put(category, figures)));

        List<Month> out = new ArrayList<>();
        // What the plan has left as the month begins: the total less the spending of each of its earlier months.
        long left = 0;
        YearMonth from = planStart != null && planStart.isBefore(range.first()) ? planStart : range.first();
        for (YearMonth month : new MonthRange(from, range.last()).months()) {
            Long total = plan.inForce(month).map(PlanTotal::amountCents).orElse(null);
            long spentNow = spending.getOrDefault(month, 0L);
            if (range.contains(month)) {
                Map<Long, BudgetFigures> its = budgets.getOrDefault(month, Map.of());
                BudgetFigures budgeted = sum(its);
                out.add(new Month(month, its, total, total == null ? null : new BudgetFigures(
                        total - budgeted.target(), left - budgeted.carryIn(), spentNow - budgeted.spent())));
            }
            if (total != null) {
                left += total - spentNow;
            }
        }
        return out;
    }

    /**
     * Looking ahead {@code months} months from {@code current} (03 §4.2), with the rows and the spending
     * that {@link #months} takes. Each month after the current one adds its total less its budgets, which are
     * taken as spent exactly, in the current month too: what a budget that keeps nothing has left there is not
     * counted, but what it has overspent is, since discretionary takes that when the month ends whatever
     * happens next. What a budget that keeps for the year has left or has overspent in the current month comes
     * back in the next January. Without a total in the current month there is nothing to look ahead from.
     *
     * <p>{@code spread} is, by month, what the parts of spread purchases (03 §3) take from discretionary: the
     * spending of those whose category has no budget in the part's month. In a month ahead it is spent
     * already, so it comes off what is ahead; in the months before the current one it is left out of what is
     * usually spent, so that a part is not counted as known and again as usual. A part that a budget holds
     * is part of what that budget is taken to spend.
     */
    public Ahead ahead(Plan plan, Collection<BudgetRow> rows, Map<Long, Map<YearMonth, Long>> spent,
            Map<YearMonth, Long> spending, Map<YearMonth, Long> spread, YearMonth current, int months) {
        YearMonth planStart = plan.start().orElse(null);
        if (planStart == null || current.isBefore(planStart)) {
            return new Ahead(current, planStart, null, null, List.of());
        }
        List<Month> all = months(plan, rows, spent, spending,
                new MonthRange(current.minusMonths(USUAL_MONTHS), current.plusMonths(months)));
        Month now = all.get(USUAL_MONTHS);
        long[] usually = all.subList(0, USUAL_MONTHS).stream().filter(m -> m.discretionary() != null)
                .mapToLong(m -> m.discretionary().spent() - spread.getOrDefault(m.month(), 0L)).toArray();
        Ahead.Usual usual = usually.length == 0 ? null : new Ahead.Usual(
                Math.floorDiv(2 * Arrays.stream(usually).sum() + usually.length, 2L * usually.length),
                new MonthRange(current.minusMonths(usually.length), current.minusMonths(1)));
        Map<Long, List<BudgetRow>> byCategory = rows.stream().collect(Collectors.groupingBy(BudgetRow::categoryId));
        long forTheYear = 0;
        long overspent = 0;
        for (Map.Entry<Long, BudgetFigures> budget : now.budgets().entrySet()) {
            long left = budget.getValue().remaining();
            switch (inForce(byCategory.get(budget.getKey()), current).orElseThrow().keeps()) {
                case MONTH -> overspent += Math.min(0, left);
                case YEAR -> forTheYear += left;
                case ALWAYS -> { }
            }
        }

        List<Ahead.Line> lines = new ArrayList<>();
        long ahead = now.discretionary().remaining() + overspent;
        for (int n = 1; n <= months; n++) {
            Month m = all.get(USUAL_MONTHS + n);
            long known = spread.getOrDefault(m.month(), 0L);
            ahead += m.discretionary().target() - known;
            // The next January, which is among the first twelve months.
            if (n <= 12 && m.month().getMonthValue() == 1) {
                ahead += forTheYear;
            }
            lines.add(new Ahead.Line(m.month(), m.total(), m.budgeted().target(), m.discretionary().target(), known,
                    ahead, usual == null ? null : ahead - usual.cents() * n));
        }
        return new Ahead(current, planStart, now.discretionary(), usual, lines);
    }

    private static BudgetFigures sum(Map<Long, BudgetFigures> budgets) {
        return budgets.values().stream().reduce(BudgetFigures.ZERO, BudgetFigures::plus);
    }

    /**
     * One category's figures in each month of {@code range} in which it has a target. They are worked out from
     * its first budgeted month, which may be before the range.
     */
    private static Map<YearMonth, BudgetFigures> category(List<BudgetRow> rows, Map<YearMonth, Long> spent,
            MonthRange range, YearMonth planStart) {
        TreeMap<YearMonth, BudgetRow> byStart = byStart(rows);
        YearMonth firstBudgeted = byStart.values().stream().filter(r -> !r.ends()).map(BudgetRow::startMonth)
                .findFirst().orElse(range.first());
        YearMonth from = firstBudgeted.isBefore(range.first()) ? firstBudgeted : range.first();

        Map<YearMonth, BudgetFigures> out = new HashMap<>();
        BudgetFigures previous = null;
        for (YearMonth month : new MonthRange(from, range.last()).months()) {
            BudgetRow row = inForce(byStart, month).orElse(null);
            BudgetFigures figures = null;
            if (row != null) {
                long carryIn = previous != null && carries(row.keeps(), month, planStart) ? previous.remaining() : 0;
                figures = new BudgetFigures(row.amountCents(), carryIn, spent.getOrDefault(month, 0L));
                if (range.contains(month)) {
                    out.put(month, figures);
                }
            }
            previous = figures;
        }
        return out;
    }

    /**
     * Whether a budget that keeps so still has in {@code month} what the month before left it: {@code kept} of
     * 03 §4.2. Nothing is carried into the month the plan begins in, and from then on a budget that keeps for
     * the year gives up what it has when January comes. Before the plan, and without one, 03 §4 holds: all but
     * a budget that keeps for the month carry.
     */
    private static boolean carries(Keeps keeps, YearMonth month, YearMonth planStart) {
        if (planStart == null || month.isBefore(planStart)) {
            return keeps != Keeps.MONTH;
        }
        return month.isAfter(planStart)
                && (keeps == Keeps.ALWAYS || keeps == Keeps.YEAR && month.getMonthValue() != 1);
    }

    /** The row that gives the category its target in {@code month}; empty when it has none or it has ended. */
    public Optional<BudgetRow> inForce(List<BudgetRow> rows, YearMonth month) {
        return inForce(byStart(rows), month);
    }

    private static Optional<BudgetRow> inForce(TreeMap<YearMonth, BudgetRow> byStart, YearMonth month) {
        return Optional.ofNullable(byStart.floorEntry(month)).map(Map.Entry::getValue).filter(r -> !r.ends());
    }

    private static TreeMap<YearMonth, BudgetRow> byStart(List<BudgetRow> rows) {
        TreeMap<YearMonth, BudgetRow> byStart = new TreeMap<>();
        for (BudgetRow row : rows) {
            if (byStart.put(row.startMonth(), row) != null) {
                throw new IllegalArgumentException("two budget rows start in " + row.startMonth());
            }
        }
        return byStart;
    }
}
