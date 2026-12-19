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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.model.DomainException;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class BudgetCalculatorTest {
    private static final long CATEGORY = 7;
    private static final YearMonth JAN = YearMonth.of(2026, 1);

    /** The categories of the worked example of 03 §4.2, one of each {@link Keeps}. */
    private static final long GROCERIES = 1;
    private static final long HOME_CARE = 2;
    private static final long HEALTH = 3;
    private static final List<BudgetRow> EXAMPLE = List.of(new BudgetRow(GROCERIES, JAN, 80_000L, Keeps.MONTH),
            new BudgetRow(HOME_CARE, JAN, 50_000L, Keeps.ALWAYS), new BudgetRow(HEALTH, JAN, 30_000L, Keeps.YEAR));
    /** What Groceries, Home Care, Health and everything else spent in January and in February, in dollars. */
    private static final long[][] SPENT = {{700, 0, 100, 4000}, {850, 200, 0, 4500}};
    private static final String JANUARY =
            "6000 | 800 0 800 700 100 | 500 0 500 0 500 | 300 0 300 100 200 | 4400 0 4400 4000 400";
    private static final String FEBRUARY =
            "6000 | 800 0 800 850 -50 | 500 500 1000 200 800 | 300 200 500 0 500 | 4400 500 4900 4500 400";

    private final BudgetCalculator calculator = new BudgetCalculator();

    private static YearMonth month(int number) {
        return JAN.plusMonths(number - 1);
    }

    private static BudgetRow row(int startMonth, long dollars, Keeps keeps) {
        return new BudgetRow(CATEGORY, month(startMonth), dollars * 100, keeps);
    }

    private static BudgetRow end(int startMonth) {
        return BudgetRow.end(CATEGORY, month(startMonth));
    }

    /** Dollars spent in January, February and so on. */
    private static Map<YearMonth, Long> spent(long... dollars) {
        Map<YearMonth, Long> out = new HashMap<>();
        for (int i = 0; i < dollars.length; i++) {
            out.put(month(i + 1), dollars[i] * 100);
        }
        return out;
    }

    /**
     * Each month from {@code first} to {@code last} as {@code target carry-in available spent remaining} in
     * dollars, or {@code - spent} for a month without a target.
     */
    private List<String> table(List<BudgetRow> rows, Map<YearMonth, Long> spent, int first, int last) {
        List<String> out = new ArrayList<>();
        for (BudgetCalculator.Month m : calculator.months(Plan.NONE, rows, Map.of(CATEGORY, spent), spent,
                new MonthRange(month(first), month(last)))) {
            assertEquals(month(first + out.size()), m.month());
            assertNull(m.total());
            assertNull(m.discretionary());
            BudgetFigures b = m.budgets().get(CATEGORY);
            out.add(b == null ? "- " + spent.getOrDefault(m.month(), 0L) / 100 : figures(b));
        }
        return out;
    }

    /** {@code target carry-in available spent remaining} in dollars. */
    private static String figures(BudgetFigures b) {
        return b.target() / 100 + " " + b.carryIn() / 100 + " " + b.available() / 100 + " " + b.spent() / 100 + " "
                + b.remaining() / 100;
    }

    private static Plan plan(long... startMonthThenDollars) {
        List<PlanTotal> totals = new ArrayList<>();
        for (int i = 0; i < startMonthThenDollars.length; i += 2) {
            totals.add(new PlanTotal(month((int) startMonthThenDollars[i]), startMonthThenDollars[i + 1] * 100));
        }
        return new Plan(totals);
    }

    /** What each of the three categories spent by month, and everything that counts by month. */
    private record Spent(Map<Long, Map<YearMonth, Long>> byCategory, Map<YearMonth, Long> spending) {
        /** {@code dollars} holds, for January, February and so on, what the three and everything else spent. */
        static Spent of(long[][] dollars) {
            Map<Long, Map<YearMonth, Long>> byCategory = new HashMap<>();
            Map<YearMonth, Long> spending = new HashMap<>();
            for (int m = 0; m < dollars.length; m++) {
                for (int c = 0; c < dollars[m].length; c++) {
                    byCategory.computeIfAbsent(c + 1L, id -> new HashMap<>()).put(month(m + 1), dollars[m][c] * 100);
                    spending.merge(month(m + 1), dollars[m][c] * 100, Long::sum);
                }
            }
            byCategory.remove(4L);
            return new Spent(byCategory, spending);
        }
    }

    /**
     * Each month from {@code first} to {@code last} as its total, the figures of Groceries, of Home Care and of
     * Health, and those of discretionary, with {@code -} for what the month does not have. {@code dollars} is
     * what {@link Spent#of} takes. Checks the invariant of 03 §4.2 in every month of the plan.
     */
    private List<String> planned(Plan plan, List<BudgetRow> rows, long[][] dollars, int first, int last) {
        Spent spent = Spent.of(dollars);
        Map<YearMonth, Long> spending = spent.spending();
        List<String> out = new ArrayList<>();
        for (BudgetCalculator.Month m : calculator.months(plan, rows, spent.byCategory(), spending,
                new MonthRange(month(first), month(last)))) {
            assertEquals(month(first + out.size()), m.month());
            List<String> cells = new ArrayList<>();
            cells.add(m.total() == null ? "-" : Long.toString(m.total() / 100));
            for (long category : List.of(GROCERIES, HOME_CARE, HEALTH)) {
                cells.add(m.budgets().containsKey(category) ? figures(m.budgets().get(category)) : "-");
            }
            cells.add(m.discretionary() == null ? "-" : figures(m.discretionary()));
            out.add(String.join(" | ", cells));
            if (m.total() != null) {
                long left = new MonthRange(plan.start().orElseThrow(), m.month()).months().stream().mapToLong(
                        p -> plan.inForce(p).orElseThrow().amountCents() - spending.getOrDefault(p, 0L)).sum();
                assertEquals(left, m.budgeted().remaining() + m.discretionary().remaining(), "in " + m.month());
            }
        }
        return out;
    }

    private Ahead ahead(Plan plan, List<BudgetRow> rows, long[][] dollars, int current, int months) {
        return ahead(plan, rows, dollars, Map.of(), current, months);
    }

    /** {@code spread} is what the parts of spread purchases that no budget holds come to, by month. */
    private Ahead ahead(Plan plan, List<BudgetRow> rows, long[][] dollars, Map<YearMonth, Long> spread, int current,
            int months) {
        Spent spent = Spent.of(dollars);
        return calculator.ahead(plan, rows, spent.byCategory(), spent.spending(), spread, month(current), months);
    }

    /** Each line as {@code month total budgeted adds ahead likely} in dollars, {@code -} for no likely. */
    private static List<String> lines(Ahead ahead) {
        return ahead.months().stream().map(l -> l.month() + " " + l.total() / 100 + " " + l.budgeted() / 100 + " "
                + l.adds() / 100 + " " + l.ahead() / 100 + " " + (l.likely() == null ? "-" : l.likely() / 100))
                .toList();
    }

    @Test
    void theWorkedExampleOfThePlan() {
        assertEquals(List.of(JANUARY, FEBRUARY), planned(plan(1, 6000), EXAMPLE, SPENT, 1, 2));
    }

    @Test
    void inJanuaryWhatABudgetKeptForTheYearIsInTheCarryOfDiscretionary() {
        assertEquals(List.of(
                "6000 | 800 0 800 0 800 | 500 5300 5800 0 5800 | 300 3200 3500 0 3500 | 4400 47150 51550 0 51550",
                "6000 | 800 0 800 0 800 | 500 5800 6300 0 6300 | 300 0 300 0 300 | 4400 55850 60250 0 60250"),
                planned(plan(1, 6000), EXAMPLE, SPENT, 12, 13));
    }

    @Test
    void theWorkedExampleLookedAheadFromFebruary() {
        Ahead ahead = ahead(plan(1, 6000), EXAMPLE, SPENT, 2, 12);
        assertEquals(List.of(month(2), JAN, "4400 500 4900 4500 400"),
                List.of(ahead.current(), ahead.planStart(), figures(ahead.discretionary())));
        assertEquals(new Ahead.Usual(400_000, MonthRange.of(JAN)), ahead.usual());
        // Of the 400 left, the 50 that Groceries has overspent is as good as gone. Each month adds 4,400; at the
        // usual 4,000 a month, 400 of it stays. In January Health gives back 500.
        assertEquals(List.of(
                "2026-03 6000 1600 4400 4750 750",
                "2026-04 6000 1600 4400 9150 1150",
                "2026-05 6000 1600 4400 13550 1550",
                "2026-06 6000 1600 4400 17950 1950",
                "2026-07 6000 1600 4400 22350 2350",
                "2026-08 6000 1600 4400 26750 2750",
                "2026-09 6000 1600 4400 31150 3150",
                "2026-10 6000 1600 4400 35550 3550",
                "2026-11 6000 1600 4400 39950 3950",
                "2026-12 6000 1600 4400 44350 4350",
                "2027-01 6000 1600 4400 49250 5250",
                "2027-02 6000 1600 4400 53650 5650"), lines(ahead));
    }

    @Test
    void thePartsOfSpreadPurchasesComeOffTheMonthsAheadTheyAreDatedInAndAreNotInTheUsualSpending() {
        // Of everything else, 300 a month from January to April is the parts of a spread purchase.
        Map<YearMonth, Long> parts = Map.of(month(1), 30_000L, month(2), 30_000L, month(3), 30_000L,
                month(4), 30_000L);
        Ahead plain = ahead(plan(1, 6000), EXAMPLE, SPENT, 2, 4);
        Ahead spread = ahead(plan(1, 6000), EXAMPLE, SPENT, parts, 2, 4);
        // February's part is in what February spent and comes off nothing again.
        assertEquals(plain.discretionary(), spread.discretionary());
        // Of the 4,000 of January 300 was a part: 3,700 is usual, and likely is less that each month.
        assertEquals(new Ahead.Usual(370_000, MonthRange.of(JAN)), spread.usual());
        assertEquals(List.of("2026-03 6000 1600 4400 4750 750", "2026-04 6000 1600 4400 9150 1150",
                "2026-05 6000 1600 4400 13550 1550", "2026-06 6000 1600 4400 17950 1950"), lines(plain));
        assertEquals(List.of("2026-03 6000 1600 4400 4450 750", "2026-04 6000 1600 4400 8550 1150",
                "2026-05 6000 1600 4400 12950 1850", "2026-06 6000 1600 4400 17350 2550"), lines(spread));
        assertEquals(List.of(30_000L, 30_000L, 0L, 0L), spread.months().stream().map(Ahead.Line::spread).toList());
        assertEquals(List.of(0L, 0L, 0L, 0L), plain.months().stream().map(Ahead.Line::spread).toList());
    }

    @Test
    void whatABudgetThatKeepsNothingHasOverspentInTheCurrentMonthCountsAgainstWhatIsAheadAndNothingElseDoes() {
        // February as in the example, but with Groceries spent exactly: nothing is overspent.
        List<Ahead.Line> exactly = february(800, 200, 0);
        assertEquals(exactly, february(700, 200, 0), "what Groceries has left is not counted");
        assertEquals(exactly.stream().map(l -> new Ahead.Line(l.month(), l.total(), l.budgeted(), l.adds(), 0,
                l.ahead() - 5_000, l.likely() - 5_000)).toList(), february(850, 200, 0), "overspent by 50");
        assertEquals(exactly, february(800, 1500, 0), "Home Care keeps its overspending for good");
        // Health keeps for the year: the 200 it has overspent, in place of the 500 it had left, comes in January.
        List<Ahead.Line> health = february(800, 200, 700);
        assertEquals(exactly.subList(0, 10), health.subList(0, 10));
        assertEquals(List.of(exactly.get(10).ahead() - 70_000, exactly.get(11).ahead() - 70_000),
                List.of(health.get(10).ahead(), health.get(11).ahead()));
    }

    /** The example looked ahead twelve months from February, with what the three categories spent in it. */
    private List<Ahead.Line> february(long groceries, long homeCare, long health) {
        return ahead(plan(1, 6000), EXAMPLE, new long[][] {SPENT[0], {groceries, homeCare, health, 4500}}, 2, 12)
                .months();
    }

    @Test
    void whatIsAheadIsWhatTheMonthsHaveLeftWhenTheyComeWithTheBudgetsSpentExactlyAndNothingElse() {
        // In the current month Groceries is spent exactly, then overspent by 100.
        for (long groceries : new long[] {800, 900}) {
            long[][] dollars = new long[13][];
            dollars[0] = new long[] {groceries, 0, 100, 4000};
            for (int m = 1; m < dollars.length; m++) {
                dollars[m] = new long[] {800, 500, 300, 0};
            }
            Ahead ahead = ahead(plan(1, 6000), EXAMPLE, new long[][] {dollars[0]}, 1, 12);
            assertNull(ahead.usual(), "the plan has no whole month before the one it begins in");
            long over = groceries - 800;
            assertEquals(List.of("2026-02 6000 1600 4400 " + (4800 - over) + " -",
                    "2027-01 6000 1600 4400 " + (53400 - over) + " -"),
                    List.of(lines(ahead).getFirst(), lines(ahead).getLast()));
            Spent spent = Spent.of(dollars);
            assertEquals(calculator.months(plan(1, 6000), EXAMPLE, spent.byCategory(), spent.spending(),
                    new MonthRange(month(2), month(13))).stream().map(m -> m.discretionary().remaining()).toList(),
                    ahead.months().stream().map(Ahead.Line::ahead).toList(), "Groceries spent " + groceries);
        }
    }

    @Test
    void aTotalOrABudgetEnteredForALaterMonthChangesWhatTheMonthsAddFromThereOnAndNothingBefore() {
        List<String> base = lines(ahead(plan(1, 6000), EXAMPLE, SPENT, 2, 6));
        List<String> total = new ArrayList<>(base.subList(0, 3));
        total.addAll(List.of("2026-06 7000 1600 5400 18950 2950", "2026-07 7000 1600 5400 24350 4350",
                "2026-08 7000 1600 5400 29750 5750"));
        assertEquals(total, lines(ahead(plan(1, 6000, 6, 7000), EXAMPLE, SPENT, 2, 6)));

        List<BudgetRow> rows = new ArrayList<>(EXAMPLE);
        rows.add(new BudgetRow(HEALTH, month(7), 50_000L, Keeps.YEAR));
        List<String> budget = new ArrayList<>(base.subList(0, 4));
        budget.addAll(List.of("2026-07 6000 1800 4200 22150 2150", "2026-08 6000 1800 4200 26350 2350"));
        assertEquals(budget, lines(ahead(plan(1, 6000), rows, SPENT, 2, 6)));
    }

    @Test
    void theUsualSpendingIsTheMeanOfUpToSixWholeMonthsOfThePlanBeforeTheCurrentOne() {
        long[] others = {4000, 4500, 4100, 4200, 4300, 4401, 3900, 4600};
        long[][] dollars = new long[others.length][];
        for (int m = 0; m < others.length; m++) {
            dollars[m] = new long[] {700, 0, 100, others[m]};
        }
        Ahead six = ahead(plan(1, 6000), EXAMPLE, dollars, 9, 2);
        assertEquals(new Ahead.Usual(425_017, new MonthRange(month(3), month(8))), six.usual(),
                "25,501.00 over six months, to the nearest cent");
        assertEquals(List.of(six.months().get(0).ahead() - 425_017, six.months().get(1).ahead() - 850_034),
                six.months().stream().map(Ahead.Line::likely).toList());
        assertEquals(new Ahead.Usual(425_000, new MonthRange(month(1), month(2))),
                ahead(plan(1, 6000), EXAMPLE, dollars, 3, 2).usual());
        assertEquals(new Ahead.Usual(450_000, MonthRange.of(month(2))),
                ahead(plan(2, 6000), EXAMPLE, dollars, 3, 2).usual(), "January is before the plan");
        assertNull(ahead(plan(3, 6000), EXAMPLE, dollars, 3, 2).usual());
    }

    @Test
    void fromDecemberWhatABudgetKeptForTheYearComesBackTheNextMonthAndOnlyOnce() {
        // As in the test of January above: by December Health has 3,500 left and discretionary 51,550.
        assertEquals(List.of("2027-01 6000 1600 4400 59450 59450", "2027-02 6000 1600 4400 63850 63850"),
                lines(ahead(plan(1, 6000), EXAMPLE, SPENT, 12, 2)));
    }

    @Test
    void withoutATotalInTheCurrentMonthThereIsNothingToLookAheadFrom() {
        assertEquals(new Ahead(month(2), null, null, null, List.of()), ahead(Plan.NONE, EXAMPLE, SPENT, 2, 12));
        assertEquals(new Ahead(month(2), month(3), null, null, List.of()),
                ahead(plan(3, 6000), EXAMPLE, SPENT, 2, 12));
    }

    @Test
    void beforeThePlanBeginsBudgetsCarryAsWithoutOneAndNothingIsCarriedIntoItsFirstMonth() {
        long[][] spent = {SPENT[0], SPENT[1], {100, 50, 0, 1000}};
        assertEquals(List.of(
                "- | 800 0 800 700 100 | 500 0 500 0 500 | 300 0 300 100 200 | -",
                "- | 800 0 800 850 -50 | 500 500 1000 200 800 | 300 200 500 0 500 | -",
                "6000 | 800 0 800 100 700 | 500 0 500 50 450 | 300 0 300 0 300 | 4400 0 4400 1000 3400",
                "6000 | 800 0 800 0 800 | 500 450 950 0 950 | 300 300 600 0 600 | 4400 4100 8500 0 8500"),
                planned(plan(3, 6000), EXAMPLE, spent, 1, 4));
    }

    @Test
    void aTotalChangedFromALaterMonthLeavesTheEarlierMonthsAsTheyWere() {
        assertEquals(List.of(JANUARY, FEBRUARY,
                "5000 | 800 0 800 0 800 | 500 800 1300 0 1300 | 300 500 800 0 800 | 3400 350 3750 0 3750"),
                planned(plan(3, 5000, 1, 6000), EXAMPLE, SPENT, 1, 3));
    }

    @Test
    void aTotalSmallerThanTheBudgetsMakesTheTargetOfDiscretionaryNegative() {
        assertEquals(List.of(
                "1000 | 800 0 800 700 100 | 500 0 500 0 500 | 300 0 300 100 200 | -600 0 -600 4000 -4600"),
                planned(plan(1, 1000), EXAMPLE, SPENT, 1, 1));
    }

    @Test
    void aCorrectionToAnOldMonthReachesTheCarryOfEveryLaterOne() {
        String march = "6000 | 800 0 800 0 800 | 500 800 1300 0 1300 | 300 500 800 0 800 | 4400 350 4750 0 4750";
        assertEquals(List.of(FEBRUARY, march), planned(plan(1, 6000), EXAMPLE, SPENT, 2, 3));
        long[][] corrected = {{700, 0, 100, 4100}, SPENT[1]};
        assertEquals(List.of(
                "6000 | 800 0 800 850 -50 | 500 500 1000 200 800 | 300 200 500 0 500 | 4400 400 4800 4500 300",
                "6000 | 800 0 800 0 800 | 500 800 1300 0 1300 | 300 500 800 0 800 | 4400 250 4650 0 4650"),
                planned(plan(1, 6000), EXAMPLE, corrected, 2, 3));
    }

    @Test
    void whatABudgetThatEndsHadLeftGoesBackToDiscretionary() {
        List<BudgetRow> rows = new ArrayList<>(EXAMPLE);
        rows.add(BudgetRow.end(HOME_CARE, month(3)));
        assertEquals(List.of(FEBRUARY,
                "6000 | 800 0 800 0 800 | - | 300 500 800 0 800 | 4900 1150 6050 0 6050"),
                planned(plan(1, 6000), rows, SPENT, 2, 3));
    }

    @Test
    void withoutAPlanABudgetThatKeepsForTheYearCarriesIntoJanuary() {
        assertEquals(List.of("300 0 300 0 300", "300 300 600 0 600"),
                table(List.of(row(12, 300, Keeps.YEAR)), Map.of(), 12, 13));
    }

    @Test
    void thePlanIsItsTotalsEachInForceFromItsMonthUntilALaterOne() {
        Plan plan = plan(3, 5000, 1, 6000);
        assertEquals(Optional.of(JAN), plan.start());
        assertEquals(Optional.empty(), plan.inForce(JAN.minusMonths(1)));
        assertEquals(Optional.of(new PlanTotal(JAN, 600_000)), plan.inForce(month(2)));
        assertEquals(Optional.of(new PlanTotal(month(3), 500_000)), plan.inForce(month(30)));
        assertEquals(Optional.empty(), Plan.NONE.start());
        assertEquals(Optional.empty(), Plan.NONE.inForce(JAN));
        assertEquals("A total cannot be less than zero.",
                assertThrows(DomainException.class, () -> new PlanTotal(JAN, -1)).getMessage());
        assertThrows(IllegalArgumentException.class, () -> plan(1, 6000, 1, 5000));
    }

    @Test
    void theWorkedExampleOfTheDesign() {
        assertEquals(List.of("400 0 400 350 50", "400 50 450 480 -30", "400 -30 370 300 70"),
                table(List.of(row(1, 400, Keeps.ALWAYS)), spent(350, 480, 300), 1, 3));
    }

    @Test
    void aBudgetThatKeepsForTheMonthStartsEveryMonthFromItsTarget() {
        assertEquals(List.of("400 0 400 350 50", "400 0 400 480 -80", "400 0 400 300 100"),
                table(List.of(row(1, 400, Keeps.MONTH)), spent(350, 480, 300), 1, 3));
    }

    @Test
    void keepingAlwaysFromPartWayCarriesFromTheMonthBeforeAndKeepingForTheMonthAgainCarriesNothing() {
        List<BudgetRow> rows = List.of(row(1, 400, Keeps.MONTH), row(3, 400, Keeps.ALWAYS), row(5, 400, Keeps.MONTH));
        assertEquals(List.of("400 0 400 350 50", "400 0 400 480 -80", "400 -80 320 300 20", "400 20 420 100 320",
                "400 0 400 100 300"), table(rows, spent(350, 480, 300, 100, 100), 1, 5));
    }

    @Test
    void aNegativeCarryGrowsUntilItIsPaidBack() {
        assertEquals(List.of("100 0 100 250 -150", "100 -150 -50 20 -70", "100 -70 30 0 30"),
                table(List.of(row(1, 100, Keeps.ALWAYS)), spent(250, 20), 1, 3));
    }

    @Test
    void aBudgetStartsMidHistoryChangesAmountEndsAndStartsAgain() {
        List<BudgetRow> rows = List.of(row(6, 250, Keeps.ALWAYS), end(5), row(2, 100, Keeps.ALWAYS),
                row(4, 200, Keeps.ALWAYS));
        assertEquals(List.of(
                "- 30",
                "100 0 100 60 40",
                "100 40 140 150 -10",
                "200 -10 190 90 100",
                "- 70",
                "250 0 250 50 200",
                "250 200 450 0 450"), table(rows, spent(30, 60, 150, 90, 70, 50), 1, 7));
    }

    @Test
    void aMonthWithoutATargetBreaksTheCarry() {
        List<BudgetRow> rows = List.of(row(1, 100, Keeps.ALWAYS), end(2), row(3, 100, Keeps.ALWAYS));
        assertEquals(List.of("100 0 100 40 60", "- 0", "100 0 100 10 90", "100 90 190 0 190"),
                table(rows, spent(40, 0, 10), 1, 4));
    }

    @Test
    void aRangeThatStartsLaterStillCarriesFromTheFirstBudgetedMonth() {
        List<BudgetRow> rows = List.of(row(1, 400, Keeps.ALWAYS));
        assertEquals(List.of("400 -30 370 300 70"), table(rows, spent(350, 480, 300), 3, 3));
        assertEquals(List.of("400 870 1270 0 1270"), table(rows, spent(350, 480, 300), 6, 6));
    }

    @Test
    void aCorrectionToAnOldMonthReachesEveryLaterOne() {
        List<BudgetRow> rows = List.of(row(1, 400, Keeps.ALWAYS));
        assertEquals(List.of("400 50 450 480 -30", "400 -30 370 300 70"), table(rows, spent(350, 480, 300), 2, 3));
        assertEquals(List.of("400 100 500 480 20", "400 20 420 300 120"), table(rows, spent(300, 480, 300), 2, 3));
    }

    @Test
    void refundsMakeSpentNegativeAndRaiseWhatRemains() {
        assertEquals(List.of("100 0 100 -25 125", "100 125 225 0 225"),
                table(List.of(row(1, 100, Keeps.ALWAYS)), spent(-25), 1, 2));
    }

    @Test
    void aTargetOfZeroIsABudget() {
        assertEquals(List.of("0 0 0 15 -15", "0 -15 -15 0 -15"),
                table(List.of(row(1, 0, Keeps.ALWAYS)), spent(15), 1, 2));
    }

    @Test
    void withoutRowsOrBeforeTheFirstOneThereIsOnlySpent() {
        assertEquals(List.of("- 350", "- 480"), table(List.of(), spent(350, 480), 1, 2));
        assertEquals(List.of("- 350", "- 480"), table(List.of(row(3, 400, Keeps.ALWAYS)), spent(350, 480), 1, 2));
        assertEquals(List.of("- 350", "- 480"), table(List.of(end(1)), spent(350, 480), 1, 2));
    }

    @Test
    void theRowInForceIsTheLatestThatHasStartedUnlessItEndsTheBudget() {
        List<BudgetRow> rows = List.of(row(2, 100, Keeps.ALWAYS), row(4, 200, Keeps.MONTH), end(6));
        assertEquals(Optional.empty(), calculator.inForce(rows, month(1)));
        assertEquals(Optional.of(row(2, 100, Keeps.ALWAYS)), calculator.inForce(rows, month(2)));
        assertEquals(Optional.of(row(2, 100, Keeps.ALWAYS)), calculator.inForce(rows, month(3)));
        assertEquals(Optional.of(row(4, 200, Keeps.MONTH)), calculator.inForce(rows, month(5)));
        assertEquals(Optional.empty(), calculator.inForce(rows, month(6)));
        assertEquals(Optional.empty(), calculator.inForce(rows, month(30)));
    }

    @Test
    void rowsAreCheckedWhenMade() {
        assertEquals("A budget cannot be less than zero.", assertThrows(DomainException.class,
                () -> new BudgetRow(CATEGORY, JAN, -1L, Keeps.MONTH)).getMessage());
        assertEquals(end(1), new BudgetRow(CATEGORY, JAN, null, Keeps.ALWAYS));
        assertThrows(IllegalArgumentException.class,
                () -> table(List.of(row(1, 100, Keeps.ALWAYS), row(1, 200, Keeps.ALWAYS)), Map.of(), 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new MonthRange(month(2), month(1)));
        assertEquals(List.of(month(12), month(13), month(14)), new MonthRange(month(12), month(14)).months());
    }
}
