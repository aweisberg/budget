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

package budget.core.store;

import static budget.core.Refusals.refusal;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.classify.DefaultCategories;
import budget.core.model.ChangeKind;
import budget.core.model.DomainException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CategoriesTest extends WithStore {
    static final CategorySpec GROCERIES = new CategorySpec("Groceries", "Food", CategoryKind.EXPENSE, 0);
    static final CategorySpec DINING = new CategorySpec("Dining Out", "Food", CategoryKind.EXPENSE, 1);
    static final CategorySpec TRANSFERS = new CategorySpec("Account Transfers", "Transfers", CategoryKind.TRANSFER, 0);

    private int seed() {
        return s.write(sql -> s.categories.seed(sql, DefaultCategories.list()));
    }

    private List<String> names() {
        return s.read(s.categories::all).stream().map(Category::name).toList();
    }

    @Test
    void insertUpdateArchiveEachLogBeforeAndAfter() {
        Category added = s.write(sql -> s.categories.insert(sql, GROCERIES));
        assertEquals(new Category(1, GROCERIES, false), added);
        CategorySpec renamed = new CategorySpec("Food Shopping", "Food", CategoryKind.EXPENSE, 3);
        assertEquals(new Category(1, renamed, false), s.write(sql -> s.categories.update(sql, 1, renamed)));
        assertEquals(new Category(1, renamed, true), s.write(sql -> s.categories.setArchived(sql, 1, true)));
        assertEquals(Optional.of(new Category(1, renamed, true)), s.read(sql -> s.categories.byId(sql, 1)));

        List<ChangeEntry> log = s.log();
        assertEquals(3, log.size());
        log.forEach(e -> assertEquals(ChangeKind.CATEGORY, e.kind()));
        String first = "{\"id\":1,\"name\":\"Groceries\",\"grp\":\"Food\",\"kind\":\"expense\",\"archived\":0,"
                + "\"sort_order\":0}";
        String second = "{\"id\":1,\"name\":\"Food Shopping\",\"grp\":\"Food\",\"kind\":\"expense\",\"archived\":0,"
                + "\"sort_order\":3}";
        assertEquals("{\"before\":null,\"after\":" + first + "}", log.get(0).detailJson());
        assertEquals("{\"before\":" + first + ",\"after\":" + second + "}", log.get(1).detailJson());
        assertEquals("{\"before\":" + second + ",\"after\":" + second.replace("\"archived\":0", "\"archived\":1")
                + "}", log.get(2).detailJson());
        assertEquals(Store.NOW, log.get(0).at());
    }

    @Test
    void aChangeThatChangesNothingWritesNothing() {
        s.write(sql -> s.categories.insert(sql, GROCERIES));
        s.write(sql -> s.categories.update(sql, 1, GROCERIES));
        s.write(sql -> s.categories.update(sql, 1, new CategorySpec(" Groceries ", " Food ", CategoryKind.EXPENSE, 0)));
        s.write(sql -> s.categories.setArchived(sql, 1, false));
        s.write(sql -> s.categories.setArchived(sql, 1, true));
        s.write(sql -> s.categories.setArchived(sql, 1, true));
        assertEquals(2, s.log().size());
    }

    @Test
    void listedByGroupThenSortOrderArchivedIncluded() {
        s.write(sql -> s.categories.insert(sql, TRANSFERS));
        s.write(sql -> s.categories.insert(sql, DINING));
        s.write(sql -> s.categories.insert(sql, new CategorySpec("Rent", "home", CategoryKind.EXPENSE, 0)));
        s.write(sql -> s.categories.insert(sql, GROCERIES));
        s.write(sql -> s.categories.insert(sql, new CategorySpec("Loose", null, CategoryKind.EXPENSE, 5)));
        s.write(sql -> s.categories.setArchived(sql, 2, true));
        assertEquals(List.of("Loose", "Groceries", "Dining Out", "Rent", "Account Transfers"), names());
    }

    @Test
    void namesAreUniqueIgnoringCase() {
        s.write(sql -> s.categories.insert(sql, GROCERIES));
        s.write(sql -> s.categories.insert(sql, DINING));
        CategorySpec shouted = new CategorySpec("GROCERIES", "Other", CategoryKind.EXPENSE, 0);
        assertEquals("There is already a category named “Groceries”.",
                refusal(() -> s.write(sql -> s.categories.insert(sql, shouted))));
        assertEquals("There is already a category named “Groceries”.",
                refusal(() -> s.write(sql -> s.categories.update(sql, 2, shouted))));
        s.write(sql -> s.categories.setArchived(sql, 1, true));
        assertThrows(DomainException.class, () -> s.write(sql -> s.categories.insert(sql, shouted)));

        assertEquals(new Category(1, shouted, true), s.write(sql -> s.categories.update(sql, 1, shouted)));
        assertEquals(Optional.of(1L), s.read(sql -> s.categories.byName(sql, "groceries")).map(Category::id));
        assertEquals(Optional.empty(), s.read(sql -> s.categories.byName(sql, "Grocer")));
        assertEquals(List.of("Dining Out", "GROCERIES"), names());
    }

    @Test
    void aCategoryNeedsANameAndAnExistingRow() {
        assertEquals("A category needs a name.",
                refusal(() -> new CategorySpec("  ", "Food", CategoryKind.EXPENSE, 0)));
        assertEquals("There is no category 9.", refusal(() -> s.write(sql -> s.categories.update(sql, 9, GROCERIES))));
        assertEquals("There is no category 9.",
                refusal(() -> s.write(sql -> s.categories.setArchived(sql, 9, true))));
        assertEquals(0, s.log().size());
    }

    @Test
    void theDefaultsAreSeededOnceAndLogged() {
        List<CategorySpec> defaults = DefaultCategories.list();
        assertEquals(defaults.size(), seed());
        assertEquals(defaults.size(), s.log().size());
        assertEquals(0, seed());
        assertEquals(defaults.size(), names().size());

        List<Category> all = s.read(s.categories::all);
        for (CategoryKind kind : CategoryKind.values()) {
            assertTrue(all.stream().anyMatch(c -> c.kind() == kind), kind.name());
        }
        assertEquals(List.of("Account Transfers"), all.stream()
                .filter(c -> c.kind() == CategoryKind.TRANSFER).map(Category::name).sorted().toList());
        assertEquals(List.of("Reimbursed"), all.stream()
                .filter(c -> c.kind() == CategoryKind.EXCLUDED).map(Category::name).toList());
        assertEquals(names().size(), names().stream().map(n -> n.toLowerCase(Locale.ROOT)).distinct().count());
    }

    @Test
    void aTableThatHoldsACategoryIsLeftAloneEvenIfItIsArchived() {
        s.write(sql -> s.categories.insert(sql, GROCERIES));
        s.write(sql -> s.categories.setArchived(sql, 1, true));
        assertEquals(0, seed());
        assertEquals(List.of("Groceries"), names());
        assertEquals(2, s.log().size());
    }
}
