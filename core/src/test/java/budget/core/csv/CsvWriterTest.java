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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CsvWriterTest {

    private static CsvFile one(CsvField field, String terminator) {
        return new CsvFile(false, List.of(new CsvRecord(1, List.of(field), terminator)));
    }

    @Test
    void quotesExactlyFlaggedFieldsAndDoublesQuotes() {
        CsvFile file = new CsvFile(true, List.of(
                new CsvRecord(1, List.of(new CsvField("a", true), new CsvField("b\"c", true), new CsvField("d", false)),
                        "\r\n"),
                new CsvRecord(2, List.of(new CsvField("", true)), "")));
        assertArrayEquals("﻿\"a\",\"b\"\"c\",d\r\n\"\"".getBytes(StandardCharsets.UTF_8), CsvWriter.write(file));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SECRET,b", "SECRET\"b", "SECRET\rb", "SECRET\nb", ",", "\""})
    void refusesUnquotedSpecialCharacters(String value) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> CsvWriter.write(one(new CsvField(value, false), "\n")));
        assertFalse(e.getMessage().contains("SECRET"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\r", "x", "\n\n", "\r\n\r\n", " ", "\n\r"})
    void refusesBadTerminator(String terminator) {
        assertThrows(IllegalArgumentException.class,
                () -> CsvWriter.write(one(new CsvField("a", false), terminator)));
    }

    @Test
    void refusesMissingTerminatorBeforeLastRecord() {
        CsvFile file = new CsvFile(false, List.of(
                new CsvRecord(1, List.of(new CsvField("a", false)), ""),
                new CsvRecord(1, List.of(new CsvField("b", false)), "\n")));
        assertThrows(IllegalArgumentException.class, () -> CsvWriter.write(file));
    }

    @Test
    void refusesRecordWithNoFields() {
        CsvFile file = new CsvFile(false, List.of(new CsvRecord(1, List.of(), "\n")));
        assertThrows(IllegalArgumentException.class, () -> CsvWriter.write(file));
    }

    @Test
    void refusesEmptyLastRecordWithoutTerminator() {
        assertThrows(IllegalArgumentException.class, () -> CsvWriter.write(one(new CsvField("", false), "")));
        assertArrayEquals("\"\"".getBytes(StandardCharsets.UTF_8), CsvWriter.write(one(new CsvField("", true), "")));
    }

    @Test
    void refusesUnquotedLeadingByteOrderMarkWithoutBomFlag() {
        assertThrows(IllegalArgumentException.class,
                () -> CsvWriter.write(one(new CsvField("﻿a", false), "\n")));
    }

    @Test
    void refusesUnpairedSurrogate() {
        assertThrows(IllegalArgumentException.class,
                () -> CsvWriter.write(one(new CsvField("a\uD800b", true), "\n")));
    }
}
