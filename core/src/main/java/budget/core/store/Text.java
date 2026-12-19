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

package budget.core.store;

import static budget.core.model.Words.word;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Locale;

/** Enum, date and month values as the schema spells them. */
final class Text {
    private Text() {}

    static String of(Enum<?> e) {
        return e == null ? null : word(e);
    }

    static <E extends Enum<E>> E parse(Class<E> type, String value) {
        return value == null ? null : Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
    }

    static String of(LocalDate d) {
        return d == null ? null : d.toString();
    }

    /** {@code 2026-03}: what {@code budget.start_month} holds and the first seven characters of a date. */
    static String of(YearMonth m) {
        return m == null ? null : m.toString();
    }
}
