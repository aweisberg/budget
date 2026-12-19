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

import budget.core.app.ConfigDocument.BudgetEntry;
import budget.core.app.ConfigDocument.DecisionEntry;
import budget.core.app.ConfigDocument.RuleEntry;
import budget.core.app.ConfigPlan.BudgetChange;
import budget.core.app.ConfigPlan.CategoryChange;
import budget.core.app.ConfigPlan.DecisionChange;
import budget.core.app.ConfigPlan.RuleChange;
import budget.core.app.ConfigPlan.TotalChange;
import budget.core.app.DecisionService.Decision;
import budget.core.budget.BudgetRow;
import budget.core.classify.Category;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.store.Budgets;
import budget.core.store.PlanTotals;
import budget.core.store.Categories;
import budget.core.store.ChangeLog;
import budget.core.store.Rules;
import budget.core.store.Sql;
import budget.core.store.Stores;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Makes the changes of a plan, inside the caller's transaction, through the store classes, so that each is
 * logged as the same change made from a screen would be. Every row it logs is a part of one change.
 */
final class ConfigApplier {
    private final Sql sql;
    private final ChangeLog parts;
    private final DecisionService decisions;
    private final Categories categories;
    private final Rules rules;
    private final PlanTotals totals;
    private final Budgets budgets;

    /** {@code parts} are the stores that log each row as a part of the one change: {@link Stores#under}. */
    ConfigApplier(Sql sql, Stores parts, DecisionService decisions) {
        this.sql = sql;
        this.parts = parts.changes();
        this.decisions = decisions;
        this.categories = parts.categories();
        this.rules = parts.rules();
        this.totals = parts.plan();
        this.budgets = parts.budgets();
    }

    /** Makes every change of the plan. The caller recomputes the classifications afterwards. */
    void change(ConfigPlan plan) {
        for (CategoryChange c : plan.categories()) {
            switch (c) {
                case CategoryChange.Add add -> {
                    Category added = categories.insert(sql, add.entry().spec());
                    categories.setArchived(sql, added.id(), add.entry().archived());
                }
                case CategoryChange.Alter alter -> {
                    categories.update(sql, alter.before().id(), alter.after().spec());
                    categories.setArchived(sql, alter.before().id(), alter.after().archived());
                }
                case CategoryChange.Archive archive -> categories.setArchived(sql, archive.before().id(), true);
            }
        }
        Map<String, Long> ids = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        categories.all(sql).forEach(c -> ids.put(c.name(), c.id()));
        rules(plan.rules(), ids);
        for (TotalChange c : plan.totals()) {
            switch (c) {
                case TotalChange.Add add -> totals.put(sql, add.total());
                case TotalChange.Alter alter -> totals.put(sql, alter.after());
                case TotalChange.Remove remove -> totals.remove(sql, remove.before().startMonth());
            }
        }
        for (BudgetChange c : plan.budgets()) {
            long category = id(c.category(), ids);
            switch (c) {
                case BudgetChange.Add add -> budgets.put(sql, row(add.entry(), category));
                case BudgetChange.Alter alter -> budgets.put(sql, row(alter.after(), category));
                case BudgetChange.Remove remove -> budgets.remove(sql, category, remove.before().startMonth());
                case BudgetChange.End end -> budgets.put(sql, BudgetRow.end(category, end.from()));
            }
        }
        for (DecisionChange c : plan.decisions()) {
            switch (c) {
                case DecisionChange.Add add -> decide(add.entry(), ids);
                case DecisionChange.Alter alter -> decide(alter.after(), ids);
                case DecisionChange.Clear clear -> decisions.replace(sql, parts, clear.txnKey(), Decision.NONE);
            }
        }
    }

    /**
     * Removes, changes and adds, and then puts the list in the plan's order: each rule the plan gives a place
     * is put right after the rule that comes before it there, so a rule the plan does not name never moves,
     * and one that is already in its place is not moved either.
     */
    private void rules(List<RuleChange> changes, Map<String, Long> ids) {
        Map<Integer, Long> placed = new TreeMap<>();
        for (RuleChange c : changes) {
            switch (c) {
                case RuleChange.Remove remove -> rules.delete(sql, remove.before().id());
                case RuleChange.Alter alter -> {
                    long id = alter.before().id();
                    rules.update(sql, id, spec(alter.after(), ids));
                    rules.setEnabled(sql, id, alter.after().enabled());
                    placed.put(alter.position(), id);
                }
                case RuleChange.Add _ -> { }
                case RuleChange.Move move -> placed.put(move.position(), move.rule().id());
            }
        }
        // A new rule goes to the top, so the last of them first: among themselves they are then in order.
        for (RuleChange c : changes.reversed()) {
            if (c instanceof RuleChange.Add add) {
                Rule added = rules.insert(sql, spec(add.entry(), ids));
                rules.setEnabled(sql, added.id(), add.entry().enabled());
                placed.put(add.position(), added.id());
            }
        }
        Set<Long> moving = new HashSet<>(placed.values());
        List<Long> order = new ArrayList<>(rules.all(sql).stream().map(Rule::id).toList());
        List<Long> staying = order.stream().filter(id -> !moving.contains(id)).toList();
        List<Long> wanted = new ArrayList<>();
        for (int position = 1, next = 0; position <= order.size(); position++) {
            wanted.add(placed.containsKey(position) ? placed.get(position) : staying.get(next++));
        }
        for (int at = 0; at < wanted.size(); at++) {
            Long id = wanted.get(at);
            if (moving.contains(id)) {
                order.remove(id);
                int to = at == 0 ? 0 : order.indexOf(wanted.get(at - 1)) + 1;
                order.add(to, id);
                rules.move(sql, id, to + 1);
            }
        }
    }

    private void decide(DecisionEntry e, Map<String, Long> ids) {
        decisions.replace(sql, parts, e.txnKey(), new Decision(e.category() == null ? null : id(e.category(), ids),
                e.excluded() == null ? null : id(e.excluded(), ids), e.merchant(), e.note(), e.hiddenCount(),
                e.spreadMonths()));
    }

    private static RuleSpec spec(RuleEntry e, Map<String, Long> ids) {
        return new RuleSpec(e.conditions(), e.category() == null ? null : id(e.category(), ids), e.merchantName(),
                e.note());
    }

    private static BudgetRow row(BudgetEntry e, long categoryId) {
        return new BudgetRow(categoryId, e.startMonth(), e.amountCents(), e.keeps());
    }

    private static long id(String category, Map<String, Long> ids) {
        return Objects.requireNonNull(ids.get(category), "a category the plan names");
    }
}
