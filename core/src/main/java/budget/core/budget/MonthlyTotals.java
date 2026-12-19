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
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The sum of the allocations (03 §3) of each category in each calendar month, in signed cents as the ledger
 * holds them: money out is negative. A null category id is the uncategorised line.
 */
public final class MonthlyTotals {
    /** {@code cents} of {@code categoryId} over the transactions dated in {@code month}. */
    public record Entry(Long categoryId, YearMonth month, long cents) {
        public Entry {
            Objects.requireNonNull(month, "month");
        }
    }

    public static final MonthlyTotals NONE = new MonthlyTotals(List.of());

    private static final NavigableMap<YearMonth, Long> EMPTY = new TreeMap<>();

    private final Map<Long, NavigableMap<YearMonth, Long>> byCategory = new HashMap<>();

    /** At most one entry per category and month. */
    public MonthlyTotals(Collection<Entry> entries) {
        for (Entry e : entries) {
            if (byCategory.computeIfAbsent(e.categoryId(), id -> new TreeMap<>()).put(e.month(), e.cents()) != null) {
                throw new IllegalArgumentException("two totals for one category in " + e.month());
            }
        }
    }

    /** Zero when nothing of the category is dated in the month. */
    public long cents(Long categoryId, YearMonth month) {
        return months(categoryId).getOrDefault(month, 0L);
    }

    /** Each category's total over the months of the range: the sum of {@link #cents} of each. */
    public CategoryTotals over(MonthRange range) {
        Map<Long, Long> sums = new HashMap<>();
        byCategory.forEach((id, months) -> {
            Collection<Long> in = months.subMap(range.first(), true, range.last(), true).values();
            if (!in.isEmpty()) {
                sums.put(id, in.stream().mapToLong(Long::longValue).sum());
            }
        });
        return new CategoryTotals(sums);
    }

    /** What the category spent by month (03 §4): minus its total, so a refund reduces it. */
    public Map<YearMonth, Long> spent(Long categoryId) {
        return months(categoryId).entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> -e.getValue()));
    }

    /** By month, then by category id with the uncategorised line first. */
    public List<Entry> entries() {
        return byCategory.entrySet().stream()
                .flatMap(c -> c.getValue().entrySet().stream()
                        .map(m -> new Entry(c.getKey(), m.getKey(), m.getValue())))
                .sorted(Comparator.comparing(Entry::month)
                        .thenComparing(Entry::categoryId, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
    }

    private NavigableMap<YearMonth, Long> months(Long categoryId) {
        return byCategory.getOrDefault(categoryId, EMPTY);
    }
}
