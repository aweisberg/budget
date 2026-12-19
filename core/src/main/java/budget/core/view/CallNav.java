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

import static budget.core.model.Words.word;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a call may say about nav (05 §5): nothing, and the screen it answers goes on top of the stack, or
 * {@code replace}, and the screen takes the place of the one on top. The core writes it into the calls that
 * show a screen another way, such as a sort, a month or a filter, and a call that says anything else is
 * refused when its params are bound.
 */
public enum CallNav {
    REPLACE;

    private static final String PARAM = "nav";

    /** Those params, with what {@code nav} says after them: nothing when it is null. */
    public static Map<String, Object> said(Map<String, Object> params, CallNav nav) {
        if (nav == null) {
            return params;
        }
        Map<String, Object> saying = new LinkedHashMap<>(params);
        saying.put(PARAM, word(nav));
        return saying;
    }
}
