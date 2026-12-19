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

/**
 * What the manual decision in force gives a transaction, as {@link Reasons#read} reads it: its category, the
 * reason it is excluded for and its merchant name, each null where the decision gives none.
 */
public record Manual(Long categoryId, Long excludedId, String merchant) {
    /** No decision, or one that gives none of the three. */
    public static final Manual NONE = new Manual(null, null, null);

    /**
     * Whether the decision says what the transaction counts as: it gives a category or a reason. The rules
     * are then not asked whether it is excluded, and it is no side of a card payment (03 §5.1).
     */
    public boolean decides() {
        return categoryId != null || excludedId != null;
    }
}
