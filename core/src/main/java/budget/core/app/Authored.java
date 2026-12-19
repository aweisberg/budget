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
import budget.core.app.ConfigDocument.CategoryEntry;
import budget.core.app.ConfigDocument.DecisionEntry;
import budget.core.app.ConfigDocument.RuleEntry;
import budget.core.budget.BudgetRow;
import budget.core.budget.Plan;
import budget.core.budget.PlanTotal;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.Manual;
import budget.core.classify.Reasons;
import budget.core.classify.Rule;
import budget.core.store.OverrideVersion;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The authored data as the database holds it, read in one go: every category, the rules in the order they are
 * tested, the plan's totals, every budget row, and the current manual decision of every transaction that has
 * one.
 */
record Authored(List<Category> categories, List<Rule> rules, Plan plan, List<BudgetRow> budgets,
        List<OverrideVersion> decisions) {
    Authored {
        categories = List.copyOf(categories);
        rules = List.copyOf(rules);
        budgets = List.copyOf(budgets);
        decisions = List.copyOf(decisions);
    }

    /**
     * The same as a document, with each category's name for its id. Left out, because they decide nothing: a
     * decision with nothing set, which is one that was cleared, and the budget rows of a category that is not
     * an expense category, which are kept and ignored (03 §4). Totals are by start month, budget rows by
     * category name and start month, decisions by transaction key.
     */
    ConfigDocument document() {
        Map<Long, Category> byId = byId();
        return new ConfigDocument(
                categories.stream().map(c -> new CategoryEntry(c.spec(), c.archived())).toList(),
                rules.stream().map(r -> entry(r, byId)).toList(),
                plan.totals().stream().sorted(Comparator.comparing(PlanTotal::startMonth)).toList(),
                budgets.stream().filter(b -> byId.get(b.categoryId()).kind() == CategoryKind.EXPENSE)
                        .map(b -> entry(b, byId))
                        .sorted(Comparator.comparing(BudgetEntry::category, String.CASE_INSENSITIVE_ORDER)
                                .thenComparing(BudgetEntry::category).thenComparing(BudgetEntry::startMonth))
                        .toList(),
                decisions.stream().map(o -> entry(o, byId, reasons())).filter(d -> !d.decidesNothing())
                        .sorted(Comparator.comparing(DecisionEntry::txnKey)).toList());
    }

    Map<Long, Category> byId() {
        Map<Long, Category> byId = new HashMap<>();
        categories.forEach(c -> byId.put(c.id(), c));
        return byId;
    }

    static RuleEntry entry(Rule r, Map<Long, Category> byId) {
        return new RuleEntry(r.spec().conditions(), name(r.spec().categoryId(), byId), r.spec().merchantName(),
                r.spec().note(), r.enabled());
    }

    static BudgetEntry entry(BudgetRow b, Map<Long, Category> byId) {
        return new BudgetEntry(name(b.categoryId(), byId), b.startMonth(), b.amountCents(), b.keeps());
    }

    /** The categories that exclude, as they are saved. */
    Reasons reasons() {
        return Reasons.among(categories);
    }

    /** A decision as {@code reasons} read it: one from before the reason had its own field gave it as the category. */
    static DecisionEntry entry(OverrideVersion o, Map<Long, Category> byId, Reasons reasons) {
        Manual read = reasons.read(o.categoryId(), o.excludedId(), o.merchant());
        return new DecisionEntry(o.txnKey(), name(read.categoryId(), byId), name(read.excludedId(), byId),
                o.merchant(), o.note(), o.hiddenCount(), o.spreadMonths());
    }

    private static String name(Long categoryId, Map<Long, Category> byId) {
        return categoryId == null ? null : byId.get(categoryId).name();
    }
}
