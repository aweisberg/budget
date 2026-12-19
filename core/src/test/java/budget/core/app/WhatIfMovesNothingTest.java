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
import budget.core.app.BrowseService.TxnQuery;
import budget.core.app.BrowseService.TxnTotals;
import budget.core.budget.Ahead;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthView;
import budget.core.budget.Period;
import budget.core.budget.SpendingReport;
import budget.core.budget.WhatIfMonth;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A what-if mark changes no figure (03 §4.4). The samples under a plan, with a budget that keeps for good, one
 * for the year and one for the month: every figure of every month, what is ahead and the spending tables are
 * read, every transaction that can be marked is marked, and they are read again. The assertions compare months
 * and counts, so a failure names the months that moved.
 */
class WhatIfMovesNothingTest {
    @Test
    void markingEverySpendOfTheSamplesMovesNoFigureOfAnyMonth(@TempDir Path home) {
        try (Pipeline p = SamplesHome.planned(home)) {
            MonthRange span = p.budgets.span().orElseThrow();
            List<YearMonth> each = span.months();
            Period all = new Period(span.first().atDay(1), span.last().atEndOfMonth());
            List<Period> columns = Period.of(span.last()).upTo(each.size());

            List<MonthView> months = p.budgets.months(span);
            Ahead ahead = p.budgets.ahead(span.last(), 12);
            SpendingReport byMonth = p.budgets.spending(columns);
            SpendingReport whole = p.budgets.over(all, all.last());
            TxnTotals totals = p.browse.transactions(TxnQuery.of(all), Page.NONE).totals();

            List<Txn> spends = p.browse.transactions(TxnQuery.of(all)).stream().filter(Txn::canBeMarked).toList();
            spends.forEach(t -> p.whatIf.toggle(t.key()));

            List<MonthView> after = p.budgets.months(span);
            assertEquals(List.of(), IntStream.range(0, each.size()).filter(i -> !months.get(i).equals(after.get(i)))
                    .mapToObj(each::get).toList(), "months with a figure that moved: budget, rolled over, "
                    + "spent, left, discretionary, total");
            assertEquals(List.of(true, true, true), List.of(ahead.equals(p.budgets.ahead(span.last(), 12)),
                    byMonth.equals(p.budgets.spending(columns)), whole.equals(p.budgets.over(all, all.last()))),
                    "looking ahead, spending by month, spending over the whole span");
            TxnTotals marked = p.browse.transactions(TxnQuery.of(all), Page.NONE).totals();
            assertEquals(List.of(totals.count(), totals.counted(), totals.notCounted()),
                    List.of(marked.count(), marked.counted(), marked.notCounted()));

            // And the marks are all there, beside the figures: each month of the plan would have all of its
            // marked spending back, and the months between them hold every mark.
            assertEquals(List.of(spends.size(), true), List.of(marked.marked().count(), spends.size() > 1000));
            List<Optional<WhatIfMonth>> beside = after.stream().map(p.browse::withoutMarked).toList();
            assertEquals(List.of(each.size(), spends.size(), marked.marked().cents()), List.of(
                    (int) beside.stream().filter(Optional::isPresent).count(),
                    beside.stream().flatMap(Optional::stream).mapToInt(WhatIfMonth::count).sum(),
                    -beside.stream().flatMap(Optional::stream).mapToLong(WhatIfMonth::spent).sum()));
            assertEquals(List.of(), IntStream.range(0, each.size()).filter(i -> after.get(i).total() != null)
                    .filter(i -> beside.get(i).orElseThrow().total().without()
                            != beside.get(i).orElseThrow().total().asItIs() + beside.get(i).orElseThrow().spent())
                    .mapToObj(each::get).toList(), "months of the plan whose total would not have it all back");
        }
    }
}
