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

import budget.core.app.BrowseService.Txn;
import budget.core.budget.Ahead;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthView;
import budget.core.budget.Part;
import budget.core.budget.Period;
import budget.core.classify.Category;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The figures of the samples with two purchases spread over months (03 §3), beside the same home without a
 * spread: a figure of a period differs by the parts dated in it, less the whole of a purchase bought in it.
 * No test here writes, so both homes are opened once. Every assertion compares months, periods and counts, so
 * a failure prints no amount.
 */
class SamplesSpreadTest {
    @TempDir
    static Path withHome;
    @TempDir
    static Path withoutHome;

    static Pipeline with;
    static Pipeline without;
    /** Each spread purchase as it was bought, with its parts. */
    static Map<Txn, List<Part>> spread;
    /** From the first month with a transaction to the month after the last part. */
    static MonthRange months;

    @BeforeAll
    static void open() {
        with = SamplesHome.spread(withHome);
        without = SamplesHome.planned(withoutHome);
        spread = new LinkedHashMap<>();
        with.db.read(sql -> with.stores.allocations().spread(sql)).forEach(
                (key, parts) -> spread.put(without.browse.transaction(key).orElseThrow().txn(), parts));
        months = new MonthRange(with.budgets.span().orElseThrow().first(), spread.values().stream()
                .map(parts -> parts.getLast().month()).max(YearMonth::compareTo).orElseThrow().plusMonths(1));
    }

    @AfterAll
    static void close() {
        with.close();
        without.close();
    }

    /** What the spread adds to the spending of a period: the parts dated in it, less a purchase bought in it. */
    private static long moved(Period period, Txn purchase) {
        return -spread.get(purchase).stream().filter(p -> in(period, p.date())).mapToLong(Part::cents).sum()
                + (in(period, purchase.date()) ? purchase.totalCents() : 0);
    }

    private static boolean in(Period period, LocalDate date) {
        return !date.isBefore(period.first()) && !date.isAfter(period.last());
    }

    private static long moved(Period period) {
        return spread.keySet().stream().mapToLong(purchase -> moved(period, purchase)).sum();
    }

    /** What the month's view says was spent in a category, with a budget or without, or in none. */
    private static long spent(MonthView view, Category category) {
        if (category == null) {
            return view.summary().uncategorized();
        }
        return Stream.concat(
                view.groups().stream().flatMap(g -> g.lines().stream()).filter(l -> l.category().equals(category))
                        .map(l -> l.figures().spent()),
                view.unbudgeted().stream().filter(u -> u.category().equals(category))
                        .map(MonthView.Unbudgeted::spent)).findFirst().orElse(0L);
    }

    @Test
    void theTwoLargestSpendsAreEachTwelvePartsAMonthApartThatAddUpToThePurchase() {
        assertEquals(List.of(2, 46), List.of(spread.size(), months.months().size()));
        spread.forEach((purchase, parts) -> {
            assertEquals(IntStream.range(0, SamplesHome.SPREAD_MONTHS).mapToObj(purchase.date()::plusMonths).toList(),
                    parts.stream().map(Part::date).toList());
            assertEquals(true, purchase.totalCents() == parts.stream().mapToLong(Part::cents).sum());
        });
        // One has a budget for its category in every month of its parts, the other has no category.
        assertEquals(List.of("Dining Out", "none"), spread.keySet().stream()
                .map(t -> t.category() == null ? "none" : t.category().name()).sorted().toList());
        assertEquals(List.of(YearMonth.of(2024, 9), YearMonth.of(2025, 3)),
                spread.keySet().stream().map(t -> YearMonth.from(t.date())).sorted().toList());
    }

    @Test
    void aMonthCountsThePartsDatedInItAndTheMonthAfterTheLastPartCountsNone() {
        List<MonthView> spreadOut = with.budgets.months(months);
        List<MonthView> whole = without.budgets.months(months);
        List<String> off = new ArrayList<>();
        long differ = 0;
        long sum = 0;
        for (int i = 0; i < whole.size(); i++) {
            MonthView a = spreadOut.get(i);
            MonthView b = whole.get(i);
            Period month = Period.of(b.month());
            long more = a.summary().spending() - b.summary().spending();
            differ += more == 0 ? 0 : 1;
            sum += more;
            if (more != moved(month)) {
                off.add(b.month() + " spending");
            }
            for (Txn purchase : spread.keySet()) {
                if (spent(a, purchase.category()) - spent(b, purchase.category()) != moved(month, purchase)) {
                    off.add(b.month() + " spent in " + (purchase.category() == null ? "no category" : "its category"));
                }
            }
            if (a.transfers() != b.transfers() || a.excluded() != b.excluded()) {
                off.add(b.month() + " not counted");
            }
        }
        assertEquals(List.of(), off);
        // September 2024 to February 2026 differ, the month after is as it was, and the whole is the same.
        assertEquals(List.of(18L, 0L, true), List.of(differ, sum,
                spreadOut.getLast().summary().equals(whole.getLast().summary())));
    }

    @Test
    void lookingAheadIsLowerByThePartsOfThePurchaseWithoutABudgetAndTheUsualSpendingIsAsItWas() {
        YearMonth current = without.budgets.span().orElseThrow().last();
        assertEquals(current, with.budgets.span().orElseThrow().last(), "parts dated later are not transactions");
        Ahead spreadOut = with.budgets.ahead(current, 12);
        Ahead whole = without.budgets.ahead(current, 12);
        // The purchase without a category was bought before the months the usual spending is the mean of, and
        // its parts dated in them are left out of it.
        assertEquals(whole.usual(), spreadOut.usual());
        Txn outside = spread.keySet().stream().filter(t -> t.category() == null).findFirst().orElseThrow();
        List<Long> parts = whole.months().stream().map(l -> moved(Period.of(l.month()), outside)).toList();
        assertEquals(parts, spreadOut.months().stream().map(Ahead.Line::spread).toList());
        assertEquals(3, parts.stream().filter(cents -> cents != 0).count());
        // The parts of the purchase in Dining Out, nine of them ahead, are what its budget is taken to spend.
        long before = 0;
        for (int i = 0; i < 12; i++) {
            long more = spreadOut.months().get(i).ahead() - whole.months().get(i).ahead();
            if (i > 0) {
                assertEquals(true, before - more == parts.get(i), "month " + i);
            }
            before = more;
        }
    }

    @Test
    void theBudgetsAndDiscretionaryStillHaveLeftWhatThePlanHasLeftInEveryMonth() {
        assertEquals(List.of(), with.monthsOffThePlan(months));
        assertEquals(List.of(), without.monthsOffThePlan(months));
    }

    @Test
    void aPeriodOfWholeMonthsAndOneThatCutsAMonthCountThePartsDatedInThem() {
        List<Period> periods = new ArrayList<>(List.of(Period.of(months), Period.ofYear(2024), Period.ofYear(2025)));
        spread.forEach((purchase, parts) -> {
            LocalDate bought = purchase.date();
            YearMonth month = YearMonth.from(bought);
            periods.addAll(List.of(
                    Period.of(new MonthRange(month, month.plusMonths(2))),
                    Period.of(new MonthRange(month.plusMonths(1), month.plusMonths(SamplesHome.SPREAD_MONTHS))),
                    new Period(bought, bought),
                    new Period(bought.plusDays(1), parts.get(1).date()),
                    new Period(parts.get(1).date().plusDays(1), parts.get(2).date().minusDays(1)),
                    new Period(parts.get(3).date(), parts.get(3).date()),
                    new Period(bought.minusDays(40), parts.getLast().date().minusDays(1))));
        });
        assertEquals(List.of(), periods.stream().filter(period ->
                with.budgets.over(period, period.last()).spending().total()
                        - without.budgets.over(period, period.last()).spending().total() != moved(period)).toList());
        // All but the whole of the months and the days between two parts of the earlier purchase: the days
        // between two parts of the later one hold a part of the earlier.
        assertEquals(List.of(17, 15L), List.of(periods.size(),
                periods.stream().filter(period -> moved(period) != 0).count()));

        // By year, a year is its months summed.
        List<Period> years = Period.ofYear(2026).upTo(3);
        assertEquals(years.stream().map(SamplesSpreadTest::moved).toList(), IntStream.range(0, 3).mapToObj(i ->
                with.budgets.spending(years).spending().byPeriod().get(i)
                        - without.budgets.spending(years).spending().byPeriod().get(i)).toList());
    }
}
