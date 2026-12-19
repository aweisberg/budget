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

import java.util.List;
import java.util.Objects;

/**
 * One record. {@code lineNo} is the 1-based physical line it starts on; {@code terminator} is
 * {@code "\r\n"}, {@code "\n"}, or {@code ""} for a last record with no final newline.
 */
public record CsvRecord(int lineNo, List<CsvField> fields, String terminator) {
    public CsvRecord {
        fields = List.copyOf(fields);
        Objects.requireNonNull(terminator, "terminator");
    }
}
