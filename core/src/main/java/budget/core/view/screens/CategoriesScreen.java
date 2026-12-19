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

import static budget.core.view.screens.Labels.field;
import static budget.core.view.screens.Labels.right;

import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.view.Action;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * {@code screen.categories}: every category under its group, with its kind and how many of the transactions
 * that show are in it. An archived category is muted and comes last in its group. Opening a row lists the
 * category's transactions.
 */
public final class CategoriesScreen {
    public static final String METHOD = "screen.categories";
    /** The heading of the categories without a group. */
    public static final String NO_GROUP = "No group";

    private CategoriesScreen() {}

    /** The ref that names one category. */
    public static Map<String, Object> ref(long categoryId) {
        return Map.of("category", categoryId);
    }

    /** A kind in a word. */
    public static String kind(CategoryKind kind) {
        return switch (kind) {
            case EXPENSE -> "Expense";
            case TRANSFER -> "Transfer";
            case EXCLUDED -> "Excluded";
        };
    }

    /** {@code categories} in category order; {@code counts} by id, absent for a category that holds none. */
    public static Screen build(List<Category> categories, Map<Long, Integer> counts) {
        List<Row> rows = new ArrayList<>();
        String group = null;
        // Stable, so each group keeps its order with the archived ones moved to its end.
        List<Category> ordered = new ArrayList<>(categories);
        List<String> groups = categories.stream().map(Category::group).distinct().toList();
        ordered.sort(Comparator.<Category>comparingInt(c -> groups.indexOf(c.group()))
                .thenComparing(Category::archived));
        for (Category c : ordered) {
            if (!c.group().equals(group)) {
                group = c.group();
                rows.add(Row.group(List.of(Cell.of(group.isEmpty() ? NO_GROUP : group), Cell.of(""), Cell.of(""),
                        Cell.of(""))));
            }
            Style dim = c.archived() ? Style.MUTED : null;
            rows.add(Row.data(Long.toString(c.id()), ref(c.id()), List.of(
                    Cell.of(c.name(), dim),
                    Cell.of(Formatters.number(counts.getOrDefault(c.id(), 0)), dim),
                    Cell.of(kind(c.kind()), c.archived() || !c.kind().counts() ? Style.MUTED : null),
                    Cell.of(c.archived() ? "Archived" : "", dim))));
        }
        ListBlock list = new ListBlock(List.of(
                field("category", "Category", Role.TITLE, 1),
                right("transactions", "Transactions", Role.VALUE, 2),
                field("kind", "Kind", Role.SUBTITLE, 3),
                field("state", "State", Role.STATUS, 4)),
                rows, ListBlock.Select.ROW, "No categories yet. Add one.");
        List<Action> actions = List.of(
                TransactionsScreen.ofRow("Transactions"),
                new Action("new", "New category",
                        "Adds a category: for spending, for transfers, or as a reason to exclude.",
                        Action.Role.PRIMARY, "+", Action.Scope.SCREEN, Call.of("category.form")),
                new Action("edit", "Edit",
                        "Changes the category's name, its kind, its group or its place in the group.",
                        Action.Role.NORMAL, "e", Action.Scope.ROW, Call.of("category.form")),
                new Action("archive", "Archive or bring back",
                        "Retires the category from the choices and keeps its transactions, or brings it back.",
                        Action.Role.NORMAL, "o", Action.Scope.ROW, Call.of("category.archive")));
        long archived = categories.stream().filter(Category::archived).count();
        String status = Formatters.counted(categories.size(), "category", "categories")
                + (archived == 0 ? "" : ", " + Formatters.number(archived) + " archived");
        return new Screen(Call.of(METHOD), "Categories", null, List.of(list), actions, status);
    }
}
