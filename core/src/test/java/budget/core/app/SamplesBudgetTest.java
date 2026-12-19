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

import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.budget.BudgetFigures;
import budget.core.budget.Keeps;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthView;
import budget.core.budget.Period;
import budget.core.budget.Plan;
import budget.core.budget.SpendingReport;
import budget.core.classify.CategoryKind;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The committed samples under the sample rules, through the month views and the spending report. Every
 * assertion compares counts, so a failure prints no amount.
 */
class SamplesBudgetTest {
    @TempDir
    Path home;

    Pipeline p;

    @BeforeEach
    void open() {
        p = SamplesHome.ruled(home);
    }

    @AfterEach
    void close() {
        p.close();
    }

    /**
     * Per month, the sum of the amounts in the categories of the kinds that {@code kinds} holds, straight from
     * the view {@code allocation}. An amount without a category has no kind.
     */
    private Map<YearMonth, Long> allocated(Predicate<CategoryKind> kinds) {
        Map<Long, CategoryKind> byId = new HashMap<>();
        p.categories.all().forEach(c -> byId.put(c.id(), c.kind()));
        Map<YearMonth, Long> out = new HashMap<>();
        p.db.read(sql -> sql.query("SELECT a.category_id, substr(t.date, 1, 7) AS month, a.amount_cents "
                + "FROM allocation a JOIN txn_current t ON t.key = a.txn_key", r -> {
                    Long category = r.lngOrNull("category_id");
                    if (kinds.test(category == null ? null : byId.get(category))) {
                        out.merge(YearMonth.parse(r.str("month")), r.lng("amount_cents"), Long::sum);
                    }
                    return null;
                }));
        return out;
    }

    /** Per month, the money in that nothing gives a category, straight from the ledger and the cache. */
    private Map<YearMonth, Long> moneyIn() {
        Map<YearMonth, Long> out = new HashMap<>();
        p.db.read(sql -> sql.query("SELECT substr(t.date, 1, 7) AS month, SUM(tt.total_cents) AS cents "
                + "FROM txn_total tt JOIN txn_class c ON c.txn_key = tt.txn_key "
                + "JOIN txn_current t ON t.key = tt.txn_key WHERE c.source = 'money_in' GROUP BY month",
                r -> out.put(YearMonth.parse(r.str("month")), r.lng("cents"))));
        return out;
    }

    private static long count(List<MonthView> views, Predicate<MonthView> holds) {
        return views.stream().filter(holds).count();
    }

    private static List<BudgetFigures> figures(List<MonthView> views, long categoryId) {
        return views.stream().flatMap(v -> v.groups().stream()).flatMap(g -> g.lines().stream())
                .filter(l -> l.category().id() == categoryId).map(MonthView.Line::figures).toList();
    }

    /** The months after the first in which the category carries in what the month before left, or nothing. */
    private static List<Long> carries(List<MonthView> views, long categoryId) {
        List<BudgetFigures> its = figures(views, categoryId);
        assertEquals(views.size(), its.size());
        return List.of(
                IntStream.range(1, its.size()).filter(i -> its.get(i - 1).remaining() != 0
                        && its.get(i).carryIn() == its.get(i - 1).remaining()).count(),
                IntStream.range(1, its.size()).filter(i -> its.get(i - 1).remaining() != 0
                        && its.get(i).carryIn() == 0).count());
    }

    @Test
    void underAPlanWhatTheBudgetsAndDiscretionaryHaveLeftIsWhatThePlanHasLeft(@TempDir Path folder) {
        try (Pipeline planned = SamplesHome.planned(folder)) {
            Plan plan = planned.budgets.plan();
            YearMonth start = plan.start().orElseThrow();
            List<MonthView> all = planned.budgets.months(planned.budgets.span().orElseThrow());
            List<MonthView> views = all.stream().filter(v -> !v.month().isBefore(start)).toList();
            assertEquals(List.of(36, 33, 3L), List.of(all.size(), views.size(),
                    count(all, v -> v.total() == null && v.discretionary() == null)),
                    "months, months of the plan, months before it without a total or discretionary");

            assertEquals(List.of(), planned.monthsOffThePlan(planned.budgets.span().orElseThrow()));
            assertEquals(views.size(), count(views,
                    v -> v.total() == plan.inForce(v.month()).orElseThrow().amountCents()
                            && v.discretionary().target() == v.total() - v.summary().budgeted()
                            && v.discretionary().spent() == v.summary().unbudgeted() + v.summary().uncategorized()),
                    "months where discretionary has the total less the budgets and spent what no budget did");
            assertEquals(List.of(12L, 21L), List.of(count(views, v -> v.total() == 400000),
                    count(views, v -> v.total() == 450000)), "months under the first total and under the second");

            assertEquals(List.of(0L, 0L, 0L), List.of(
                    figures(views, planned.category("Groceries")).getFirst().carryIn(),
                    figures(views, planned.category("Shopping")).getFirst().carryIn(),
                    views.getFirst().discretionary().carryIn()), "nothing is carried into the plan's first month");
            long januaries = views.stream().skip(1).filter(v -> v.month().getMonthValue() == 1).count();
            assertEquals(List.of(List.of(32L, 0L), List.of(0L, 32L), List.of(32 - januaries, januaries)), List.of(
                    carries(views, planned.category("Groceries")), carries(views, planned.category("Dining Out")),
                    carries(views, planned.category("Shopping"))),
                    "months a budget carries what it had left and months it does not, for always, month and year");
        }
    }

    @Test
    void everyCountedCentIsInTheSummaryOnceAndTheMatrixTotalsAreTheMonthSummaries() {
        MonthRange span = p.budgets.span().orElseThrow();
        int months = span.months().size();
        YearMonth start = span.first().plusMonths(2);
        p.budgets.setBudget(p.category("Groceries"), span.first(), 60000, Keeps.ALWAYS);
        p.budgets.setBudget(p.category("Dining Out"), start, 20000, Keeps.MONTH);
        p.budgets.setBudget(p.category("Shopping"), start, 50000, Keeps.ALWAYS);
        p.budgets.endBudget(p.category("Shopping"), span.last().minusMonths(1));

        List<MonthView> views = p.budgets.months(span);
        assertEquals(span.months(), views.stream().map(MonthView::month).toList());
        Map<YearMonth, Long> counted = allocated(k -> k == null || k.counts());
        Map<YearMonth, Long> uncounted = allocated(k -> k == CategoryKind.TRANSFER || k == CategoryKind.EXCLUDED);
        Map<YearMonth, Long> moneyIn = moneyIn();

        assertEquals(months, count(views, v -> v.summary().spending() == -counted.getOrDefault(v.month(), 0L)),
                "months where spending is minus the sum of the counted amounts");
        assertEquals(months, count(views, v -> v.transfers() + v.excluded()
                        == uncounted.getOrDefault(v.month(), 0L)),
                "months where transfers and excluded are the rest");
        assertEquals(months, count(views, v -> v.summary().budgets().equals(v.groups().stream()
                        .map(MonthView.Group::subtotal).reduce(BudgetFigures.ZERO, BudgetFigures::plus))),
                "months where the group subtotals add up to the summary");

        long groceries = p.category("Groceries");
        List<BudgetFigures> rolled = views.stream().flatMap(v -> v.groups().stream())
                .flatMap(g -> g.lines().stream()).filter(l -> l.category().id() == groceries)
                .map(MonthView.Line::figures).toList();
        assertEquals(months, rolled.size());
        assertEquals(months - 1, IntStream.range(1, months)
                .filter(i -> rolled.get(i).carryIn() == rolled.get(i - 1).remaining()).count(),
                "months that carry in what the month before left");

        SpendingReport report = p.budgets.spending(Period.of(span.last()).upTo(months));
        assertEquals(span.months().stream().map(Period::of).toList(), report.periods());
        long agree = 0;
        for (int i = 0; i < months; i++) {
            MonthView.Summary s = views.get(i).summary();
            if (report.spending().byPeriod().get(i) == s.spending()
                    && report.uncategorized().byPeriod().get(i) == s.uncategorized()
                    && report.transfers().byPeriod().get(i) == views.get(i).transfers()
                    && report.excluded().byPeriod().get(i) == views.get(i).excluded()) {
                agree++;
            }
        }
        assertEquals(months, agree, "months where the matrix totals are the month summary");
        long rows = report.groups().stream().mapToLong(g -> g.rows().size()).sum();
        long rowsThatAddUp = report.groups().stream().flatMap(g -> g.rows().stream())
                .filter(r -> r.amounts().byPeriod().stream().mapToLong(Long::longValue).sum() == r.amounts().total())
                .count();
        assertEquals(rows, rowsThatAddUp);
        assertEquals(true, report.spending().total() == report.groups().stream()
                .mapToLong(g -> g.subtotal().total()).sum() + report.uncategorized().total());
        assertEquals(true, report.spending().total() == -counted.values().stream().mapToLong(Long::longValue).sum());

        long ledger = p.db.read(sql -> sql.one("SELECT SUM(total_cents) AS n FROM txn_total", r -> r.lng("n")))
                .orElseThrow();
        long payments = p.db.read(sql -> sql.one("SELECT SUM(tt.total_cents) AS n FROM txn_total tt "
                + "JOIN txn_class c ON c.txn_key = tt.txn_key WHERE c.source = 'payment'", r -> r.lng("n")))
                .orElseThrow();
        assertEquals(true, payments != 0 && ledger == payments - report.spending().total()
                        + moneyIn.values().stream().mapToLong(Long::longValue).sum()
                        + views.stream().mapToLong(v -> v.transfers() + v.excluded()).sum(),
                "the whole ledger is spending, transfers, excluded, money in and the card payments");

        assertEquals(List.of(36, 2, 4L), List.of(months, report.groups().size(), rows),
                "months, groups, expense rows");
        assertEquals(List.of(36L, 32L, 5L, 17L), List.of(
                count(views, v -> !v.groups().isEmpty()),
                count(views, v -> v.groups().stream().mapToInt(g -> g.lines().size()).sum() == 3),
                count(views, v -> !v.unbudgeted().isEmpty()),
                count(views, v -> v.transfers() != 0)),
                "months with a budget, with all three, with unbudgeted spending, with transfers");
        assertEquals(0, count(views, v -> v.excluded() != 0));
    }
}
