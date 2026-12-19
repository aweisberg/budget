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

import java.util.List;

/**
 * What the user writes of a rule (03 §2.1): its conditions, all of which must match, and what it sets: a
 * category, a merchant name or both. {@code categoryId}, {@code merchantName} and {@code note} are null when not
 * set; blank text counts as not set.
 */
public record RuleSpec(List<Condition> conditions, Long categoryId, String merchantName, String note) {
    /** As many conditions as the rule form holds. A rule may have more, and cannot be edited in the form then. */
    public static final int FORM_CONDITIONS = 4;
    static final String NO_CONDITIONS = "A rule needs at least one condition.";

    public RuleSpec {
        conditions = List.copyOf(conditions);
        if (conditions.isEmpty()) {
            throw new InvalidRule(NO_CONDITIONS);
        }
        merchantName = textOrNull(merchantName);
        note = textOrNull(note);
        if (categoryId == null && merchantName == null) {
            throw new InvalidRule("A rule sets a category, a merchant name or both.");
        }
    }

    private static String textOrNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
