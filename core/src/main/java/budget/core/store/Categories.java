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

import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.model.DomainException;
import java.util.List;
import java.util.Optional;

/**
 * {@code category}: edited in place, never deleted. Each row that actually changes gets a {@code change_log} row
 * of kind {@code category} with the row before and after. Names are unique ignoring case.
 */
public final class Categories {
    private static final String SELECT = "SELECT id, name, grp, kind, archived, sort_order FROM category";

    private final ChangeLog changeLog;

    public Categories(ChangeLog changeLog) {
        this.changeLog = changeLog;
    }

    /** Archived ones included, by group, then by sort order within the group. */
    public List<Category> all(Sql sql) {
        return sql.query(SELECT + " ORDER BY grp COLLATE NOCASE, grp, sort_order, name COLLATE NOCASE, id",
                Categories::map);
    }

    public Optional<Category> byId(Sql sql, long id) {
        return sql.one(SELECT + " WHERE id = ?", Categories::map, id);
    }

    /** Ignoring case. */
    public Optional<Category> byName(Sql sql, String name) {
        return all(sql).stream().filter(c -> c.name().equalsIgnoreCase(name)).findFirst();
    }

    public Category insert(Sql sql, CategorySpec spec) {
        requireFreeName(sql, spec.name(), null);
        long id = sql.insert("INSERT INTO category (name, grp, kind, archived, sort_order) VALUES (?, ?, ?, 0, ?)",
                spec.name(), spec.group(), Text.of(spec.kind()), spec.sortOrder());
        Category added = new Category(id, spec, false);
        log(sql, null, added);
        return added;
    }

    /** Writes and logs nothing when {@code spec} is what the row already holds. */
    public Category update(Sql sql, long id, CategorySpec spec) {
        Category before = required(sql, id);
        requireFreeName(sql, spec.name(), id);
        return write(sql, before, new Category(id, spec, before.archived()));
    }

    /** Archives the category or brings it back. Writes and logs nothing when it is already so. */
    public Category setArchived(Sql sql, long id, boolean archived) {
        Category before = required(sql, id);
        return write(sql, before, new Category(id, before.spec(), archived));
    }

    /**
     * Gives a table that holds no category the whole of {@code defaults}, and one that holds any, archived or
     * not, nothing (03 §1). Returns how many were added.
     */
    public int seed(Sql sql, List<CategorySpec> defaults) {
        if (!all(sql).isEmpty()) {
            return 0;
        }
        defaults.forEach(spec -> insert(sql, spec));
        return defaults.size();
    }

    /** The category of that id, which a caller was given and so must be there. */
    public Category required(Sql sql, long id) {
        return byId(sql, id).orElseThrow(() -> new DomainException(Category.noSuch(id)));
    }

    private void requireFreeName(Sql sql, String name, Long exceptId) {
        byName(sql, name).filter(c -> exceptId == null || c.id() != exceptId).ifPresent(c -> {
            throw new DomainException("There is already a category named “" + c.name() + "”.");
        });
    }

    private Category write(Sql sql, Category before, Category after) {
        if (!after.equals(before)) {
            sql.update("UPDATE category SET name = ?, grp = ?, kind = ?, archived = ?, sort_order = ? WHERE id = ?",
                    after.name(), after.group(), Text.of(after.kind()), after.archived(), after.sortOrder(),
                    after.id());
            log(sql, before, after);
        }
        return after;
    }

    private void log(Sql sql, Category before, Category after) {
        changeLog.append(sql, ChangeDetail.CategoryEdit.of(before, after));
    }

    private static Category map(Row r) {
        return new Category(r.lng("id"), new CategorySpec(r.str("name"), r.str("grp"),
                Text.parse(CategoryKind.class, r.str("kind")), r.integer("sort_order")), r.lng("archived") != 0);
    }
}
