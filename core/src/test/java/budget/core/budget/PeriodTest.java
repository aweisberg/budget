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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.budget.MonthlyTotals.Entry;
import budget.core.budget.SpendingReport.Column;
import budget.core.budget.SpendingReport.Line;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.InventedCategory;
import budget.core.budget.Period.Named;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * A period of two dates and the ranges that have a name (03 §4.3), and the spending report with a column for
 * each month or year (03 §4.1): a year's figures are the sums of its months', and what a row comes to per
 * month is over the months the data covers.
 */
class PeriodTest {
    private static final YearMonth NOV = YearMonth.of(2025, 11);
    private static final YearMonth FEB = YearMonth.of(2026, 2);
    private static final Category FOOD = InventedCategory.of(1, "Food", CategoryKind.EXPENSE);
    private static final Category MOVED = InventedCategory.of(2, "Moved", CategoryKind.TRANSFER);

    private final BudgetReports reports = new BudgetReports(new BudgetCalculator());

    private static MonthRange months(String first, String last) {
        return new MonthRange(YearMonth.parse(first), YearMonth.parse(last));
    }

    /** The report with a column for each of the periods, which are whole months, from the totals by month. */
    private SpendingReport spending(List<Category> categories, MonthlyTotals totals, List<Period> periods,
            MonthRange span) {
        return reports.spending(categories, periods, periods.stream().map(p -> totals.over(p.months())).toList(),
                span);
    }

    private static Period dates(String first, String last) {
        return new Period(LocalDate.parse(first), LocalDate.parse(last));
    }

    private static Period at(Named range, String date) {
        return range.at(LocalDate.parse(date));
    }

    @Test
    void aMonthAndAYearAreTheirDates() {
        Period month = Period.of(FEB);
        Period year = Period.ofYear(2026);
        assertEquals(List.of(dates("2026-02-01", "2026-02-28"), dates("2026-01-01", "2026-12-31")),
                List.of(month, year));
        assertEquals(List.of(MonthRange.of(FEB), months("2026-01", "2026-12")), List.of(month.months(), year.months()));
        assertEquals(List.of(true, false, false, true), List.of(month.isMonth(), month.isYear(), year.isMonth(),
                year.isYear()));
        assertEquals(dates("2025-11-01", "2026-02-28"), Period.of(new MonthRange(NOV, FEB)));
        assertEquals(months("2025-12", "2026-01"), dates("2025-12-31", "2026-01-01").months());
        assertEquals(List.of(1L, 28L, 365L), List.of(dates("2026-02-09", "2026-02-09").days(), month.days(),
                year.days()));
        assertThrows(IllegalArgumentException.class, () -> dates("2026-02-02", "2026-02-01"));

        assertEquals(List.of(Period.of(NOV), Period.ofYear(2023)), List.of(month.plus(-3), year.plus(-3)));
        assertEquals(List.of(Period.of(YearMonth.of(2025, 12)), Period.of(YearMonth.of(2026, 1)), month),
                month.upTo(3));
        assertEquals(List.of(Period.ofYear(2025), year), year.upTo(2));
        assertTrue(Period.ofYear(2025).isBefore(year) && month.plus(-1).isBefore(month));
        assertFalse(year.isBefore(year) || year.isBefore(Period.ofYear(2025)) || month.isBefore(month));
    }

    @Test
    void eachNamedRangeIsItsDatesAtADate() {
        // 9 December 2026 is a Wednesday.
        String date = "2026-12-09";
        assertEquals(List.of(dates(date, date), dates("2026-12-07", "2026-12-13"), dates("2026-12-01", "2026-12-31"),
                dates("2026-10-01", "2026-12-31"), dates("2026-07-01", "2026-12-31"), dates("2026-01-01", date),
                dates("2026-01-01", "2026-12-31")), Stream.of(Named.values()).map(n -> at(n, date)).toList());
        // A week is Monday to Sunday: on a Monday it starts that day and on a Sunday it ends that day.
        assertEquals(List.of(dates("2026-12-07", "2026-12-13"), dates("2026-12-07", "2026-12-13")),
                List.of(at(Named.WEEK, "2026-12-07"), at(Named.WEEK, "2026-12-13")));
        assertEquals(List.of(dates("2025-12-29", "2026-01-04"), dates("2025-12-01", "2026-02-28"),
                dates("2025-09-01", "2026-02-28")),
                List.of(at(Named.WEEK, "2026-01-01"), at(Named.THREE_MONTHS, "2026-02-10"),
                        at(Named.SIX_MONTHS, "2026-02-10")));

        // The name a period has at a date is the first whose range it is there.
        LocalDate day = LocalDate.parse(date);
        for (Named name : Named.values()) {
            assertEquals(Optional.of(name), name.at(day).named(day));
        }
        assertEquals(List.of(Optional.empty(), Optional.empty(), Optional.of(Named.DAY)),
                List.of(dates("2026-12-02", "2026-12-09").named(day), Period.of(NOV).named(day),
                        dates("2026-01-01", "2026-01-01").named(LocalDate.parse("2026-01-01"))));
    }

    @Test
    void wholeMonthsMoveByTheirMonthsAndAnyOtherPeriodByItsDays() {
        // Month ends: 31, 28 and 30 days, and a February of 29.
        assertEquals(List.of(dates("2026-02-01", "2026-02-28"), dates("2025-12-01", "2025-12-31")),
                List.of(Period.of(YearMonth.of(2026, 1)).plus(1), Period.of(YearMonth.of(2026, 1)).plus(-1)));
        Period three = at(Named.THREE_MONTHS, "2026-01-15");
        assertEquals(List.of(dates("2025-11-01", "2026-01-31"), dates("2026-02-01", "2026-04-30"),
                dates("2025-08-01", "2025-10-31"), dates("2024-02-01", "2024-04-30")),
                List.of(three, three.plus(1), three.plus(-1), three.plus(-7)));
        assertEquals(List.of(dates("2023-03-01", "2023-08-31"), dates("2023-09-01", "2024-02-29")),
                List.of(at(Named.SIX_MONTHS, "2024-08-31").plus(-2), at(Named.SIX_MONTHS, "2024-08-31").plus(-1)));
        assertEquals(dates("2024-02-01", "2024-02-29"), Period.of(FEB).plus(-24));

        // A leap day.
        Period leap = at(Named.DAY, "2024-02-29");
        assertEquals(List.of(dates("2024-02-28", "2024-02-28"), dates("2024-03-01", "2024-03-01"),
                dates("2025-02-28", "2025-02-28")), List.of(leap.plus(-1), leap.plus(1), leap.plus(365)));
        // A week across a year's end.
        Period week = at(Named.WEEK, "2025-12-31");
        assertEquals(List.of(dates("2025-12-22", "2025-12-28"), dates("2025-12-29", "2026-01-04"),
                dates("2026-01-05", "2026-01-11")), List.of(week.plus(-1), week, week.plus(1)));
        // A week that begins on the first of a month is still a week, and a day on the first a day.
        assertEquals(List.of(dates("2026-06-08", "2026-06-14"), dates("2026-06-02", "2026-06-02")),
                List.of(at(Named.WEEK, "2026-06-01").plus(1), at(Named.DAY, "2026-06-01").plus(1)));
        // Any two dates, and a year to date that does not end with a month, move by their days.
        assertEquals(List.of(dates("2026-02-20", "2026-03-01"), dates("2026-03-12", "2026-03-21")),
                List.of(dates("2026-03-02", "2026-03-11").plus(-1), dates("2026-03-02", "2026-03-11").plus(1)));
        Period toDate = at(Named.YEAR_TO_DATE, "2026-03-09");
        assertEquals(List.of(68L, dates("2025-10-25", "2025-12-31")), List.of(toDate.days(), toDate.plus(-1)));
        assertEquals(dates("2025-10-01", "2025-12-31"), at(Named.YEAR_TO_DATE, "2026-03-31").plus(-1));
    }

    @Test
    void aPeriodIsAgainstTheBudgetWhenItIsWholeMonthsOrEndsInTheMonthThatIsNotOverYet() {
        LocalDate today = LocalDate.parse("2026-02-10");
        Optional<MonthRange> february = Optional.of(MonthRange.of(FEB));
        assertEquals(february, Period.of(FEB).budgetMonths(today), "the first to the last of a month");
        assertEquals(february, dates("2026-02-01", "2026-02-10").budgetMonths(today), "the first to today");
        assertEquals(february, dates("2026-02-01", "2026-02-20").budgetMonths(today), "to later this month");
        assertEquals(Optional.of(new MonthRange(NOV, FEB)), dates("2025-11-01", "2026-02-10").budgetMonths(today));
        assertEquals(Optional.of(months("2026-01", "2026-02")),
                at(Named.YEAR_TO_DATE, "2026-02-10").budgetMonths(today));
        assertEquals(Optional.of(months("2026-01", "2026-12")), Period.ofYear(2026).budgetMonths(today));
        assertEquals(Optional.of(months("2026-03", "2026-04")), dates("2026-03-01", "2026-04-30").budgetMonths(today));

        assertEquals(Optional.empty(), dates("2026-02-01", "2026-02-09").budgetMonths(today), "today is not in it");
        assertEquals(Optional.empty(), dates("2026-01-01", "2026-01-20").budgetMonths(today), "a past month in part");
        assertEquals(Optional.empty(), dates("2026-02-01", "2026-03-15").budgetMonths(today), "a later month in part");
        assertEquals(Optional.empty(), dates("2026-02-02", "2026-02-28").budgetMonths(today));
        assertEquals(Optional.empty(), dates("2026-02-10", "2026-02-10").budgetMonths(today), "a single day");
        assertEquals(Optional.empty(), at(Named.WEEK, "2026-02-10").budgetMonths(today));
        assertEquals(List.of(true, true, false, false), List.of(Period.of(FEB).wholeMonths(),
                Period.ofYear(2026).wholeMonths(), dates("2026-02-01", "2026-02-10").wholeMonths(),
                dates("2026-02-02", "2026-02-28").wholeMonths()));
    }

    @Test
    void aMonthSwitchesToItsYearAndAYearToItsLastMonthWithAnythingInIt() {
        assertEquals(Optional.of(Period.ofYear(2025)), Period.of(NOV).switched(FEB));
        assertEquals(Optional.of(Period.of(FEB)), Period.ofYear(2026).switched(FEB));
        assertEquals(Optional.of(Period.of(YearMonth.of(2025, 12))), Period.ofYear(2025).switched(FEB));
        assertEquals(Optional.of(Period.of(YearMonth.of(2027, 12))), Period.ofYear(2027).switched(FEB));
        assertEquals(Optional.of(Period.of(YearMonth.of(2026, 12))), Period.ofYear(2026).switched(null));
        assertEquals(List.of(Optional.empty(), Optional.empty()), List.of(
                Period.of(new MonthRange(NOV, FEB)).switched(FEB), dates("2026-02-02", "2026-02-08").switched(FEB)));
    }

    @Test
    void twoRangesOverlapInTheMonthsBothHold() {
        MonthRange year = Period.ofYear(2026).months();
        assertEquals(Optional.of(months("2026-01", "2026-02")), year.overlap(new MonthRange(NOV, FEB)));
        assertEquals(Optional.of(year), year.overlap(months("2025-01", "2027-06")));
        assertEquals(Optional.of(MonthRange.of(FEB)), year.overlap(MonthRange.of(FEB)));
        assertEquals(Optional.empty(), year.overlap(MonthRange.of(NOV)));
        assertEquals(Optional.empty(), MonthRange.of(NOV).overlap(year));
    }

    @Test
    void aReportByYearSumsTheMonthsOfEachYearAndSaysWhatTheDataCoversOfIt() {
        MonthlyTotals totals = new MonthlyTotals(List.of(new Entry(FOOD.id(), NOV, -100000),
                new Entry(FOOD.id(), NOV.plusMonths(1), -25000), new Entry(FOOD.id(), FEB.minusMonths(1), -33300),
                new Entry(null, FEB, -10000), new Entry(MOVED.id(), FEB, -70000)));
        MonthRange span = new MonthRange(NOV, FEB);
        List<Category> categories = List.of(FOOD, MOVED);
        SpendingReport byYear = spending(categories, totals, Period.ofYear(2026).upTo(2), span);
        SpendingReport byMonth = spending(categories, totals, Period.of(FEB).upTo(4), span);

        assertEquals(List.of(new Column(Period.ofYear(2025), months("2025-11", "2025-12")),
                new Column(Period.ofYear(2026), months("2026-01", "2026-02"))), byYear.columns());
        assertTrue(byYear.columns().stream().allMatch(Column::partly));
        assertTrue(byMonth.columns().stream().noneMatch(Column::partly));
        assertEquals(List.of(4, 4), List.of(byYear.monthsCovered(), byMonth.monthsCovered()));

        // Every line of the year's report is its line by month, two months to a year here.
        List<List<Line>> lines = List.of(byYear, byMonth).stream().map(r -> List.of(
                r.groups().getFirst().rows().getFirst().amounts(), r.groups().getFirst().subtotal(),
                r.uncategorized(), r.spending(), r.transfers())).toList();
        for (int i = 0; i < lines.getFirst().size(); i++) {
            Line year = lines.get(0).get(i);
            Line month = lines.get(1).get(i);
            assertEquals(IntStream.of(0, 2).mapToObj(m -> month.byPeriod().get(m) + month.byPeriod().get(m + 1))
                    .toList(), year.byPeriod(), "line " + i);
            assertEquals(month.total(), year.total());
        }
        assertEquals(List.of(125000L, 43300L), byYear.spending().byPeriod());

        // Per month is over the four months covered, not the twenty-four of two years.
        assertEquals(List.of(42075L, -17500L), List.of(byYear.perMonth(byYear.spending()),
                byYear.perMonth(byYear.transfers())));
    }

    @Test
    void aPeriodOfWholeMonthsIsAgainstWhatItsMonthsWereBudgetedWithoutTheCarries() {
        // Food has 400.00 a month from November and 500.00 from December; Health 100.00 a month, kept for the
        // year, and spends nothing; Outings has no budget. The plan is 3,000.00 a month.
        Category health = InventedCategory.of(3, "Health", CategoryKind.EXPENSE);
        Category outings = InventedCategory.of(4, "Outings", CategoryKind.EXPENSE);
        List<Category> categories = List.of(FOOD, MOVED, health, outings);
        List<BudgetRow> budgets = List.of(new BudgetRow(FOOD.id(), NOV, 40_000L, Keeps.MONTH),
                new BudgetRow(FOOD.id(), NOV.plusMonths(1), 50_000L, Keeps.MONTH),
                new BudgetRow(health.id(), NOV, 10_000L, Keeps.YEAR));
        YearMonth jan = NOV.plusMonths(2);
        MonthlyTotals totals = new MonthlyTotals(List.of(new Entry(FOOD.id(), NOV, -35_000),
                new Entry(FOOD.id(), NOV.plusMonths(1), -60_000), new Entry(FOOD.id(), jan, -47_000),
                new Entry(outings.id(), NOV.plusMonths(1), -20_000), new Entry(null, jan, -5_000),
                new Entry(MOVED.id(), jan, -70_000), new Entry(FOOD.id(), FEB, -99_900)));
        MonthRange months = new MonthRange(NOV, jan);
        Period period = Period.of(months);

        Plan plan = new Plan(List.of(new PlanTotal(NOV, 300_000)));
        SpendingReport report = over(categories, budgets, plan, totals, months);
        assertEquals(List.of(period), report.periods());
        assertEquals(List.of("Food 142000", "Health 0", "Outings 20000"), report.groups().getFirst().rows().stream()
                .map(r -> r.category().name() + " " + r.amounts().total()).toList());
        assertEquals(List.of(5_000L, 167_000L, -70_000L),
                List.of(report.uncategorized().total(), report.spending().total(), report.transfers().total()));
        // Food: 400 + 500 + 500 against 1,420 spent. Discretionary: 3,000 less the budgets, each month; it
        // spent what Outings and what has no category did. The total: 9,000 against 1,670.
        SpendingReport.Budgeted budgeted = report.budgeted();
        assertEquals(new SpendingReport.Budgeted(Map.of(FOOD.id(), 140_000L, health.id(), 30_000L), 900_000L,
                new BudgetFigures(730_000, 0, 25_000)), budgeted);
        assertEquals(List.of(-2_000L, 30_000L, 705_000L), List.of(budgeted.of(FOOD.id(), 142_000).remaining(),
                budgeted.of(health.id(), 0).remaining(), budgeted.discretionary().remaining()));
        assertNull(budgeted.of(outings.id(), 20_000));
        assertEquals(budgeted.total(), budgeted.byCategory().values().stream().mapToLong(Long::longValue).sum()
                + budgeted.discretionary().target());
        assertEquals(report.spending().total(), 142_000 + budgeted.discretionary().spent());

        // Without a total in every month there is no total and no discretionary; the budgets are as they were.
        for (Plan other : List.of(Plan.NONE, new Plan(List.of(new PlanTotal(NOV.plusMonths(1), 300_000))))) {
            assertEquals(new SpendingReport.Budgeted(budgeted.byCategory(), null, null),
                    over(categories, budgets, other, totals, months).budgeted());
        }
        // A period that is not whole months has no months to be against, and a category without spending no row.
        SpendingReport spendingOnly = reports.over(categories, period, totals.over(months), months, List.of());
        assertNull(spendingOnly.budgeted());
        assertEquals(List.of("Food", "Outings"), spendingOnly.groups().getFirst().rows().stream()
                .map(r -> r.category().name()).toList());
    }

    /** The report over the whole of {@code months}, against the budget of each of them. */
    private SpendingReport over(List<Category> categories, List<BudgetRow> budgets, Plan plan, MonthlyTotals totals,
            MonthRange months) {
        return reports.over(categories, Period.of(months), totals.over(months), months,
                reports.months(categories, budgets, plan, totals, months));
    }

    @Test
    void perMonthIsToTheNearestCentAndNothingWhereNoMonthIsCovered() {
        MonthlyTotals totals = new MonthlyTotals(List.of(new Entry(FOOD.id(), FEB, -3), new Entry(MOVED.id(), FEB, -3),
                new Entry(null, FEB, -1)));
        List<Period> year = Period.ofYear(2026).upTo(1);
        SpendingReport two = spending(List.of(FOOD, MOVED), totals, year, months("2026-02", "2026-03"));
        assertEquals(List.of(2L, -2L, 1L, 2L), List.of(two.perMonth(two.groups().getFirst().subtotal()),
                two.perMonth(two.transfers()), two.perMonth(two.uncategorized()),
                two.perMonth(two.spending())), "a half goes away from zero");

        for (MonthRange elsewhere : new MonthRange[] {null, MonthRange.of(NOV)}) {
            SpendingReport none = spending(List.of(FOOD, MOVED), totals, year, elsewhere);
            assertNull(none.columns().getFirst().covered());
            assertFalse(none.columns().getFirst().partly());
            assertEquals(List.of(0, 0L, 4L), List.of(none.monthsCovered(), none.perMonth(none.spending()),
                    none.spending().total()));
        }
        SpendingReport whole = spending(List.of(FOOD, MOVED), totals, year, months("2025-01", "2027-01"));
        assertEquals(List.of(false, 12), List.of(whole.columns().getFirst().partly(), whole.monthsCovered()));
    }
}
