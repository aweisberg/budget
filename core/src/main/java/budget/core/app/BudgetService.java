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

package budget.core.app;

import budget.core.budget.Ahead;
import budget.core.budget.BudgetCalculator;
import budget.core.budget.BudgetReports;
import budget.core.budget.BudgetRow;
import budget.core.budget.Keeps;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthView;
import budget.core.budget.MonthlyTotals;
import budget.core.budget.Period;
import budget.core.budget.Plan;
import budget.core.budget.PlanTotal;
import budget.core.budget.SpendingReport;
import budget.core.classify.Category;
import budget.core.store.Allocations;
import budget.core.store.Budgets;
import budget.core.store.Categories;
import budget.core.store.Db;
import budget.core.store.PlanTotals;
import budget.core.store.Sql;
import budget.core.store.Stores;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

/**
 * Budgets and the numbers of reports (03 §4): the month view with its summary, the spending report, and the
 * budget rows and the plan's totals with their edits. Everything is computed from the ledger as it is on each
 * call; nothing is kept.
 */
public final class BudgetService {
    private final Db db;
    private final Categories categories;
    private final Budgets budgets;
    private final PlanTotals plan;
    private final Allocations allocations;
    private final BudgetReports reports = new BudgetReports(new BudgetCalculator());

    public BudgetService(Db db, Stores stores) {
        this.db = db;
        this.categories = stores.categories();
        this.budgets = stores.budgets();
        this.plan = stores.plan();
        this.allocations = stores.allocations();
    }

    /** The first and the last month that have a transaction with a copy showing; empty without one. */
    public Optional<MonthRange> span() {
        return db.read(allocations::span);
    }

    public MonthView month(YearMonth month) {
        return months(MonthRange.of(month)).getFirst();
    }

    /** The view of each month of the range, in order. */
    public List<MonthView> months(MonthRange range) {
        return db.read(sql -> reports.months(categories.all(sql), budgets.all(sql), plan.all(sql),
                history(sql, range.last()), range));
    }

    /**
     * Looking ahead {@code months} months from {@code current} (03 §4.2): what discretionary has left in it
     * and what each month after it adds, with the totals and budgets in force there, less the parts of spread
     * purchases that are dated there.
     */
    public Ahead ahead(YearMonth current, int months) {
        MonthRange looked = new MonthRange(current.minusMonths(BudgetCalculator.USUAL_MONTHS),
                current.plusMonths(months));
        return db.read(sql -> reports.ahead(categories.all(sql), budgets.all(sql), plan.all(sql),
                history(sql, current), allocations.spreadMonthly(sql, looked), current, months));
    }

    /** What each category comes to by month, from the first month with a transaction to {@code last}. */
    private MonthlyTotals history(Sql sql, YearMonth last) {
        return allocations.span(sql).filter(span -> !span.first().isAfter(last))
                .map(span -> allocations.monthly(sql, new MonthRange(span.first(), last)))
                .orElse(MonthlyTotals.NONE);
    }

    /**
     * The spending report with a column for each of the periods, which are months or years in order. A year
     * is read as its months are: one query by month, summed (03 §4.1).
     */
    public SpendingReport spending(List<Period> periods) {
        MonthRange range = new MonthRange(periods.getFirst().months().first(), periods.getLast().months().last());
        return db.read(sql -> {
            MonthlyTotals monthly = allocations.monthly(sql, range);
            return reports.spending(categories.all(sql), periods,
                    periods.stream().map(p -> monthly.over(p.months())).toList(), allocations.span(sql).orElse(null));
        });
    }

    /**
     * Spending by category from the first to the last date of {@code period} (03 §4.3), and what its months
     * were budgeted when it is whole months as {@code today} sees it.
     */
    public SpendingReport over(Period period, LocalDate today) {
        return db.read(sql -> {
            List<Category> all = categories.all(sql);
            List<MonthView> months = period.budgetMonths(today).map(range -> reports.months(all, budgets.all(sql),
                    plan.all(sql), history(sql, range.last()), range)).orElse(List.of());
            return reports.over(all, period, allocations.between(sql, period), allocations.span(sql).orElse(null),
                    months);
        });
    }

    /** The category's budget rows, oldest start month first. */
    public List<BudgetRow> budgets(long categoryId) {
        return db.read(sql -> budgets.of(sql, categoryId));
    }

    /**
     * Gives an expense category a monthly target from {@code startMonth} on: earlier months are as they
     * were, and a change that started later is replaced (03 §4.2). Returns the category's rows.
     */
    public List<BudgetRow> setBudget(long categoryId, YearMonth startMonth, long amountCents, Keeps keeps) {
        return db.write(sql -> budgets.set(sql, categoryId, startMonth, amountCents, keeps));
    }

    /**
     * Gives the category that target for {@code months} and no longer: the month after is as it was before
     * (03 §4.2, "A change over a range of months"). Returns the category's rows.
     */
    public List<BudgetRow> setBudget(long categoryId, MonthRange months, long amountCents, Keeps keeps) {
        BudgetRow change = new BudgetRow(categoryId, months.first(), amountCents, keeps);
        return db.write(sql -> budgets.until(sql, change, months.last()));
    }

    /** Ends the category's budget for {@code months} and no longer, and returns the category's rows. */
    public List<BudgetRow> endBudget(long categoryId, MonthRange months) {
        return db.write(sql -> budgets.until(sql, BudgetRow.end(categoryId, months.first()), months.last()));
    }

    /**
     * Makes {@code amountCents} what may be spent in each of {@code months} and no longer: the month after
     * has the total it had. Refused when it had none, a month of the plan having one. Returns the plan.
     */
    public Plan setTotal(MonthRange months, long amountCents) {
        PlanTotal change = new PlanTotal(months.first(), amountCents);
        return db.write(sql -> plan.until(sql, change, months.last()));
    }

    /** The totals of the plan (03 §4.2); none when there is no plan. */
    public Plan plan() {
        return db.read(plan::all);
    }

    /**
     * Makes {@code amountCents} what may be spent in a month from {@code startMonth} on: earlier months have
     * the total they had, and a total that started later is replaced. Returns the plan.
     */
    public Plan setTotal(YearMonth startMonth, long amountCents) {
        PlanTotal total = new PlanTotal(startMonth, amountCents);
        return db.write(sql -> plan.set(sql, total));
    }

    /**
     * Removes the total that starts in {@code startMonth}, so that the one before it runs on, or the plan
     * begins later or is no more, and returns the plan. Refused when no total starts there.
     */
    public Plan removeTotal(YearMonth startMonth) {
        return db.write(sql -> {
            plan.remove(sql, startMonth);
            return plan.all(sql);
        });
    }

    /**
     * Ends the category's budget from {@code startMonth} on, whatever started later, and returns the
     * category's rows.
     */
    public List<BudgetRow> endBudget(long categoryId, YearMonth startMonth) {
        return db.write(sql -> budgets.end(sql, categoryId, startMonth));
    }
}
