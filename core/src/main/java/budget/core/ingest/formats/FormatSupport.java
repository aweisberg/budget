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

import budget.core.csv.CsvFormatException;
import budget.core.csv.CsvReader;
import budget.core.csv.CsvRecord;
import budget.core.ingest.CheckList;
import budget.core.model.Money;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small pieces the CSV source formats share. */
public final class FormatSupport {
    /** Bound on any amount or balance so that negating, summing or chaining them over a file cannot overflow. */
    public static final long MAX_CENTS = 1_000_000_000_000L;

    private static final Pattern US_DATE = Pattern.compile("(\\d\\d)/(\\d\\d)/(\\d\\d\\d\\d)");

    private FormatSupport() {}

    /**
     * The CSV rows of {@code bytes}. Passes {@code csvCheck} if the whole file is well-formed; otherwise
     * fails it at the problem line and returns the rows of the lines before that line.
     */
    public static List<CsvRecord> readRows(byte[] bytes, CheckList checks, String csvCheck) {
        try {
            List<CsvRecord> rows = CsvReader.read(bytes).records();
            checks.pass(csvCheck);
            return rows;
        } catch (CsvFormatException e) {
            checks.fail(csvCheck, e.getMessage(), e.lineNo());
            int end = 0;
            for (int line = 1; line < e.lineNo() && end < bytes.length; end++) {
                if (bytes[end] == '\n') {
                    line++;
                }
            }
            try {
                return CsvReader.read(Arrays.copyOf(bytes, end)).records();
            } catch (CsvFormatException again) {
                return List.of();
            }
        }
    }

    /** A valid {@code MM/DD/YYYY} date, or null. */
    public static LocalDate usDate(String text) {
        Matcher m = US_DATE.matcher(text);
        if (!m.matches()) {
            return null;
        }
        try {
            return LocalDate.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(1)),
                    Integer.parseInt(m.group(2)));
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** The amount in cents if it parses and lies strictly within {@link #MAX_CENTS} either way, else null. */
    public static Long cents(String text) {
        try {
            long c = Money.parseCents(text);
            return c > -MAX_CENTS && c < MAX_CENTS ? c : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
