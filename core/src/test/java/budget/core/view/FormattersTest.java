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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.budget.MonthRange;
import budget.core.budget.Period;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class FormattersTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "0              | $0.00                        | $0.00",
        "5              | $0.05                        | $0.05",
        "-5             | -$0.05                       | $0.05",
        "-100           | -$1.00                       | $1.00",
        "99999          | $999.99                      | $999.99",
        "100000         | $1,000.00                    | $1,000.00",
        "-115617        | -$1,156.17                   | $1,156.17",
        "1234567890     | $12,345,678.90               | $12,345,678.90",
        "9223372036854775807  | $92,233,720,368,547,758.07  | $92,233,720,368,547,758.07",
        "-9223372036854775808 | -$92,233,720,368,547,758.08 | $92,233,720,368,547,758.08"
    })
    void money(long cents, String signed, String unsigned) {
        assertEquals(signed, Formatters.money(cents));
        assertEquals(unsigned, Formatters.moneyUnsigned(cents));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "2026-03-09 | Mar 9, 2026  | Mar 9",
        "2026-01-31 | Jan 31, 2026 | Jan 31",
        "2024-02-29 | Feb 29, 2024 | Feb 29",
        "2026-12-31 | Dec 31, 2026 | Dec 31"
    })
    void dates(String iso, String full, String brief) {
        assertEquals(full, Formatters.date(LocalDate.parse(iso)));
        assertEquals(brief, Formatters.dateShort(LocalDate.parse(iso)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"2026-03 | March 2026 | Mar 2026", "2025-09 | September 2025 | Sep 2025",
        "2026-12 | December 2026 | Dec 2026", "2027-01 | January 2027 | Jan 2027"})
    void months(String iso, String full, String brief) {
        assertEquals(full, Formatters.month(YearMonth.parse(iso)));
        assertEquals(brief, Formatters.monthShort(YearMonth.parse(iso)));
        assertEquals(full, Formatters.period(Period.of(YearMonth.parse(iso))));
        assertEquals(brief, Formatters.periodShort(Period.of(YearMonth.parse(iso))));
    }

    @Test
    void aYearIsItsNumberAndTheMonthsOfAPartOfItAreNamedWithoutIt() {
        assertEquals("2026", Formatters.period(Period.ofYear(2026)));
        assertEquals("2026", Formatters.periodShort(Period.ofYear(2026)));
        YearMonth june = YearMonth.parse("2022-06");
        assertEquals("Jun–Dec", Formatters.monthSpan(new MonthRange(june, june.plusMonths(6))));
        assertEquals("Jun", Formatters.monthSpan(MonthRange.of(june)));
    }

    @Test
    void aPeriodThatIsNoMonthAndNoYearIsItsDates() {
        Period week = Period.Named.WEEK.at(LocalDate.parse("2026-03-11"));
        Period day = Period.Named.DAY.at(LocalDate.parse("2026-03-09"));
        Period three = Period.Named.THREE_MONTHS.at(LocalDate.parse("2026-03-09"));
        assertEquals(List.of("Mar 9, 2026 – Mar 15, 2026", "Mar 9, 2026", "January 2026 – March 2026"),
                List.of(Formatters.period(week), Formatters.period(day), Formatters.period(three)));
        assertEquals(Formatters.period(week), Formatters.periodShort(week));
    }

    @Test
    void counts() {
        assertEquals("×0", Formatters.count(0));
        assertEquals("×2", Formatters.count(2));
        assertEquals("×1000", Formatters.count(1000));
        assertThrows(IllegalArgumentException.class, () -> Formatters.count(-1));
        assertEquals("×2 of 3", Formatters.count(2, 3));
        assertEquals("×0 of 1", Formatters.count(0, 1));
        assertThrows(IllegalArgumentException.class, () -> Formatters.count(3, 2));
        assertThrows(IllegalArgumentException.class, () -> Formatters.count(-1, 2));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "0     | 100   | 0%   | 0.0",
        "73    | 100   | 73%  | 0.73",
        "43800 | 60000 | 73%  | 0.73",
        "1     | 200   | 1%   | 0.005",
        "1     | 300   | 0%   | 0.0033333333333333335",
        "125   | 100   | 125% | 1.25",
        "-5    | 100   | -5%  | 0.0",
        "-1    | 200   | -1%  | 0.0",
        "9223372036854775807 | 1 | 922337203685477580700% | 9.223372036854776E18"
    })
    void percentAndMeter(long part, long whole, String text, double meter) {
        assertEquals(text, Formatters.percent(part, whole));
        assertEquals(meter, Formatters.meter(part, whole));
    }

    @Test
    void zeroWhole() {
        assertEquals("—", Formatters.percent(0, 0));
        assertEquals("—", Formatters.percent(5, -1));
        assertNull(Formatters.meter(5, 0));
    }

    @Test
    void numbersRangesAndTimes() {
        assertEquals("0", Formatters.number(0));
        assertEquals("1,234", Formatters.number(1234));
        assertEquals("-9,223,372,036,854,775,808", Formatters.number(Long.MIN_VALUE));
        assertEquals("Mar 9, 2026 – Apr 2, 2027",
                Formatters.dateRange(LocalDate.of(2026, 3, 9), LocalDate.of(2027, 4, 2)));
        assertEquals("Mar 9, 2026, 12:05 AM", Formatters.dateTime(LocalDateTime.of(2026, 3, 9, 0, 5)));
        assertEquals("Mar 9, 2026, 12:00 PM", Formatters.dateTime(LocalDateTime.of(2026, 3, 9, 12, 0)));
        assertEquals("Mar 9, 2026, 11:59 PM", Formatters.dateTime(LocalDateTime.of(2026, 3, 9, 23, 59)));
    }

    @Test
    void ages() {
        LocalDate today = LocalDate.of(2026, 3, 9);
        assertEquals("today", Formatters.age(today, today));
        assertEquals("yesterday", Formatters.age(LocalDate.of(2026, 3, 8), today));
        assertEquals("2 days ago", Formatters.age(LocalDate.of(2026, 3, 7), today));
        assertEquals("1,104 days ago", Formatters.age(LocalDate.of(2023, 3, 1), today));
        assertEquals("today", Formatters.age(LocalDate.of(2026, 3, 10), today), "a clock set back");
    }
}
