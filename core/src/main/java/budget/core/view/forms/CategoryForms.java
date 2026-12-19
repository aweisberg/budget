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

package budget.core.view.forms;

import static budget.core.model.Words.word;

import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Form.Field;
import budget.core.view.Form.Option;
import budget.core.view.Formatters;
import budget.core.view.Style;
import budget.core.view.screens.CategoriesScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The category form and what each change to the categories says when it is done. The form's fields are
 * {@code name}, {@code group}, {@code kind} (a kind's lower-case word) and {@code sort_order} (a whole number,
 * or empty to come last in the group).
 */
public final class CategoryForms {
    public static final String NAME = "name";
    public static final String GROUP = "group";
    public static final String KIND = "kind";
    public static final String SORT_ORDER = "sort_order";
    public static final String NO_NAME = "A category needs a name.";
    public static final String NO_KIND = "Choose one of the three kinds.";
    public static final String BAD_ORDER = "Type a whole number, or leave it blank to put the category last in its "
            + "group.";

    private CategoryForms() {}

    /** What is typed into the form, as text. */
    public record Draft(String name, String group, String kind, String sortOrder) {
        public static Draft of(Category c) {
            return new Draft(c.name(), c.group(), word(c.kind()), Integer.toString(c.sortOrder()));
        }

        /** A new category: an expense, last in its group. */
        public static Draft empty() {
            return new Draft("", "", word(CategoryKind.EXPENSE), "");
        }
    }

    /**
     * {@code edited} is the category being changed, null for a new one; {@code groups} are the groups in use,
     * in order. {@code errors} are by field name.
     */
    public static Form form(Draft draft, Map<String, String> errors, Category edited, List<String> groups) {
        List<Cell> text = new ArrayList<>(List.of(
                Cell.of("Expense: money spent. It counts as spending and against budgets."),
                Cell.of("Transfer: money moving between your own accounts, such as a card payment. Not counted."),
                Cell.of("Excluded: a reason for leaving a transaction out, such as Reimbursed. Not counted.")));
        if (edited != null) {
            text.add(Cell.of("Changing the kind changes what counts as spending, for every transaction in the "
                    + "category.", Style.WARN));
        }
        if (!groups.isEmpty()) {
            text.add(Cell.of("Groups in use: " + String.join(", ", groups) + ".", Style.MUTED));
        }
        List<Option> kinds = new ArrayList<>();
        for (CategoryKind k : CategoryKind.values()) {
            kinds.add(new Option(word(k), CategoriesScreen.kind(k), k.counts() ? "counted" : "not counted"));
        }
        Call submit = edited == null ? Call.of("category.save")
                : Call.of("category.save", Map.of("ref", CategoriesScreen.ref(edited.id())));
        return new Form(edited == null ? "New category" : "Edit category", text, List.of(
                new Field(NAME, "Name", Field.Type.TEXT, draft.name(), null, true, errors.get(NAME)),
                new Field(GROUP, "Group", Field.Type.TEXT, draft.group(), null, false, errors.get(GROUP)),
                new Field(KIND, "Kind", Field.Type.CHOICE, draft.kind(), kinds, true, errors.get(KIND)),
                new Field(SORT_ORDER, "Order in group", Field.Type.TEXT, draft.sortOrder(), null, false,
                        errors.get(SORT_ORDER))),
                submit, "Save", false);
    }

    /** Why a name cannot be used: {@code holder} has it. Names are compared ignoring case. */
    public static String taken(Category holder) {
        return "There is already a category named “" + holder.name() + "”"
                + (holder.archived() ? ", archived. Bring it back, or choose another name." : ".");
    }

    public static String added(Category c) {
        return "Added " + c.name() + ".";
    }

    /** {@code before} and {@code after} differ. A kind that starts or stops counting is said. */
    public static String saved(Category before, Category after) {
        String saved = "Saved " + after.name() + ".";
        if (before.kind() == after.kind() || (!before.kind().counts() && !after.kind().counts())) {
            return saved;
        }
        return saved + (after.kind().counts() ? " Its amounts now count as spending."
                : " Its amounts no longer count as spending.");
    }

    /** {@code holds} is how many transactions are in the category. */
    public static String archived(Category c, int holds) {
        return "Archived " + c.name() + ". It leaves the choice lists"
                + (holds == 0 ? "." : " and stays on its " + Formatters.transactions(holds) + ".");
    }

    public static String broughtBack(Category c) {
        return "Brought back " + c.name() + ".";
    }
}
