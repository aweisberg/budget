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

package budget.core.app;

import java.util.List;
import java.util.OptionalInt;

/**
 * The rows of a list that one answer carries (05 §12): those after the first {@code after}, at most
 * {@code size} of them. A list that pages is read in a total order, so its pages put end to end are the list
 * as it is when each is read.
 */
public record Page(int after, int size) {
    /** How many rows an answer carries. */
    public static final int SIZE = 200;
    /** The whole list in one. */
    public static final Page WHOLE = new Page(0, Integer.MAX_VALUE);
    /** No rows: for a caller that wants only what is said of the whole list. */
    public static final Page NONE = new Page(0, 0);

    public Page {
        if (after < 0 || size < 0) {
            throw new IllegalArgumentException("a page starts after 0 rows or more and holds 0 rows or more");
        }
    }

    public static Page first(int size) {
        return new Page(0, size);
    }

    /** This page's rows of a list held whole. */
    public <T> List<T> of(List<T> all) {
        int from = Math.min(after, all.size());
        return all.subList(from, (int) Math.min((long) from + size, all.size()));
    }

    /** How many rows precede the next page, when this one held {@code rows} of a list of {@code total}. */
    public OptionalInt next(int rows, int total) {
        return after + rows < total && rows > 0 ? OptionalInt.of(after + rows) : OptionalInt.empty();
    }
}
