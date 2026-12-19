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

import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.Set;

/** What a column's cells are, and so how the scrubber treats them. */
public sealed interface Role {
    /** Shifted by the run's whole number of weeks. */
    record Date(String pattern) implements Role {
        public DateTimeFormatter formatter() {
            return DateTimeFormatter.ofPattern(pattern, Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
        }
    }

    /** Copied after checking it has the form {@code h:mm AM} or {@code h:mm PM}. */
    record Time() implements Role {}

    /** Mapped by absolute value; sign and number style kept. */
    record Amount() implements Role {}

    /** Recomputed, never copied. {@code points} is an integer cell; otherwise money. */
    record Derived(boolean points) implements Role {}

    /** Kept if listed, otherwise the run stops. */
    record Enumerated(Set<String> values) implements Role {
        public Enumerated {
            values = Set.copyOf(values);
        }
    }

    /** Letter runs, digit runs and everything else, by the token rules. */
    record Text() implements Role {}
}
