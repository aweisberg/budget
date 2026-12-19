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

import static budget.core.classify.CategoryKind.EXCLUDED;
import static budget.core.classify.CategoryKind.EXPENSE;
import static budget.core.classify.CategoryKind.TRANSFER;

import java.util.ArrayList;
import java.util.List;

/** The categories a new database starts with (03 §1). Everything about them can be edited afterwards. */
public final class DefaultCategories {
    private DefaultCategories() {}

    public static List<CategorySpec> list() {
        List<CategorySpec> out = new ArrayList<>();
        group(out, "Living", EXPENSE, "Housing", "Property Taxes", "Insurance", "Utilities", "Groceries", "Health",
                "Home Care", "Home Services", "Car", "Subscriptions", "Taxes");
        group(out, "Lifestyle", EXPENSE, "Dining Out", "Entertainment", "Travel", "Shopping", "Clothing",
                "Electronics and Software", "Gifts and Donations", "Miscellaneous");
        group(out, "Transfers", TRANSFER, "Account Transfers");
        group(out, "Excluded", EXCLUDED, "Reimbursed");
        return List.copyOf(out);
    }

    private static void group(List<CategorySpec> out, String group, CategoryKind kind, String... names) {
        for (int i = 0; i < names.length; i++) {
            out.add(new CategorySpec(names[i], group, kind, i));
        }
    }
}
