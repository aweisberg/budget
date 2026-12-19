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

package budget.core.view;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Constructor checks shared by the records. Messages name the rule, never the value. */
final class Need {
    private Need() {}

    static <T> T present(T value, String what) {
        if (value == null) {
            throw new IllegalArgumentException(what + " is required");
        }
        return value;
    }

    static <T> List<T> list(List<T> value, String what) {
        present(value, what);
        for (T item : value) {
            rule(item != null, what + " contains null");
        }
        return List.copyOf(value);
    }

    static <T> List<T> listOrNull(List<T> value, String what) {
        return value == null ? null : list(value, what);
    }

    /** An ordered, unmodifiable copy, so the JSON keeps the order the core wrote. */
    static Map<String, Object> object(Map<String, Object> value, String what) {
        present(value, what);
        Map<String, Object> copy = new LinkedHashMap<>();
        value.forEach((k, v) -> {
            rule(k != null && v != null, what + " contains a null key or value");
            copy.put(k, v);
        });
        return Collections.unmodifiableMap(copy);
    }

    /** A hint (05 §5.4): one sentence, no longer than a client shows on a line. {@code what} is what it is of. */
    static String hint(String hint, String what) {
        present(hint, what + " hint");
        rule(!hint.isBlank() && hint.length() <= Action.HINT_MOST,
                what + " hint is one sentence of at most " + Action.HINT_MOST + " characters");
        return hint;
    }

    static void rule(boolean ok, String message) {
        if (!ok) {
            throw new IllegalArgumentException(message);
        }
    }
}
