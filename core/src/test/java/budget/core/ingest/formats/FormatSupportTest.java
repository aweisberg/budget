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

package budget.core.ingest.formats;

import static budget.core.ingest.formats.FormatContract.bytes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.csv.CsvField;
import budget.core.csv.CsvRecord;
import budget.core.ingest.Check;
import budget.core.ingest.CheckList;
import budget.core.ingest.Severity;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class FormatSupportTest {
    @Test
    void readRowsPassesAWellFormedFile() {
        CheckList checks = new CheckList().declare(Severity.ERROR, "x.csv");
        List<CsvRecord> rows = FormatSupport.readRows(bytes("a,b\n\"c,d\",e"), checks, "x.csv");
        assertEquals(List.of(List.of("a", "b"), List.of("c,d", "e")), values(rows));
        assertEquals(List.of(Check.pass("x.csv", Severity.ERROR)), checks.list());
    }

    @Test
    void readRowsKeepsTheLinesBeforeAProblem() {
        CheckList checks = new CheckList().declare(Severity.ERROR, "x.csv");
        List<CsvRecord> rows = FormatSupport.readRows(bytes("a,b\nc,d\n\"e\"x,f\ng,h\n"), checks, "x.csv");
        assertEquals(List.of(List.of("a", "b"), List.of("c", "d")), values(rows));
        Check c = checks.list().getFirst();
        assertTrue(!c.passed() && c.lineNo() == 3, c.toString());

        CheckList first = new CheckList().declare(Severity.ERROR, "x.csv");
        assertEquals(List.of(), FormatSupport.readRows(bytes("\"a\"x,b\n"), first, "x.csv"));
        assertEquals(1, first.list().getFirst().lineNo());
    }

    @Test
    void usDate() {
        assertEquals(LocalDate.of(2026, 3, 9), FormatSupport.usDate("03/09/2026"));
        assertEquals(LocalDate.of(2024, 2, 29), FormatSupport.usDate("02/29/2024"));
        for (String bad : List.of("02/30/2026", "13/01/2026", "3/9/2026", "2026-03-09", "03/09/26", " 03/09/2026", "")) {
            assertNull(FormatSupport.usDate(bad), bad);
        }
    }

    @Test
    void centsIsCapped() {
        assertEquals(-5275L, FormatSupport.cents("-52.75"));
        assertEquals(123456L, FormatSupport.cents("1,234.56"));
        assertEquals(FormatSupport.MAX_CENTS - 1, FormatSupport.cents("9999999999.99"));
        assertEquals(1 - FormatSupport.MAX_CENTS, FormatSupport.cents("-9999999999.99"));
        for (String bad : List.of("10000000000.00", "-10000000000.00", "52.7", "52", "", "abc", "99999999999999999999.00")) {
            assertNull(FormatSupport.cents(bad), bad);
        }
    }

    private static List<List<String>> values(List<CsvRecord> rows) {
        return rows.stream().map(r -> r.fields().stream().map(CsvField::value).toList()).toList();
    }
}
