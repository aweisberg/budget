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

import budget.core.budget.Keeps;
import budget.core.budget.PlanTotal;
import budget.core.classify.CategorySpec;
import budget.core.classify.Condition;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;

/**
 * Everything the user has authored, as the export file states it (04 §4): categories, rules in the order they
 * are tested, the totals of the plan (03 §4.2), budget rows and manual decisions. A category is referred to
 * by its name, never by an id, so the same document means the same thing in another database. A document
 * that {@link ConfigYaml} has read is valid in itself: every name it refers to is one of its own categories,
 * spelled as that category spells it, and no two totals start in one month.
 */
public record ConfigDocument(List<CategoryEntry> categories, List<RuleEntry> rules, List<PlanTotal> plan,
        List<BudgetEntry> budgets, List<DecisionEntry> decisions) {
    public static final int VERSION = 1;

    public ConfigDocument {
        categories = List.copyOf(categories);
        rules = List.copyOf(rules);
        plan = List.copyOf(plan);
        budgets = List.copyOf(budgets);
        decisions = List.copyOf(decisions);
    }

    public record CategoryEntry(CategorySpec spec, boolean archived) {
        public CategoryEntry {
            Objects.requireNonNull(spec, "spec");
        }

        public String name() {
            return spec.name();
        }
    }

    /** {@code category}, {@code merchantName} and {@code note} are null where the rule does not set them. */
    public record RuleEntry(List<Condition> conditions, String category, String merchantName, String note,
            boolean enabled) {
        public RuleEntry {
            conditions = List.copyOf(conditions);
        }
    }

    /** A null amount ends the budget from {@code startMonth}; such a row keeps nothing. */
    public record BudgetEntry(String category, YearMonth startMonth, Long amountCents, Keeps keeps) {
        public BudgetEntry {
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(startMonth, "startMonth");
            Objects.requireNonNull(keeps, "keeps");
            keeps = amountCents == null ? Keeps.MONTH : keeps;
        }
    }

    /**
     * What is decided for one transaction; null and zero where nothing is. {@code excluded} is the reason the
     * transaction is excluded for, a category of kind {@code excluded}, beside its {@code category}. A file
     * that gives a reason as the category is read as giving the reason.
     * {@code spreadMonths} is over how many months the transaction counts (03 §3).
     */
    public record DecisionEntry(String txnKey, String category, String excluded, String merchant, String note,
            int hiddenCount, Integer spreadMonths) {
        public DecisionEntry {
            Objects.requireNonNull(txnKey, "txnKey");
        }

        /** True when nothing is decided: applied, such an entry clears the transaction's decision. */
        public boolean decidesNothing() {
            return category == null && excluded == null && merchant == null && note == null && hiddenCount == 0
                    && spreadMonths == null;
        }
    }
}
