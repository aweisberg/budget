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

import budget.core.app.Page;
import budget.core.app.RuleService.Effect;
import budget.core.app.RuleService.Preview;
import budget.core.classify.Category;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Detail;
import budget.core.view.Formatters;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Stats;
import budget.core.view.Style;
import budget.core.view.Text;
import budget.core.view.UiResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What {@code rule.preview} answers: the rule as typed, how many of the transactions that show it matches and
 * how many of those would change category and merchant name, what keeps matches from changing, and the
 * matches, newest first, with what each is now and would be. The matches are sent a page at a time (05 §12),
 * and {@code rule.preview.more} answers the pages after the first. The status line says how many
 * transactions saving would change, which is what {@code rule.save} then reports. Nothing is saved:
 * {@code Save rule} does that, and {@code Edit} opens the form again with what was typed.
 */
public final class RulePreviewScreen {
    public static final String METHOD = "rule.preview";

    private RulePreviewScreen() {}

    /** The rows of {@code page} after those the list has, and the call for the ones after them. */
    public static UiResult more(Preview v, Map<Long, Category> categories, Map<String, Object> draft, Page page) {
        return UiResult.rows(rows(v, categories), next(v, draft, page));
    }

    private static Call next(Preview v, Map<String, Object> draft, Page page) {
        return Paging.more(METHOD, draft, page, v.listed().size(), v.matched());
    }

    private static List<Row> rows(Preview v, Map<Long, Category> categories) {
        return v.listed().stream().map(e -> row(e, categories)).toList();
    }

    /**
     * {@code draft} is the call's own {@code ref}, if it has one, and {@code values}: what names this preview
     * and what its actions pass on. {@code edited} says the rule is a saved one being changed. {@code v}
     * lists the first {@code page} of the matches.
     */
    public static Screen build(Preview v, boolean edited, Map<Long, Category> categories, Map<String, Object> draft,
            Page page) {
        List<Block> blocks = new ArrayList<>();
        blocks.add(new Detail(RuleWords.detail(v.rule().spec(), categories)));
        blocks.add(new Stats(List.of(
                new Stats.Item("Matches", "Transactions the rule's conditions fit, in all accounts and months.",
                        Cell.of(Formatters.number(v.matched()), v.matched() == 0 ? Style.WARN : null), null),
                EffectRows.categoryChanges(EffectRows.count(v.categoryChanges())),
                EffectRows.nameChanges(v.merchantChanges()))));
        List<Cell> notes = notes(v);
        if (!notes.isEmpty()) {
            blocks.add(new Text(notes));
        }
        if (v.matched() > 0) {
            blocks.add(new Text(List.of(Cell.of(Formatters.oneOrMany(v.matched(), "The transaction it matches",
                    "The transactions it matches"), Style.STRONG))));
            // The change the rule is made for is the name where the rule sets no category.
            blocks.add(EffectRows.list(v.rule().spec().categoryId() == null, rows(v, categories),
                    next(v, draft, page)));
        }
        List<Action> actions = List.of(
                TransactionScreen.ofRow(),
                new Action("save", "Save rule",
                        "Saves the rule, which makes the changes listed here.",
                        Action.Role.PRIMARY, "y", Action.Scope.SCREEN, Call.of("rule.save", draft)),
                Labels.editRule(Action.Scope.SCREEN, Call.replacing("rule.form", draft)));
        String subtitle = edited ? "Rule " + v.rule().position() + ", as edited"
                : v.rule().position() == 1 ? "A new rule, tested first" : "A new rule, as rule " + v.rule().position();
        String status = "Not saved yet. Saving changes " + Formatters.transactionsOrNo(v.changed()) + ".";
        return new Screen(Call.of(METHOD, draft), "Rule preview", subtitle, blocks, actions, status);
    }

    /** What the counts do not say by themselves. */
    private static List<Cell> notes(Preview v) {
        List<Cell> notes = new ArrayList<>();
        if (!v.rule().enabled()) {
            notes.add(Cell.of("This rule is disabled: it changes nothing until it is enabled.", Style.WARN));
        }
        if (v.matched() == 0) {
            notes.add(Cell.of("It matches no transactions now. It can still be saved for those to come.",
                    Style.WARN));
        }
        if (v.keptByDecision() > 0) {
            notes.add(Cell.of(of(v.keptByDecision()) + " " + keeps(v.keptByDecision())
                    + " what you decided by hand."));
        }
        if (v.keptAsPayment() > 0) {
            notes.add(Cell.of(of(v.keptAsPayment()) + " " + Formatters.oneOrMany(v.keptAsPayment(),
                    "is a card payment and stays one: no rule gives a payment a category.",
                    "are card payments and stay so: no rule gives a payment a category.")));
        }
        if (v.keptByRule() > 0) {
            notes.add(Cell.of(of(v.keptByRule()) + " " + keeps(v.keptByRule())
                    + " what a rule tested before this one gives."));
        }
        if (v.others() > 0) {
            notes.add(Cell.of(Formatters.transactions(v.others()) + " that the rule decides now would no longer "
                    + "match, and " + Formatters.oneOrMany(v.others(), "changes", "change") + " too.", Style.WARN));
        }
        return notes;
    }

    private static String of(int n) {
        return Formatters.number(n) + " of the matches";
    }

    private static String keeps(int n) {
        return Formatters.oneOrMany(n, "keeps", "keep");
    }

    private static Row row(Effect e, Map<Long, Category> categories) {
        return EffectRows.row(e.txnKey(), e.date(), e.amountCents(), e.statementText(),
                category(e.categoryNow(), e.moneyInNow(), e, categories),
                category(e.categoryAfter(), e.moneyInAfter(), e, categories), e.merchantNow(), e.merchantAfter());
    }

    private static String category(Long id, boolean moneyIn, Effect e, Map<Long, Category> categories) {
        return Labels.category(id == null ? null : categories.get(id).name(), e.paying(), moneyIn);
    }
}
