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

package budget.core.rpc;

import static budget.core.model.Words.word;
import static budget.core.rpc.UiMethods.text;

import budget.core.app.BrowseService;
import budget.core.app.CategoryService;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.view.Message;
import budget.core.view.UiResult;
import budget.core.view.forms.CategoryForms;
import budget.core.view.forms.CategoryForms.Draft;
import budget.core.view.screens.CategoriesScreen;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The categories: the list, and the form that adds one or changes one. {@code category.save} answers with the
 * form when the call has no {@code values}, as {@code category.form} always does, and with the form and its
 * errors when what was typed cannot be saved. {@code category.archive} archives the category of the row, or
 * brings back one that is archived. Each change answers {@code reload} with a line saying what happened.
 */
final class CategoryMethods {
    private final BrowseService browse;
    private final CategoryService categories;

    CategoryMethods(BrowseService browse, CategoryService categories) {
        this.browse = browse;
        this.categories = categories;
    }

    public record CategoryRef(Long category) {
        public CategoryRef {
            if (category == null) {
                throw new IllegalArgumentException("ref.category is required");
            }
        }
    }

    public record SaveValues(String name, String group, String kind, String sortOrder) {}

    /** Without a {@code ref} the category is a new one. */
    public record SaveParams(CategoryRef ref, SaveValues values) {}

    public record ArchiveParams(CategoryRef ref) {
        public ArchiveParams {
            if (ref == null) {
                throw new IllegalArgumentException("ref is required");
            }
        }
    }

    List<RpcMethod<?>> methods() {
        return List.of(
                RpcMethod.of(CategoriesScreen.METHOD, NoParams.class, p -> UiResult.push(
                        CategoriesScreen.build(categories.all(), browse.categoryCounts()))),
                RpcMethod.of("category.form", SaveParams.class, p -> save(new SaveParams(p.ref(), null))),
                RpcMethod.of("category.save", SaveParams.class, this::save),
                RpcMethod.of("category.archive", ArchiveParams.class, this::archive));
    }

    private UiResult save(SaveParams p) {
        Category edited = p.ref() == null ? null : category(p.ref());
        List<Category> all = categories.all();
        SaveValues v = p.values();
        if (v == null) {
            return form(edited == null ? Draft.empty() : Draft.of(edited), Map.of(), edited, all);
        }
        Draft draft = new Draft(text(v.name()), text(v.group()), text(v.kind()), text(v.sortOrder()));
        Map<String, String> errors = new LinkedHashMap<>();
        if (draft.name().isEmpty()) {
            errors.put(CategoryForms.NAME, CategoryForms.NO_NAME);
        } else {
            all.stream().filter(c -> c.name().equalsIgnoreCase(draft.name()))
                    .filter(c -> edited == null || c.id() != edited.id()).findFirst()
                    .ifPresent(c -> errors.put(CategoryForms.NAME, CategoryForms.taken(c)));
        }
        Optional<CategoryKind> kind = Arrays.stream(CategoryKind.values())
                .filter(k -> word(k).equals(draft.kind())).findFirst();
        if (kind.isEmpty()) {
            errors.put(CategoryForms.KIND, CategoryForms.NO_KIND);
        }
        Integer order = null;
        try {
            order = draft.sortOrder().isEmpty() ? null : Integer.valueOf(draft.sortOrder());
        } catch (NumberFormatException e) {
            errors.put(CategoryForms.SORT_ORDER, CategoryForms.BAD_ORDER);
        }
        if (!errors.isEmpty()) {
            return form(draft, errors, edited, all);
        }
        List<Category> others = all.stream().filter(c -> edited == null || c.id() != edited.id()).toList();
        // A group typed in another case is the group that is there.
        String group = others.stream().map(Category::group).filter(g -> g.equalsIgnoreCase(draft.group()))
                .findFirst().orElse(draft.group());
        CategorySpec spec = new CategorySpec(draft.name(), group, kind.get(),
                order != null ? order : lastIn(group, others));
        if (edited == null) {
            return UiResult.said(CategoryForms.added(categories.add(spec)));
        }
        Category saved = categories.update(edited.id(), spec);
        return UiResult.said(saved.equals(edited) ? Message.UNCHANGED : CategoryForms.saved(edited, saved));
    }

    private UiResult archive(ArchiveParams p) {
        Category c = category(p.ref());
        Category now = categories.setArchived(c.id(), !c.archived());
        return UiResult.said(now.archived()
                ? CategoryForms.archived(now, browse.categoryCounts().getOrDefault(now.id(), 0))
                : CategoryForms.broughtBack(now));
    }

    private UiResult form(Draft draft, Map<String, String> errors, Category edited, List<Category> all) {
        List<String> groups = all.stream().map(Category::group).filter(g -> !g.isEmpty()).distinct().toList();
        return UiResult.none().withForm(CategoryForms.form(draft, errors, edited, groups));
    }

    /** The sort order that puts a category after those of {@code others} in {@code group}. */
    private static int lastIn(String group, List<Category> others) {
        return others.stream().filter(c -> c.group().equals(group)).mapToInt(c -> c.sortOrder() + 1).max().orElse(0);
    }

    private Category category(CategoryRef ref) {
        return categories.required(ref.category());
    }
}
