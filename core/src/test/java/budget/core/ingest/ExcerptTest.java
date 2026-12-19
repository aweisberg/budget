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

package budget.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ExcerptTest {
    /** A file of so many lines, {@code row 1} to {@code row n}, each ended by {@code end}. */
    private static String rows(int n, String end) {
        return IntStream.rangeClosed(1, n).mapToObj(i -> "row " + i + end).collect(Collectors.joining());
    }

    private static List<String> text(String file, int lineNo) {
        return Excerpt.of(file.getBytes(StandardCharsets.UTF_8), lineNo).text();
    }

    @Test
    void theMiddleOfAFileHasThreeLinesOnEitherSideAndMarksTheNamedOne() {
        String file = "Status,Date,Description,Debit,Credit\n" + "Cleared,03/01/2024,CAFE,4.00,\n"
                + "Cleared,03/02/2024,TEA,1.00,\n" + "Cleared,03/02/2024,\"FLOUR, SALT\",6.50,\n"
                + "Cleared,13/45/2024,SCONE,1.00,\n" + "Cleared,03/03/2024,BOOKS,30.00,\n"
                + "Cleared,03/04/2024,FUEL,,25.00\n" + "\n" + "Cleared,03/05/2024,PHARMACY,8.00,\n";
        assertEquals(List.of(
                "  2  Cleared,03/01/2024,CAFE,4.00,",
                "  3  Cleared,03/02/2024,TEA,1.00,",
                "  4  Cleared,03/02/2024,\"FLOUR, SALT\",6.50,",
                "> 5  Cleared,13/45/2024,SCONE,1.00,",
                "  6  Cleared,03/03/2024,BOOKS,30.00,",
                "  7  Cleared,03/04/2024,FUEL,,25.00",
                "  8"), text(file, 5));
        assertEquals(new Excerpt.Line("> 5", "Cleared,13/45/2024,SCONE,1.00,", true),
                ((Excerpt.Lines) Excerpt.of(file.getBytes(StandardCharsets.UTF_8), 5)).lines().get(3));
    }

    @Test
    void theEndsOfAFileHaveFewerLines() {
        String file = rows(8, "\n");
        assertEquals(List.of("> 1  row 1", "  2  row 2", "  3  row 3", "  4  row 4"), text(file, 1));
        assertEquals(List.of("  5  row 5", "  6  row 6", "  7  row 7", "> 8  row 8"), text(file, 8));
        assertEquals(List.of("> 1  row 1"), text(rows(1, "\n"), 1));
    }

    @Test
    void aLinePastTheEndIsSaidToBe() {
        assertEquals(new Excerpt.PastEnd(9, 8), Excerpt.of(rows(8, "\n").getBytes(StandardCharsets.UTF_8), 9));
        assertEquals(List.of("Line 9 is past the end of the file, which has 8 lines."), text(rows(8, "\n"), 9));
        assertEquals(List.of("Line 2 is past the end of the file, which has 1 line."), text(rows(1, "\n"), 2));
        assertEquals(List.of("Line 1 is past the end of the file, which has 0 lines."), text("", 1));
    }

    @Test
    void numbersAreRightAlignedToTheWidestOfTheExcerpt() {
        assertEquals(List.of("   6  row 6", "   7  row 7", "   8  row 8", ">  9  row 9", "  10  row 10",
                "  11  row 11", "  12  row 12"), text(rows(12, "\n"), 9));
        assertEquals(List.of("   97  row 97", "   98  row 98", "   99  row 99", "> 100  row 100", "  101  row 101"),
                text(rows(101, "\n"), 100));
        assertEquals(List.of("  3  row 3", "  4  row 4", "  5  row 5", "> 6  row 6", "  7  row 7", "  8  row 8",
                "  9  row 9"), text(rows(12, "\n"), 6), "no wider than the numbers that are shown");
    }

    @Test
    void numbersAreInTheSameDigitsWhateverTheLocale() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-SA-u-nu-arab"));
            assertEquals(List.of("   97  row 97", "   98  row 98", "   99  row 99", "> 100  row 100",
                    "  101  row 101"), text(rows(101, "\n"), 100));
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void lineEndsAndAByteOrderMarkAreNotPartOfALine() {
        List<String> ends = List.of("  1  row 1", "> 2  row 2", "  3  row 3");
        assertEquals(ends, text(rows(3, "\n"), 2));
        assertEquals(ends, text(rows(3, "\r\n"), 2));
        assertEquals(ends, text("row 1\nrow 2\nrow 3", 2), "no final newline");
        assertEquals(ends, text("\uFEFF" + rows(3, "\r\n"), 2));
        assertEquals(List.of("  1  row 1", "  2  row 2", "> 3  row 3"), text("row 1\r\nrow 2\r\nrow 3", 3));
    }

    @Test
    void aQuotedFieldOverTwoLinesIsTwoLinesAsTheReaderCountsThem() {
        assertEquals(List.of("  1  a,\"first", "> 2  second\",b", "  3  c,d"), text("a,\"first\nsecond\",b\nc,d\n", 2));
    }
}
