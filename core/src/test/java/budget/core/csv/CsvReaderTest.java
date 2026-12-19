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

package budget.core.csv;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class CsvReaderTest {

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static CsvField u(String v) {
        return new CsvField(v, false);
    }

    private static CsvField q(String v) {
        return new CsvField(v, true);
    }

    static List<Arguments> roundTripCases() {
        return List.of(
                Arguments.of("crlf", "Date,Amount\r\n01/02/2026,-12.50\r\n01/03/2026,4.00\r\n"),
                Arguments.of("lf", "Date,Amount\n01/02/2026,-12.50\n"),
                Arguments.of("mixed", "a,b\r\nc,d\ne,f\r\ng,h\n"),
                Arguments.of("quoted commas", "\"CORNER CAFE, SPRINGFIELD\",-4.25\n"),
                Arguments.of("doubled quotes", "\"the \"\"best\"\" bakery\",\"\"\"\"\n"),
                Arguments.of("multi-line quoted", "x,\"line one\r\nline two\nline three\",y\n"),
                Arguments.of("no final newline", "a,b\nc,d"),
                Arguments.of("bom", "﻿Date,Amount\r\n01/02/2026,1.00\r\n"),
                Arguments.of("bom no final newline", "﻿a,b\nc,d"),
                Arguments.of("empty line in middle", "a,b\n\nc,d\n"),
                Arguments.of("empty quoted and unquoted", "\"\",,\"\",x,\n"),
                Arguments.of("trailing comma", "a,b,\nc,d,\n"),
                Arguments.of("non-ascii", "\"JOE’S DINER\",café 😀,-3.00\n"),
                Arguments.of("empty file", ""),
                Arguments.of("bom only", "﻿"),
                Arguments.of("only newline", "\n"),
                Arguments.of("quoted lone cr", "\"a\rb\"\n"),
                Arguments.of("trailing comma at eof", "a,"),
                Arguments.of("double bom", "﻿﻿a\n"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("roundTripCases")
    void roundTripsByteExact(String name, String text) {
        byte[] bytes = utf8(text);
        CsvFile file = CsvReader.read(bytes);
        assertArrayEquals(bytes, CsvWriter.write(file));
        assertEquals(file, CsvReader.read(CsvWriter.write(file)));
    }

    @Test
    void parsesStructure() {
        CsvFile file = CsvReader.read(utf8("﻿a,\"b,\"\"c\"\"\"\r\n\n\"\",\n,d"));
        assertTrue(file.bom());
        assertEquals(List.of(
                new CsvRecord(1, List.of(u("a"), q("b,\"c\"")), "\r\n"),
                new CsvRecord(2, List.of(u("")), "\n"),
                new CsvRecord(3, List.of(q(""), u("")), "\n"),
                new CsvRecord(4, List.of(u(""), u("d")), "")),
                file.records());
    }

    @Test
    void bomIsNotPartOfFirstField() {
        CsvFile file = CsvReader.read(utf8("﻿Date\n"));
        assertEquals("Date", file.records().get(0).fields().get(0).value());
    }

    @Test
    void emptyInputsHaveNoRecords() {
        assertEquals(new CsvFile(false, List.of()), CsvReader.read(new byte[0]));
        assertEquals(new CsvFile(true, List.of()), CsvReader.read(utf8("﻿")));
    }

    @Test
    void valuesAreNotTrimmed() {
        CsvFile file = CsvReader.read(utf8(" a ,\" b \",\t\n"));
        assertEquals(List.of(u(" a "), q(" b "), u("\t")), file.records().get(0).fields());
    }

    @Test
    void lineNumbersAfterMultiLineQuotedField() {
        CsvFile file = CsvReader.read(utf8("h1,h2\r\n\"a\r\nb\nc\",d\r\ne,f\r\n\"x\ny\"\ng\n"));
        List<Integer> lines = new ArrayList<>();
        file.records().forEach(r -> lines.add(r.lineNo()));
        assertEquals(List.of(1, 2, 5, 6, 8), lines);
        assertEquals("a\r\nb\nc", file.records().get(1).fields().get(0).value());
    }

    static List<Arguments> malformedCases() {
        return List.of(
                Arguments.of("a,b\nc\"SECRET,e\n", 2, "quote inside unquoted field"),
                Arguments.of("\"SECRET\"x\n", 1, "text after closing quote"),
                Arguments.of("x\n\"SECRET\nb\"c\n", 3, "text after closing quote"),
                Arguments.of("a\n\"SECRET\nmore\n", 2, "end of input inside quoted field"),
                Arguments.of("\"", 1, "end of input inside quoted field"),
                Arguments.of("SECRET\rb\n", 1, "carriage return without line feed"),
                Arguments.of("a\n\"SECRET\"\rb", 2, "carriage return without line feed"),
                Arguments.of("a\nb\nSECRET\r", 3, "carriage return without line feed"),
                Arguments.of("\r", 1, "carriage return without line feed"),
                Arguments.of("\"a\nb\"\nSECRET\"\n", 3, "quote inside unquoted field"));
    }

    @ParameterizedTest
    @MethodSource("malformedCases")
    void rejectsMalformedQuoting(String text, int line, String problem) {
        CsvFormatException e = assertThrows(CsvFormatException.class, () -> CsvReader.read(utf8(text)));
        assertEquals(line, e.lineNo());
        assertTrue(e.getMessage().contains("line " + line), e.getMessage());
        assertTrue(e.getMessage().contains(problem), e.getMessage());
        assertFalse(e.getMessage().contains("SECRET"), e.getMessage());
    }

    static List<Arguments> malformedUtf8() {
        return List.of(
                Arguments.of(new byte[] {'a', '\n', 'b', (byte) 0xFF, '\n'}, 2),
                Arguments.of(new byte[] {(byte) 0xC0, (byte) 0x80}, 1),
                Arguments.of(new byte[] {'a', '\n', '\n', 'b', (byte) 0xE2, (byte) 0x80}, 3),
                Arguments.of(new byte[] {'x', '\n', (byte) 0xED, (byte) 0xA0, (byte) 0x80}, 2),
                Arguments.of(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, '\n', (byte) 0x80}, 2),
                Arguments.of(new byte[] {(byte) 0xEF, (byte) 0xBB}, 1));
    }

    @ParameterizedTest
    @MethodSource("malformedUtf8")
    void rejectsMalformedUtf8(byte[] bytes, int line) {
        CsvFormatException e = assertThrows(CsvFormatException.class, () -> CsvReader.read(bytes));
        assertEquals(line, e.lineNo());
        assertTrue(e.getMessage().contains("malformed UTF-8"), e.getMessage());
    }

    @Test
    void recordsAreImmutable() {
        List<CsvField> fields = new ArrayList<>(List.of(u("a")));
        CsvRecord record = new CsvRecord(1, fields, "\n");
        fields.add(u("b"));
        assertEquals(1, record.fields().size());
        assertThrows(UnsupportedOperationException.class, () -> record.fields().add(u("c")));

        List<CsvRecord> records = new ArrayList<>(List.of(record));
        CsvFile file = new CsvFile(false, records);
        records.clear();
        assertEquals(1, file.records().size());
        assertThrows(UnsupportedOperationException.class, () -> file.records().clear());
    }
}
