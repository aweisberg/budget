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

import static budget.core.view.screens.Labels.elastic;
import static budget.core.view.screens.Labels.field;
import static budget.core.view.screens.Labels.right;

import budget.core.app.BrowseService.RuleStanding;
import budget.core.classify.Category;
import budget.core.classify.Rule;
import budget.core.view.Action;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code screen.rules}: every rule in the order it is tested, with what it sets and how many of the
 * transactions that show it gives their category and their merchant name now. A disabled rule is muted.
 */
public final class RulesScreen {
    public static final String METHOD = "screen.rules";

    private RulesScreen() {}

    /** The ref that names one rule. */
    public static Map<String, Object> ref(long ruleId) {
        return Map.of("rule", ruleId);
    }

    /** The call that moves the rule of the row: {@code to} is {@code up}, {@code down} or {@code top}. */
    private static Call move(String to) {
        return Call.of("rule.move", Map.of("to", to));
    }

    /** {@code rules} in position order; {@code standing} by rule id, absent for a rule that acts on nothing. */
    public static Screen build(List<Rule> rules, Map<Long, Category> categories, Map<Long, RuleStanding> standing) {
        List<Row> rows = new ArrayList<>();
        for (Rule r : rules) {
            RuleStanding s = standing.getOrDefault(r.id(), RuleStanding.NONE);
            Style dim = r.enabled() ? null : Style.MUTED;
            rows.add(Row.data(Long.toString(r.id()), ref(r.id()), List.of(
                    Cell.of(Formatters.number(r.position()), dim),
                    Cell.of(RuleWords.conditions(r.spec()), dim),
                    Cell.of(RuleWords.sets(r.spec(), categories), dim),
                    count(r.spec().categoryId() != null, s.decides(), dim),
                    count(r.spec().merchantName() != null, s.names(), dim),
                    Cell.of(r.enabled() ? "Enabled" : "Disabled", dim),
                    r.spec().note() == null ? Cell.of("", dim) : Cell.of(r.spec().note(), dim))));
        }
        ListBlock list = new ListBlock(List.of(
                right("position", "#", Role.VALUE, 2),
                elastic("when", "When", Role.TITLE, 1),
                elastic("sets", "Sets", Role.SUBTITLE, 3),
                right("decides", "Decides", Role.META, 4),
                right("names", "Names", Role.META, 5),
                field("state", "State", Role.STATUS, 6),
                elastic("note", "Note", Role.META, 7)),
                rows, ListBlock.Select.ROW,
                "No rules yet. Add one here, or choose “Rule from this” on a transaction.");
        Text intro = new Text(List.of(Cell.of("Tested from the top: the first rule that matches and sets a category "
                + "decides it, and the same for the merchant name. What you decide by hand wins over every rule.",
                Style.MUTED)));
        List<Action> actions = List.of(
                Labels.open("Open", "Shows the rule and the transactions it decides.", Call.of(RuleScreen.METHOD)),
                new Action("new", "New rule",
                        "Writes a rule that categorizes and names what matches; you see its effect first.",
                        Action.Role.PRIMARY, "+", Action.Scope.SCREEN, Call.of("rule.form")),
                Labels.editRule(Action.Scope.ROW, Call.of("rule.form")),
                new Action("up", "Move up",
                        "Tests this rule one place earlier; the first rule that matches a transaction decides.",
                        Action.Role.NORMAL, "<", Action.Scope.ROW, move("up")),
                new Action("down", "Move down",
                        "Tests this rule one place later; the first rule that matches a transaction decides.",
                        Action.Role.NORMAL, ">", Action.Scope.ROW, move("down")),
                new Action("top", "Move to top",
                        "Tests this rule before all others, so that it decides whatever it matches.",
                        Action.Role.NORMAL, "^", Action.Scope.ROW, move("top")),
                Labels.toggleRule(Action.Scope.ROW, Call.of("rule.toggle")),
                new Action("delete", "Delete",
                        "Removes the rule for good once you confirm; the other rules then decide.",
                        Action.Role.DESTRUCTIVE, "-", Action.Scope.ROW, Call.of("rule.delete")));
        long off = rules.stream().filter(r -> !r.enabled()).count();
        String status = Formatters.counted(rules.size(), "rule", "rules")
                + (off == 0 ? "" : ", " + Formatters.number(off) + " disabled");
        return new Screen(Call.of(METHOD), "Rules", null, List.of(intro, list), actions, status);
    }

    /** How many transactions the rule gives a field; a dash where the rule does not set that field. */
    private static Cell count(boolean sets, int n, Style dim) {
        return sets ? Cell.of(Formatters.number(n), dim) : Labels.none();
    }

    /** The params that name one rule. */
    public static Map<String, Object> params(long ruleId) {
        return Map.of("ref", ref(ruleId));
    }
}
