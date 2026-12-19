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

package budget.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "0.00|0",
        "-0.00|0",
        "0.05|5",
        "-0.05|-5",
        "1.00|100",
        "-1156.17|-115617",
        "1156.17|115617",
        "1,156.17|115617",
        "-1,156.17|-115617",
        "12,345.00|1234500",
        "123,456.78|12345678",
        "1,234,567.89|123456789",
        "007.10|710",
        "92233720368547758.07|9223372036854775807",
        "-92233720368547758.08|-9223372036854775808",
        "92,233,720,368,547,758.07|9223372036854775807",
    })
    void acceptsShape(String text, long cents) {
        assertEquals(cents, Money.parseCents(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "", " ", "1.00 ", " 1.00", "1 000.00", "- 1.00",
        "+1.00", "$1.00", "-$1.00", "(1.00)",
        "1.0", "1.000", "1", "1.", "-1",
        "1,23.00", ",123.00", "1234,567.00", "1,2345.00", "1,,234.00", "1,234,.00", "1,234.5,0",
        ".50", "-.50", "-", "--1.00", "1-.00",
        "1,00", "1.00-", "1e2.00", "١.٠٠", "1.0a", "1 000.00",
        "92233720368547758.08", "-92233720368547758.09", "100000000000000000.00",
    })
    void rejectsShape(String text) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Money.parseCents(text));
        if (!text.isBlank() && !text.equals("-")) {
            assertFalse(e.getMessage().contains(text), "message echoes input");
        }
    }

    @Test
    void rejectsNull() {
        assertThrows(IllegalArgumentException.class, () -> Money.parseCents(null));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "-115617|-1156.17",
        "5|0.05",
        "-5|-0.05",
        "0|0.00",
        "100|1.00",
        "123456789|1234567.89",
        "-9223372036854775808|-92233720368547758.08",
        "9223372036854775807|92233720368547758.07",
    })
    void formatsDecimal(long cents, String text) {
        assertEquals(text, Money.toDecimal(cents));
    }

    @Test
    void roundTrips() {
        long[] values = {
            0, 1, -1, 99, -99, 100, -100, 101, -101, 999, -1000, 123456, -123456,
            Long.MAX_VALUE, Long.MIN_VALUE, Long.MAX_VALUE - 1, Long.MIN_VALUE + 1,
        };
        for (long v : values) {
            assertEquals(v, Money.parseCents(Money.toDecimal(v)), () -> "value " + v);
        }
    }
}
