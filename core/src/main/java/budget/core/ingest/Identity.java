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

import java.time.LocalDate;
import java.util.Objects;

/** Builds identity strings (01 §1.1). Frozen once real data is imported: changing the output needs a migration. */
public final class Identity {
    public static final char SEPARATOR = '\u001F';

    private Identity() {}

    /**
     * {@code v1} and the fields joined with {@link #SEPARATOR}. A field is a {@code String} (as is), a
     * {@link LocalDate} (ISO) or a {@code Long} amount (signed cents). A string containing the
     * separator is refused.
     */
    public static String v1(Object... fields) {
        StringBuilder sb = new StringBuilder("v1");
        for (Object field : fields) {
            Objects.requireNonNull(field, "field");
            String text = switch (field) {
                case String s -> s;
                case LocalDate d -> d.toString();
                case Long cents -> Long.toString(cents);
                default -> throw new IllegalArgumentException("identity field must be String, LocalDate or Long");
            };
            if (text.indexOf(SEPARATOR) >= 0) {
                throw new IllegalArgumentException("identity field contains U+001F");
            }
            sb.append(SEPARATOR).append(text);
        }
        return sb.toString();
    }
}
