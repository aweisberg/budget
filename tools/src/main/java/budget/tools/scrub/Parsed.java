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

package budget.tools.scrub;

import budget.core.csv.CsvFile;
import budget.core.csv.CsvRecord;
import java.util.List;
import java.util.stream.IntStream;

/**
 * An input file that a layout claimed and whose every cell passed its role's check.
 *
 * @param firstRow index of the first data row; for BofA the row after the beginning-balance row
 */
record Parsed(String name, Layout layout, CsvFile csv, int firstRow) {
    static final int BOFA_HEADER = 6;
    static final int BOFA_META = 7;

    List<CsvRecord> records() {
        return csv.records();
    }

    /** The index of every data row, in file order. */
    List<Integer> rows() {
        return IntStream.range(firstRow, records().size()).boxed().toList();
    }

    /** The column name to report for field {@code field} of record {@code index}. */
    String column(int index, int field) {
        return column(layout, index, field);
    }

    static String column(Layout layout, int index, int field) {
        List<String> names = layout.format() == Layout.Format.BOFA && index < BOFA_HEADER
                ? Layout.BOFA_PREAMBLE_COLUMNS
                : layout.header();
        return field < names.size() ? names.get(field) : "#" + (field + 1);
    }

    ScrubException stop(int index, int field, String problem) {
        return new ScrubException(name, records().get(index).lineNo(), column(index, field), problem);
    }
}
