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

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Two dates, both included (03 §4.3): what a list of transactions is of, what a spending report has a column
 * or a table for, and the first and the last date that something reaches. A calendar month and a calendar
 * year are periods like any other; the named ranges are ways to make one.
 */
public record Period(LocalDate first, LocalDate last) {
    /** The ranges that have a name, each taken at a date. */
    public enum Named {
        DAY, WEEK, MONTH, THREE_MONTHS, SIX_MONTHS, YEAR_TO_DATE, YEAR;

        /** The range of this name at {@code date}; a week is Monday to Sunday. */
        public Period at(LocalDate date) {
            YearMonth month = YearMonth.from(date);
            return switch (this) {
                case DAY -> new Period(date, date);
                case WEEK -> {
                    LocalDate monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                    yield new Period(monday, monday.plusDays(6));
                }
                case MONTH -> of(month);
                case THREE_MONTHS -> of(new MonthRange(month.minusMonths(2), month));
                case SIX_MONTHS -> of(new MonthRange(month.minusMonths(5), month));
                case YEAR_TO_DATE -> new Period(date.withDayOfYear(1), date);
                case YEAR -> ofYear(date.getYear());
            };
        }
    }

    public Period {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(last, "last");
        if (last.isBefore(first)) {
            throw new IllegalArgumentException("a period ends before it starts");
        }
    }

    public static Period of(YearMonth month) {
        return of(MonthRange.of(month));
    }

    public static Period ofYear(int year) {
        return new Period(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));
    }

    /** From the first day of the first month to the last day of the last. */
    public static Period of(MonthRange months) {
        return new Period(months.first().atDay(1), months.last().atEndOfMonth());
    }

    /** The months it has a day of. */
    public MonthRange months() {
        return new MonthRange(YearMonth.from(first), YearMonth.from(last));
    }

    /** Whether it starts on the first day of a month and ends on the last day of one. */
    public boolean wholeMonths() {
        return first.getDayOfMonth() == 1 && last.equals(YearMonth.from(last).atEndOfMonth());
    }

    /**
     * The months it is measured against the budget of (03 §4.3), when it is whole months: it starts on the
     * first of a month and ends on the last day of one, or on {@code today} or later in today's month, which
     * has not had its last day yet.
     */
    public Optional<MonthRange> budgetMonths(LocalDate today) {
        boolean toDate = !last.isBefore(today) && YearMonth.from(last).equals(YearMonth.from(today));
        return first.getDayOfMonth() == 1 && (wholeMonths() || toDate) ? Optional.of(months()) : Optional.empty();
    }

    public boolean isMonth() {
        return wholeMonths() && months().first().equals(months().last());
    }

    public boolean isYear() {
        return equals(ofYear(first.getYear()));
    }

    public long days() {
        return ChronoUnit.DAYS.between(first, last) + 1;
    }

    /**
     * The period that many of its own length after this one, before it when negative. Whole months move by
     * as many months and stay whole months; any other period moves by its days.
     */
    public Period plus(int periods) {
        if (wholeMonths()) {
            MonthRange months = months();
            long by = (long) periods * months.months().size();
            return of(new MonthRange(months.first().plusMonths(by), months.last().plusMonths(by)));
        }
        long by = periods * days();
        return new Period(first.plusDays(by), last.plusDays(by));
    }

    public boolean isBefore(Period other) {
        return last.isBefore(other.first);
    }

    /** The {@code count} periods that end with this one, oldest first. */
    public List<Period> upTo(int count) {
        return IntStream.range(0, count).mapToObj(i -> plus(i + 1 - count)).toList();
    }

    /**
     * A month's year, and of a year its last month, or {@code newest} when the year holds it (03 §4.1);
     * nothing for any other period. {@code newest} is the last month there is anything in, null when
     * nothing is.
     */
    public Optional<Period> switched(YearMonth newest) {
        if (isMonth()) {
            return Optional.of(ofYear(first.getYear()));
        }
        return isYear() ? Optional.of(of(newest != null && months().contains(newest) ? newest : months().last()))
                : Optional.empty();
    }

    /** The name of the range this is at {@code date}, when it is one of them: the first that fits. */
    public Optional<Named> named(LocalDate date) {
        return Stream.of(Named.values()).filter(n -> n.at(date).equals(this)).findFirst();
    }
}
