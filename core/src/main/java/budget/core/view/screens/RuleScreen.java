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

import budget.core.app.BrowseService.RuleUse;
import budget.core.app.BrowseService.RuleUses;
import budget.core.app.BrowseService.Txn;
import budget.core.app.Page;
import budget.core.classify.Category;
import budget.core.classify.Rule;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Detail;
import budget.core.view.Detail.Item;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import budget.core.view.UiResult;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code screen.rule {ref: {rule}}}: one rule, then the transactions that show which it acts on now, newest
 * first: those it gives their category or their exclusion, their merchant name or both. The list is sent a
 * page at a time (05 §12), and {@code screen.rule.more} answers the pages after the first.
 */
public final class RuleScreen {
    public static final String METHOD = "screen.rule";

    private final ZoneId zone;

    public RuleScreen(ZoneId zone) {
        this.zone = zone;
    }

    /** The rows of {@code page} after those the list has, and the call for the ones after them. */
    public static UiResult more(Rule rule, RuleUses uses, Page page) {
        return UiResult.rows(rows(uses), next(rule.id(), uses, page));
    }

    private static Call next(long ruleId, RuleUses uses, Page page) {
        return Paging.more(METHOD, RulesScreen.params(ruleId), page, uses.rows().size(), uses.count());
    }

    private static List<Row> rows(RuleUses uses) {
        List<Row> rows = new ArrayList<>();
        for (RuleUse u : uses.rows()) {
            Txn t = u.txn();
            rows.add(Row.data(t.key(), Map.of("txn", t.key()), List.of(
                    Cell.of(t.merchant()),
                    Cell.of(Formatters.money(t.totalCents()), t.totalCents() > 0 ? Style.GOOD : null),
                    Labels.category(t),
                    Cell.of(Formatters.date(t.date())),
                    Cell.of(gives(u)),
                    Cell.of(t.accountName()),
                    Cell.of(t.statementText()))));
        }
        return rows;
    }

    private static String gives(RuleUse u) {
        String decided = u.category() ? "Category" : u.excludes() ? "Exclusion" : null;
        return decided == null ? "Name" : u.merchant() ? decided + " and name" : decided;
    }

    /** {@code rules} is how many rules there are; {@code uses} is the first {@code page} of what it acts on. */
    public Screen build(Rule rule, int rules, Map<Long, Category> categories, RuleUses uses, Page page) {
        List<Detail.Group> groups = new ArrayList<>(RuleWords.detail(rule.spec(), categories));
        List<Item> standing = new ArrayList<>();
        standing.add(new Item("State", rule.enabled() ? Cell.of("Enabled")
                : Cell.of("Disabled: it is not tested", Style.WARN)));
        standing.add(new Item("Position", Cell.of(Formatters.number(rule.position()) + " of "
                + Formatters.number(rules))));
        if (rule.spec().categoryId() != null) {
            standing.add(new Item("Decides", Cell.of(RuleWords.transactionsOrNone(uses.decides()))));
        }
        if (rule.spec().merchantName() != null) {
            standing.add(new Item("Names", Cell.of(RuleWords.transactionsOrNone(uses.names()))));
        }
        standing.add(new Item("Added", Cell.of(Labels.time(rule.createdAt(), zone))));
        groups.add(new Detail.Group("Now", standing));

        List<Block> blocks = List.of(new Detail(groups),
                new Text(List.of(Cell.of("Transactions it decides now", Style.STRONG))),
                new ListBlock(List.of(
                        elastic("merchant", "Merchant", Role.TITLE, 1),
                        right("amount", "Amount", Role.VALUE, 2),
                        field("category", "Category", Role.SUBTITLE, 3),
                        field("date", "Date", Role.STATUS, 4),
                        field("gives", "The rule gives", Role.META, 5),
                        field("account", "Account", Role.META, 6),
                        elastic("statement", "Statement text", Role.META, 7)),
                        rows(uses), ListBlock.Select.ROW, rule.enabled() ? "No transaction, as things stand."
                                : "None: the rule is disabled.", next(rule.id(), uses, page)));
        Map<String, Object> params = RulesScreen.params(rule.id());
        List<Action> actions = List.of(
                TransactionScreen.ofRow(),
                Labels.editRule(Action.Scope.SCREEN, Call.of("rule.form", params)),
                Labels.toggleRule(Action.Scope.SCREEN, Call.of("rule.toggle", params)));
        return new Screen(Call.of(METHOD, params), Labels.rule(rule), null, blocks, actions, null);
    }
}
