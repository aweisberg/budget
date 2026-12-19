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

package budget.core.view;

import budget.core.budget.MonthRange;
import budget.core.budget.Period;
import budget.core.model.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;

/**
 * Every piece of display text a screen shows for money, dates, months, counts and proportions. Pure functions
 * with English names built in, so nothing depends on the machine's locale or time zone.
 *
 * <ul>
 *   <li>{@link #money}: {@code -$1,156.17}, {@code $0.05}, {@code $0.00}, {@code $12,345,678.90}
 *   <li>{@link #moneyUnsigned}: {@code $1,156.17} for either sign, for columns that state direction elsewhere
 *   <li>{@link #date}: {@code Mar 9, 2026}; {@link #dateShort}: {@code Mar 9}
 *   <li>{@link #month}: {@code March 2026}; {@link #monthShort}: {@code Mar 2026}
 *   <li>{@link #period}: {@code March 2026}, {@code 2026}, {@code January 2026 – March 2026},
 *       {@code Mar 9, 2026} or {@code Mar 9, 2026 – Apr 2, 2026}; {@link #periodShort}: {@code Mar 2026} for a month;
 *       {@link #length}: {@code month}, {@code week}, {@code 10 days}; {@link #monthSpan}: {@code Jun–Dec}
 *   <li>{@link #dateRange}: {@code Mar 9, 2026 – Apr 2, 2026}; {@link #dateTime}: {@code Mar 9, 2026, 2:05 PM}
 *   <li>{@link #age}: {@code today}, {@code yesterday}, {@code 12 days ago}
 *   <li>{@link #count(long)}: {@code ×2}; {@link #count(long, long)}: {@code ×2 of 3}; {@link #number}:
 *       {@code 1,234}
 *   <li>{@link #percent}: {@code 73%}, {@code 125%}, {@code -5%}, rounded half away from zero to a whole
 *       percent; {@code —} when the whole is zero or less
 *   <li>{@link #meter}: the proportion for {@link Cell#meter()}, never below 0; null when the whole is zero or less
 * </ul>
 */
public final class Formatters {
    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July",
        "August", "September", "October", "November", "December"};

    private Formatters() {}

    public static String money(long cents) {
        return Money.shown(cents);
    }

    public static String moneyUnsigned(long cents) {
        return Money.shownUnsigned(cents);
    }

    public static String date(LocalDate d) {
        return dateShort(d) + ", " + d.getYear();
    }

    public static String dateRange(LocalDate first, LocalDate last) {
        return date(first) + " – " + date(last);
    }

    public static String dateTime(LocalDateTime t) {
        int hour = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
        return date(t.toLocalDate()) + ", " + hour + ":" + (t.getMinute() < 10 ? "0" : "") + t.getMinute()
                + (t.getHour() < 12 ? " AM" : " PM");
    }

    /** How long ago {@code then} was, in whole days; a day that is still to come reads as today. */
    public static String age(LocalDate then, LocalDate today) {
        long days = ChronoUnit.DAYS.between(then, today);
        return days <= 0 ? "today" : days == 1 ? "yesterday" : number(days) + " days ago";
    }

    public static String dateShort(LocalDate d) {
        return abbreviation(d.getMonthValue()) + " " + d.getDayOfMonth();
    }

    public static String month(YearMonth m) {
        return MONTHS[m.getMonthValue() - 1] + " " + m.getYear();
    }

    public static String monthShort(YearMonth m) {
        return abbreviation(m.getMonthValue()) + " " + m.getYear();
    }

    /**
     * A calendar month as {@link #month} has it, a calendar year as its number, other whole months as their
     * first and last, one day as {@link #date} and any other period as {@link #dateRange}.
     */
    public static String period(Period p) {
        return p.isMonth() ? month(YearMonth.from(p.first()))
                : p.isYear() ? Integer.toString(p.first().getYear())
                : p.wholeMonths() ? month(p.months().first()) + " – " + month(p.months().last())
                : p.first().equals(p.last()) ? date(p.first()) : dateRange(p.first(), p.last());
    }

    /** A calendar month as {@link #monthShort} has it, and any other period as {@link #period}. */
    public static String periodShort(Period p) {
        return p.isMonth() ? monthShort(YearMonth.from(p.first())) : period(p);
    }

    /** The first and the last month of a range inside one year, without the year. */
    public static String monthSpan(MonthRange months) {
        String first = abbreviation(months.first().getMonthValue());
        return months.first().equals(months.last()) ? first
                : first + "–" + abbreviation(months.last().getMonthValue());
    }

    private static String abbreviation(int month) {
        return MONTHS[month - 1].substring(0, 3);
    }

    public static String count(long n) {
        if (n < 0) {
            throw new IllegalArgumentException("count must not be negative");
        }
        return "×" + n;
    }

    /** {@code shown} of {@code of} copies. */
    public static String count(long shown, long of) {
        if (shown > of) {
            throw new IllegalArgumentException("more copies shown than there are");
        }
        return count(shown) + " of " + of;
    }

    /**
     * {@code one} of one thing and {@code many} of any other number of them, none included: the noun a count
     * takes, or the verb that agrees with it.
     */
    public static String oneOrMany(long n, String one, String many) {
        return n == 1 ? one : many;
    }

    /** A count with its noun: {@code 1 file}, {@code 1,234 files}, {@code 0 files}. */
    public static String counted(long n, String one, String many) {
        return number(n) + " " + oneOrMany(n, one, many);
    }

    /** {@code 1 transaction}, {@code 1,234 transactions}, {@code 0 transactions}. */
    public static String transactions(long n) {
        return counted(n, "transaction", "transactions");
    }

    /** {@code no transactions}, {@code 1 transaction}, {@code 1,234 transactions}: for inside a sentence. */
    public static String transactionsOrNo(long n) {
        return n == 0 ? "no transactions" : transactions(n);
    }

    public static String number(long n) {
        String digits = Long.toString(n);
        return n < 0 ? "-" + Money.grouped(digits.substring(1)) : Money.grouped(digits);
    }

    public static String percent(long part, long whole) {
        if (whole <= 0) {
            return "—";
        }
        BigDecimal pct = BigDecimal.valueOf(part).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(whole), 0, RoundingMode.HALF_UP);
        return pct.toPlainString() + "%";
    }

    public static Double meter(long part, long whole) {
        return whole <= 0 ? null : Math.max(0.0, (double) part / whole);
    }
}
