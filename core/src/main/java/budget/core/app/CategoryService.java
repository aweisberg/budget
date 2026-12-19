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

import static budget.core.model.LogParams.plain;

import budget.core.classify.Category;
import budget.core.classify.CategorySpec;
import budget.core.classify.DefaultCategories;
import budget.core.store.Categories;
import budget.core.store.Db;
import budget.core.store.Sql;
import budget.core.store.Stores;
import java.util.List;
import java.util.function.Function;

/**
 * Categories (03 §1): the list, and each edit as one transaction that logs the change and recomputes every
 * transaction's classification. Nothing is deleted: a category that is no longer wanted is archived, which
 * takes it out of choice lists and leaves it wherever a rule, a manual decision or history uses it.
 */
public final class CategoryService {
    private static final System.Logger LOG = System.getLogger(CategoryService.class.getName());

    private final Db db;
    private final Categorizer categorizer;
    private final Categories categories;

    public CategoryService(Db db, Stores stores, Categorizer categorizer) {
        this.db = db;
        this.categorizer = categorizer;
        this.categories = stores.categories();
    }

    /** Archived ones included, by group, then by sort order within the group. */
    public List<Category> all() {
        return db.read(categories::all);
    }

    /** Those a form offers: every category that is not archived, in the same order. */
    public List<Category> choices() {
        return all().stream().filter(c -> !c.archived()).toList();
    }

    /** The category of that id, refused with {@link Category#noSuch} when there is none. */
    public Category required(long id) {
        return db.read(sql -> categories.required(sql, id));
    }

    public Category add(CategorySpec spec) {
        return change(sql -> categories.insert(sql, spec));
    }

    public Category update(long id, CategorySpec spec) {
        return change(sql -> categories.update(sql, id, spec));
    }

    public Category setArchived(long id, boolean archived) {
        return change(sql -> categories.setArchived(sql, id, archived));
    }

    /**
     * Gives a database without any category the default list, and returns how many were added. For startup.
     * No transaction can be in a category that did not exist, so nothing is recomputed.
     */
    public int seedDefaults() {
        int added = db.write(sql -> categories.seed(sql, DefaultCategories.list()));
        if (added > 0) {
            LOG.log(System.Logger.Level.INFO, "default categories added: {0}", plain(added));
        }
        return added;
    }

    private <T> T change(Function<Sql, T> edit) {
        return db.write(sql -> {
            T result = edit.apply(sql);
            categorizer.recomputeAll(sql);
            return result;
        });
    }
}
