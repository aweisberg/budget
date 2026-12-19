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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/** Calendar months from {@code first} to {@code last}, both included. */
public record MonthRange(YearMonth first, YearMonth last) {
    public MonthRange {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(last, "last");
        if (last.isBefore(first)) {
            throw new IllegalArgumentException("a range of months ends before it starts");
        }
    }

    public static MonthRange of(YearMonth month) {
        return new MonthRange(month, month);
    }

    public boolean contains(YearMonth month) {
        return !month.isBefore(first) && !month.isAfter(last);
    }

    /** The months that are in both ranges; empty when none is. */
    public Optional<MonthRange> overlap(MonthRange other) {
        YearMonth from = first.isBefore(other.first) ? other.first : first;
        YearMonth to = last.isAfter(other.last) ? other.last : last;
        return to.isBefore(from) ? Optional.empty() : Optional.of(new MonthRange(from, to));
    }

    /** Every month of the range, in order. */
    public List<YearMonth> months() {
        return Stream.iterate(first, m -> !m.isAfter(last), m -> m.plusMonths(1)).toList();
    }
}
