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
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntToLongFunction;
import java.util.stream.IntStream;

/**
 * Spending by category and period, in cents: a column for each of {@code columns}, which are months or years
 * in order (03 §4.1), or the one period of a table over any two dates (03 §4.3). {@code span} is the first
 * and the last month with a transaction as the report was built, null when there is none. {@code groups} hold
 * the expense categories with transactions in the columns, by {@code grp} in category order, each amount what
 * was spent (03 §4), so a refund is negative. {@code spending} is the column totals: the groups and the
 * uncategorised line. What does not count is in none of these: {@code transfers} and {@code excluded} are the
 * column totals of the categories of those kinds, signed as the ledger holds them. {@code budgeted} is what
 * the one period was budgeted, null unless the report is of one period of whole months; the categories it
 * names have a row also when they spent nothing.
 */
public record SpendingReport(List<Column> columns, MonthRange span, List<Group> groups, Line uncategorized,
        Line spending, Line transfers, Line excluded, Budgeted budgeted) {
    public SpendingReport {
        columns = List.copyOf(columns);
        groups = List.copyOf(groups);
    }

    /**
     * What the months of a period were budgeted (03 §4.3), the carries left out: by category id the sum of
     * its targets in the months that have one, and, when every one of the months has a total, those totals
     * summed and the sum of discretionary's targets and of what it spent. {@code total} and
     * {@code discretionary} are null when a month has no total.
     */
    public record Budgeted(Map<Long, Long> byCategory, Long total, BudgetFigures discretionary) {
        public Budgeted {
            byCategory = Map.copyOf(byCategory);
        }

        static Budgeted of(List<MonthView> months) {
            Map<Long, Long> byCategory = new HashMap<>();
            months.stream().flatMap(m -> m.groups().stream()).flatMap(g -> g.lines().stream())
                    .forEach(l -> byCategory.merge(l.category().id(), l.figures().target(), Long::sum));
            if (months.stream().anyMatch(m -> m.total() == null)) {
                return new Budgeted(byCategory, null, null);
            }
            return new Budgeted(byCategory, months.stream().mapToLong(MonthView::total).sum(), new BudgetFigures(
                    months.stream().mapToLong(m -> m.discretionary().target()).sum(), 0,
                    months.stream().mapToLong(m -> m.discretionary().spent()).sum()));
        }

        /** The category's targets against what it spent; null when no month of the period gives it a target. */
        public BudgetFigures of(long categoryId, long spent) {
            Long target = byCategory.get(categoryId);
            return target == null ? null : new BudgetFigures(target, 0, spent);
        }
    }

    /**
     * A period of the report, and the months of it that are in the span: {@code covered} is null when the
     * period has none of them.
     */
    public record Column(Period period, MonthRange covered) {
        /** Whether only a part of the period is covered. */
        public boolean partly() {
            return covered != null && !covered.equals(period.months());
        }
    }

    public List<Period> periods() {
        return columns.stream().map(Column::period).toList();
    }

    /** Whether the columns are years: a line then has a figure per month as well. */
    public boolean byYear() {
        return columns.getLast().period().isYear();
    }

    /** How many months the columns cover between them. */
    public int monthsCovered() {
        return columns.stream().mapToInt(c -> c.covered() == null ? 0 : c.covered().months().size()).sum();
    }

    /**
     * A line's total divided by the months the columns cover (03 §4.1), to the nearest cent; nothing when
     * they cover none.
     */
    public long perMonth(Line line) {
        int months = monthsCovered();
        return months == 0 ? 0 : BigDecimal.valueOf(line.total())
                .divide(BigDecimal.valueOf(months), 0, RoundingMode.HALF_UP).longValueExact();
    }

    /** One amount per column of the report, in its order, and their sum. */
    public record Line(List<Long> byPeriod, long total) {
        public Line {
            byPeriod = List.copyOf(byPeriod);
        }

        static Line of(int columns, IntToLongFunction amount) {
            List<Long> byPeriod = IntStream.range(0, columns).mapToObj(amount::applyAsLong).toList();
            return new Line(byPeriod, byPeriod.stream().mapToLong(Long::longValue).sum());
        }

        static Line sum(int columns, Collection<Line> lines) {
            return of(columns, i -> lines.stream().mapToLong(l -> l.byPeriod().get(i)).sum());
        }
    }

    public record Row(Category category, Line amounts) {}

    public record Group(String name, List<Row> rows, Line subtotal) {
        public Group {
            rows = List.copyOf(rows);
        }
    }
}
