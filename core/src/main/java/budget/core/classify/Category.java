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

package budget.core.classify;

import java.util.Objects;

/** A saved category. An archived one is left out of choice lists and stays wherever history uses it. */
public record Category(long id, CategorySpec spec, boolean archived) {
    public Category {
        Objects.requireNonNull(spec, "spec");
    }

    /** What is said of an id that is no category's. */
    public static String noSuch(long id) {
        return "There is no category " + id + ".";
    }

    public String name() {
        return spec.name();
    }

    public String group() {
        return spec.group();
    }

    public CategoryKind kind() {
        return spec.kind();
    }

    public int sortOrder() {
        return spec.sortOrder();
    }
}
