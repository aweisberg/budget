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

import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The categories of kind {@code excluded} (03 §1), by id. One rule holds for them: wherever one is given as a
 * category, by a rule or by a manual decision, it is a reason for exclusion and not the category. So an
 * exclusion is beside the category: an excluded transaction keeps the category that its decision or the rules
 * give it.
 */
public record Reasons(Set<Long> ids) {
    public static final Reasons NONE = new Reasons(Set.of());

    public Reasons {
        ids = Set.copyOf(ids);
    }

    public static Reasons among(Collection<Category> categories) {
        return new Reasons(categories.stream().filter(c -> c.kind() == CategoryKind.EXCLUDED).map(Category::id)
                .collect(Collectors.toSet()));
    }

    /** Whether the category is a reason; a null id is none. */
    public boolean has(Long categoryId) {
        return categoryId != null && ids.contains(categoryId);
    }

    /**
     * A manual decision as it is read, from what its version holds. Its category is the one given unless that
     * is a reason, as it is once the kind of a category that decisions give is changed to {@code excluded}. Its
     * reason is the one given as such, else the one given as category. What is given as the reason and is none
     * any more, because the category's kind was changed, excludes nothing.
     */
    public Manual read(Long categoryId, Long excludedId, String merchant) {
        return new Manual(has(categoryId) ? null : categoryId,
                has(excludedId) ? excludedId : has(categoryId) ? categoryId : null, merchant);
    }
}
