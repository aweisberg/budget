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

package budget.core.view.screens;

import budget.core.app.Page;
import budget.core.view.Call;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalInt;

/** The {@code more} call of a list that is sent a page at a time (05 §12). */
public final class Paging {
    /** In a {@code more} call's params: how many of the list's rows precede the ones it asks for. */
    public static final String AFTER = "after";

    private Paging() {}

    /** The method that answers the pages after the first of the list of the screen {@code method} answers. */
    public static String more(String method) {
        return method + ".more";
    }

    /**
     * The call that answers the rows after {@code page}, which held {@code rows} of a list of {@code total}:
     * the screen's own {@code params} and where to go on. Null when the list ends with this page.
     */
    static Call more(String method, Map<String, Object> params, Page page, int rows, int total) {
        OptionalInt next = page.next(rows, total);
        if (next.isEmpty()) {
            return null;
        }
        Map<String, Object> own = new LinkedHashMap<>(params);
        own.put(AFTER, next.getAsInt());
        return Call.of(more(method), own);
    }
}
