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

package budget.core.store;

import budget.core.budget.CategoryTotals;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthlyTotals;
import budget.core.budget.Part;
import budget.core.budget.Period;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What reports read (03 §3): the view {@code allocation} by calendar month, and between two dates. A row
 * counts on its own date, which is its transaction's unless that is spread over months. Pending transactions
 * are in; hidden copies are already out of the view, and so are card payments and money in without a
 * category, which count for nothing (03 §5.5).
 */
public final class Allocations {
    private static final String DATED = " FROM allocation a WHERE a.date >= ? AND a.date < ?";

    /** The sum per category and month over the whole range. */
    public MonthlyTotals monthly(Sql sql, MonthRange range) {
        return monthly(sql, range, "");
    }

    /** The same of the parts of spread transactions alone, which may be dated after the last transaction. */
    public MonthlyTotals spreadMonthly(Sql sql, MonthRange range) {
        return monthly(sql, range, " AND a.parts > 1");
    }

    private static MonthlyTotals monthly(Sql sql, MonthRange range, String only) {
        return new MonthlyTotals(sql.query("SELECT a.category_id, substr(a.date, 1, 7) AS month, "
                        + "SUM(a.amount_cents) AS cents" + DATED + only + " GROUP BY a.category_id, month",
                r -> new MonthlyTotals.Entry(r.lngOrNull("category_id"), YearMonth.parse(r.str("month")),
                        r.lng("cents")), firstDay(range.first()), firstDay(range.last().plusMonths(1))));
    }

    /**
     * The sum per category over the rows dated from the first to the last day of the period, both
     * included (03 §4.3): what {@link #monthly} sums by month, by any two dates.
     */
    public CategoryTotals between(Sql sql, Period period) {
        record Sum(Long categoryId, long cents) {}

        Map<Long, Long> sums = new HashMap<>();
        sql.query("SELECT a.category_id, SUM(a.amount_cents) AS cents" + DATED + " GROUP BY a.category_id",
                r -> new Sum(r.lngOrNull("category_id"), r.lng("cents")), Text.of(period.first()),
                Text.of(period.last().plusDays(1))).forEach(s -> sums.put(s.categoryId(), s.cents()));
        return new CategoryTotals(sums);
    }

    /** The parts of every transaction that is spread over months, by transaction key, each in its order. */
    public Map<String, List<Part>> spread(Sql sql) {
        Map<String, List<Part>> out = new LinkedHashMap<>();
        sql.query("SELECT txn_key, part, parts, date, amount_cents FROM allocation WHERE parts > 1 "
                + "ORDER BY txn_key, part", r -> out.computeIfAbsent(r.str("txn_key"), key -> new ArrayList<>())
                        .add(new Part(r.integer("part"), r.integer("parts"), r.dateOrNull("date"),
                                r.lng("amount_cents"))));
        return out;
    }

    /** The first and the last month that have a transaction with a copy showing; empty without one. */
    public Optional<MonthRange> span(Sql sql) {
        return sql.one("SELECT MIN(t.date) AS first, MAX(t.date) AS last FROM txn_current t "
                        + "JOIN txn_total tt ON tt.txn_key = t.key WHERE tt.copies > 0",
                r -> Optional.ofNullable(r.dateOrNull("first"))
                        .map(first -> new MonthRange(YearMonth.from(first), YearMonth.from(r.dateOrNull("last")))))
                .orElseThrow();
    }

    private static String firstDay(YearMonth month) {
        return Text.of(month.atDay(1));
    }
}
