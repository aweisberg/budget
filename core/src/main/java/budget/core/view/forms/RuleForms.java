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

import budget.core.app.BrowseService.RuleStanding;
import budget.core.app.BrowseService.Txn;
import budget.core.classify.Category;
import budget.core.classify.Rule;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Form.Field;
import budget.core.view.Form.Option;
import budget.core.view.Formatters;
import budget.core.view.Style;
import budget.core.view.screens.RuleWords;
import budget.core.view.screens.RulesScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The rule form, the confirmation that deletes a rule, and what each change to the rules says when it is done.
 * The form's submit is {@code rule.preview}: nothing is saved before the user has seen what the rule would
 * change.
 */
public final class RuleForms {
    private RuleForms() {}

    /**
     * {@code edited} is the saved rule being changed, null for a new one; {@code from} the transaction a new
     * rule is made from, null without one. {@code offered} are the categories to choose from, in order.
     * {@code errors} are by field name.
     */
    public static Form form(RuleDraft draft, Map<String, String> errors, Rule edited, Txn from, List<Category> offered,
            Call submit) {
        List<Cell> text = new ArrayList<>();
        if (from != null) {
            text.add(Cell.of("From " + TxnForms.which(from).text(), Style.STRONG));
        }
        text.add(Cell.of("Every condition must match. Text is compared ignoring case, and a shorter text matches "
                + "more."));
        text.add(Cell.of("A merchant name is optional: left empty, each transaction keeps the name it shows now."));
        text.add(Cell.of("Nothing is saved until you have seen what the rule would change.", Style.MUTED));

        List<Option> tested = List.of(
                new Option("", "(none)", null),
                new Option("description", "description", "the statement's text"),
                new Option("merchant", "merchant", "the source's merchant text"),
                new Option("account", "account", "an account's id"));
        List<Option> operators = RuleDraft.OPERATORS.stream().map(o -> new Option(o, RuleWords.operator(o),
                o.equals("regex") ? "a regular expression" : null)).toList();

        List<Field> fields = new ArrayList<>();
        for (int n = 1; n <= RuleDraft.ROWS; n++) {
            RuleDraft.Row row = draft.rows().get(n - 1);
            fields.add(new Field(RuleDraft.field(n), "Condition " + n, Field.Type.CHOICE, row.field(), tested, false,
                    errors.get(RuleDraft.field(n))));
            fields.add(new Field(RuleDraft.op(n), "Operator " + n, Field.Type.CHOICE, row.op(), operators, false,
                    errors.get(RuleDraft.op(n))));
            fields.add(new Field(RuleDraft.value(n), "Value " + n, Field.Type.TEXT, row.value(), null, false,
                    errors.get(RuleDraft.value(n))));
        }
        List<Option> categories = new ArrayList<>(List.of(new Option("", "(leave the category as it is)", null)));
        offered.forEach(c -> categories.add(new Option(Long.toString(c.id()), c.name(),
                c.archived() ? "archived" : c.group())));
        fields.add(new Field(RuleDraft.CATEGORY, "Category", Field.Type.CHOICE, draft.category(), categories, false,
                errors.get(RuleDraft.CATEGORY)));
        fields.add(new Field(RuleDraft.MERCHANT, "Merchant name", Field.Type.TEXT, draft.merchant(), null, false,
                errors.get(RuleDraft.MERCHANT)));
        fields.add(new Field(RuleDraft.NOTE, "Note", Field.Type.TEXT, draft.note(), null, false,
                errors.get(RuleDraft.NOTE)));
        return new Form(edited == null ? "New rule" : "Edit rule " + edited.position(), text, fields, submit,
                "Preview", false);
    }

    /** The confirmation that deletes a rule, saying what it decides now. */
    public static Form delete(Rule rule, Map<Long, Category> categories, RuleStanding standing) {
        List<String> does = new ArrayList<>();
        if (rule.spec().categoryId() != null) {
            does.add("decides the category of " + Formatters.transactionsOrNo(standing.decides()));
        }
        if (rule.spec().merchantName() != null) {
            does.add("names " + Formatters.transactionsOrNo(standing.names()));
        }
        boolean acts = standing.decides() + standing.names() > 0;
        return new Form("Delete rule " + rule.position() + "?", List.of(
                Cell.of(RuleWords.conditions(rule.spec()), Style.STRONG),
                Cell.of("Sets: " + RuleWords.sets(rule.spec(), categories)),
                Cell.of("Now it " + String.join(" and ", does) + "."
                        + (acts ? " They go back to what the other rules say." : "")),
                Cell.of("A deleted rule is gone. Disabling it stops it just the same and can be undone.",
                        Style.MUTED)),
                List.of(), Call.of("rule.delete", RulesScreen.params(rule.id())), "Delete", true);
    }

    /** {@code position} is where the rule was added. */
    public static String added(int position, int changed) {
        return "Saved as rule " + position + ". " + changed(changed);
    }

    public static String saved(Rule rule, int changed) {
        return "Rule " + rule.position() + " saved. " + changed(changed);
    }

    public static String moved(Rule rule, int changed) {
        return "Now rule " + rule.position() + ". " + changed(changed);
    }

    public static String toggled(Rule rule, int changed) {
        return "Rule " + rule.position() + (rule.enabled() ? " enabled. " : " disabled. ") + changed(changed);
    }

    public static String deleted(Rule rule, int changed) {
        return "Rule " + rule.position() + " deleted. " + changed(changed);
    }

    /** {@code No transactions changed.}, {@code 1 transaction changed.}, {@code 12 transactions changed.} */
    public static String changed(int n) {
        return RuleWords.transactionsOrNone(n) + " changed.";
    }
}
