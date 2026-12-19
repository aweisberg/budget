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

import budget.core.app.ConfigApplyService.Outcome;
import budget.core.app.ConfigPlan;
import budget.core.app.ConfigPlan.Change;
import budget.core.app.ConfigPlan.Counts;
import budget.core.app.ConfigPlan.Effect;
import budget.core.app.ConfigPlan.Effects;
import budget.core.app.ConfigYaml.Problem;
import budget.core.app.Page;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import budget.core.view.UiResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What {@code config.apply} answers to a file: everything wrong with it, each with its place in the file, or
 * what applying it would change: how many categories, rules, budget rows and decisions it adds, changes and
 * removes (a category that is archived and a budget that is ended count as removed), how many transactions
 * change category or merchant name, those transactions, newest first, and the decisions it passes over. The
 * transactions are sent a page at a time (05 §12), and {@code config.apply.more} answers the pages after the
 * first. Nothing is applied: {@code Apply} does that, and it sends the file again with the hash of what was
 * shown.
 */
public final class ConfigPlanScreen {
    public static final String METHOD = "config.apply";

    private ConfigPlanScreen() {}

    /**
     * The rows of {@code page} after those the list has, and the call for the ones after them: none where
     * the file, as things are now, changes nothing or cannot be applied.
     */
    public static UiResult more(Map<String, Object> file, Outcome outcome, Page page) {
        return outcome instanceof Outcome.Planned planned
                ? UiResult.rows(rows(planned.plan().effects()), next(file, planned.plan().effects(), page))
                : UiResult.rows(List.of(), null);
    }

    private static Call next(Map<String, Object> file, Effects effects, Page page) {
        return Paging.more(METHOD, Map.of("file", file), page, effects.listed().size(), effects.changed());
    }

    private static List<Row> rows(Effects effects) {
        return effects.listed().stream().map(ConfigPlanScreen::row).toList();
    }

    /**
     * {@code file} is the call's own {@code file}, which names this screen and which {@code Apply} passes on.
     * A plan lists the first {@code page} of the transactions that change.
     */
    public static Screen build(String fileName, Map<String, Object> file, Outcome outcome, Page page) {
        Map<String, Object> named = Map.of("file", file);
        return switch (outcome) {
            case Outcome.Refused refused -> new Screen(Call.of(METHOD, named), "Apply a file", fileName,
                    refused(refused.problems()), List.of(), "Nothing was applied. Correct the file and apply it again.");
            case Outcome.Planned planned when planned.plan().isEmpty() -> new Screen(Call.of(METHOD, named),
                    "Apply a file", fileName, unchanged(planned.plan()), List.of(), "Nothing to apply.");
            case Outcome.Planned planned -> {
                Map<String, Object> apply = new LinkedHashMap<>(named);
                apply.put("sha256", planned.sha256());
                int changed = planned.plan().effects().changed();
                List<Block> blocks = changes(planned.plan(), next(file, planned.plan().effects(), page));
                yield new Screen(Call.of(METHOD, named), "Apply a file", fileName, blocks, List.of(
                        TransactionScreen.ofRow(),
                        new Action("apply", "Apply",
                                "Makes the changes listed here; until then the file has changed nothing.",
                                planned.plan().removes() ? Action.Role.DESTRUCTIVE
                                : Action.Role.PRIMARY, "y", Action.Scope.SCREEN, Call.of(METHOD, apply))),
                        "Not applied yet. Applying changes " + Formatters.transactionsOrNo(changed)
                                + ", after a snapshot is taken.");
            }
        };
    }

    /** Lines of text, which a client wraps, where a list would cut the messages short. */
    private static List<Block> refused(List<Problem> problems) {
        List<Cell> lines = new ArrayList<>();
        for (Problem p : problems) {
            lines.add(Cell.of(p.path().isEmpty() ? p.message() : p.path() + ": " + p.message()));
        }
        return List.of(
                new Text(List.of(Cell.of("This file cannot be applied as it is.", Style.BAD), Cell.of(
                        Formatters.oneOrMany(problems.size(), "One thing is wrong with it:",
                                Formatters.number(problems.size()) + " things are wrong with it:")))),
                new Text(lines));
    }

    private static List<Block> unchanged(ConfigPlan plan) {
        List<Cell> lines = new ArrayList<>();
        lines.add(Cell.of("This file changes nothing.", Style.STRONG));
        lines.add(Cell.of("The categories, rules, totals and budgets are as it says, and so is every decision it "
                + "lists."));
        skipped(lines, plan);
        return List.of(new Text(lines));
    }

    private static List<Block> changes(ConfigPlan plan, Call more) {
        List<Block> blocks = new ArrayList<>();
        blocks.add(new ListBlock(List.of(
                field("section", "What", Role.TITLE, 1),
                right("changes", "Would change", Role.VALUE, 2)),
                List.of(section("Categories", plan.categories()), section("Rules", plan.rules()),
                        section("Totals", plan.totals()), section("Budget rows", plan.budgets()),
                        section("Decisions", plan.decisions())),
                ListBlock.Select.NONE, null));
        List<Cell> notes = new ArrayList<>();
        if (plan.removes()) {
            notes.add(Cell.of("What the file leaves out goes: a category is archived, a rule is removed, "
                    + "a total is removed, a budget ends from this month.", Style.WARN));
        }
        skipped(notes, plan);
        if (!notes.isEmpty()) {
            blocks.add(new Text(notes));
        }
        Effects effects = plan.effects();
        blocks.add(EffectRows.stats(effects.changed(), EffectRows.count(effects.categoryChanges()),
                effects.merchantChanges()));
        if (effects.changed() > 0) {
            blocks.add(new Text(List.of(Cell.of(Formatters.oneOrMany(effects.changed(),
                    "The transaction that changes", "The transactions that change"), Style.STRONG))));
            blocks.add(EffectRows.list(false, rows(effects), more));
        }
        return blocks;
    }

    private static Row section(String name, List<? extends Change> changes) {
        Counts c = Counts.of(changes);
        List<String> said = new ArrayList<>();
        say(said, c.add(), "added");
        say(said, c.change(), "changed");
        say(said, c.remove(), "removed");
        return Row.data(name, null, List.of(Cell.of(name), said.isEmpty() ? Cell.of("nothing", Style.MUTED)
                : Cell.of(String.join(", ", said), c.remove() > 0 ? Style.WARN : Style.ACCENT)));
    }

    private static void say(List<String> said, int n, String what) {
        if (n > 0) {
            said.add(Formatters.number(n) + " " + what);
        }
    }

    private static void skipped(List<Cell> lines, ConfigPlan plan) {
        int n = plan.skipped().size();
        if (n > 0) {
            lines.add(Cell.of(Formatters.counted(n, "decision in the file is passed over: its transaction is",
                    "decisions in the file are passed over: their transactions are")
                    + " not here, or not posted yet."));
        }
    }

    static Row row(Effect e) {
        return EffectRows.row(e.txnKey(), e.date(), e.amountCents(), e.statementText(),
                Labels.category(e.categoryNow(), e.payingNow(), e.moneyInNow()),
                Labels.category(e.categoryAfter(), e.payingAfter(), e.moneyInAfter()),
                e.merchantNow(), e.merchantAfter());
    }
}
