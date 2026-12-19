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
import budget.core.budget.PlanTotal;
import budget.core.classify.Category;
import budget.core.classify.Rule;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * What applying a file would change (04 §4): for categories, rules, the plan's totals, budgets and decisions
 * the rows to add, change and remove, the decisions passed over because their transaction takes none now, and
 * what the whole does to the transactions that show. What comes from the file names categories as the file
 * does; what is in the database is given as it is there.
 */
public record ConfigPlan(List<CategoryChange> categories, List<RuleChange> rules, List<TotalChange> totals,
        List<BudgetChange> budgets, List<DecisionChange> decisions, List<String> skipped, Effects effects) {
    public ConfigPlan {
        categories = List.copyOf(categories);
        rules = List.copyOf(rules);
        totals = List.copyOf(totals);
        budgets = List.copyOf(budgets);
        decisions = List.copyOf(decisions);
        skipped = List.copyOf(skipped);
        Objects.requireNonNull(effects, "effects");
    }

    public enum Op { ADD, CHANGE, REMOVE }

    public sealed interface Change {
        Op op();
    }

    /** How many rows of one section are added, changed and removed. */
    public record Counts(int add, int change, int remove) {
        public static Counts of(List<? extends Change> changes) {
            return new Counts(count(changes, Op.ADD), count(changes, Op.CHANGE), count(changes, Op.REMOVE));
        }

        private static int count(List<? extends Change> changes, Op op) {
            return (int) changes.stream().filter(c -> c.op() == op).count();
        }

        public int total() {
            return add + change + remove;
        }
    }

    /** How many rows applying would add, change or remove, over every section. */
    public int changes() {
        return (int) all().count();
    }

    /** True when applying would write nothing. */
    public boolean isEmpty() {
        return all().findAny().isEmpty();
    }

    /** True when something would be removed, ended or archived. */
    public boolean removes() {
        return all().anyMatch(c -> c.op() == Op.REMOVE);
    }

    private Stream<Change> all() {
        return Stream.of(categories, rules, totals, budgets, decisions).flatMap(List::stream);
    }

    public sealed interface CategoryChange extends Change {
        record Add(CategoryEntry entry) implements CategoryChange {
            @Override
            public Op op() {
                return Op.ADD;
            }
        }

        /** Any of its name, group, kind, order and whether it is archived. */
        record Alter(Category before, CategoryEntry after) implements CategoryChange {
            @Override
            public Op op() {
                return Op.CHANGE;
            }
        }

        /** The file leaves the category out: it is archived, since a category is never deleted. */
        record Archive(Category before) implements CategoryChange {
            @Override
            public Op op() {
                return Op.REMOVE;
            }
        }
    }

    /** {@code position} is the place in the file's list, from 1. */
    public sealed interface RuleChange extends Change {
        record Add(int position, RuleEntry entry) implements RuleChange {
            @Override
            public Op op() {
                return Op.ADD;
            }
        }

        /** What the rule says changes, and perhaps its place; it keeps its id and the time it was made. */
        record Alter(Rule before, int position, RuleEntry after) implements RuleChange {
            @Override
            public Op op() {
                return Op.CHANGE;
            }
        }

        /** Only the rule's place among the others changes. */
        record Move(Rule rule, int position) implements RuleChange {
            @Override
            public Op op() {
                return Op.CHANGE;
            }
        }

        record Remove(Rule before) implements RuleChange {
            @Override
            public Op op() {
                return Op.REMOVE;
            }
        }
    }

    /** A total of the plan (03 §4.2), which is the one that starts in its month. */
    public sealed interface TotalChange extends Change {
        record Add(PlanTotal total) implements TotalChange {
            @Override
            public Op op() {
                return Op.ADD;
            }
        }

        record Alter(PlanTotal before, PlanTotal after) implements TotalChange {
            @Override
            public Op op() {
                return Op.CHANGE;
            }
        }

        /** The file leaves the total out: the one before it runs on, or the plan begins later. */
        record Remove(PlanTotal before) implements TotalChange {
            @Override
            public Op op() {
                return Op.REMOVE;
            }
        }
    }

    /** {@code category} is the category's name once the plan's category changes are made. */
    public sealed interface BudgetChange extends Change {
        String category();

        record Add(BudgetEntry entry) implements BudgetChange {
            @Override
            public String category() {
                return entry.category();
            }

            @Override
            public Op op() {
                return Op.ADD;
            }
        }

        record Alter(BudgetRow before, BudgetEntry after) implements BudgetChange {
            @Override
            public String category() {
                return after.category();
            }

            @Override
            public Op op() {
                return Op.CHANGE;
            }
        }

        /** The file gives the category other rows and not this one. */
        record Remove(String category, BudgetRow before) implements BudgetChange {
            @Override
            public Op op() {
                return Op.REMOVE;
            }
        }

        /** The file gives the category no row at all: its budget ends from {@code from}, and earlier months stay. */
        record End(String category, YearMonth from) implements BudgetChange {
            @Override
            public Op op() {
                return Op.REMOVE;
            }
        }
    }

    public sealed interface DecisionChange extends Change {
        String txnKey();

        /** The transaction has no decision in force. */
        record Add(DecisionEntry entry) implements DecisionChange {
            @Override
            public String txnKey() {
                return entry.txnKey();
            }

            @Override
            public Op op() {
                return Op.ADD;
            }
        }

        record Alter(DecisionEntry before, DecisionEntry after) implements DecisionChange {
            @Override
            public String txnKey() {
                return after.txnKey();
            }

            @Override
            public Op op() {
                return Op.CHANGE;
            }
        }

        /** The file lists the transaction with nothing decided, which clears what is. */
        record Clear(DecisionEntry before) implements DecisionChange {
            @Override
            public String txnKey() {
                return before.txnKey();
            }

            @Override
            public Op op() {
                return Op.REMOVE;
            }
        }
    }

    /**
     * What the plan does to the transactions that show: {@code changed} of them change category or merchant
     * name, {@code categoryChanges} the one and {@code merchantChanges} the other. {@code listed} is one
     * page of them, which are newest first.
     */
    public record Effects(int changed, int categoryChanges, int merchantChanges, List<Effect> listed) {
        public Effects {
            listed = List.copyOf(listed);
        }
    }

    /**
     * One transaction that changes: what it is now and what it would be. A category is the name of the one it
     * counts under, so of its reason when it is excluded, as it is now and as the file has it, null for none.
     * {@code payingNow} and {@code payingAfter} are the card it pays where it is a card payment, which has no
     * category, and null where it is not; {@code moneyInNow} and {@code moneyInAfter} say that it has none
     * because it is money in (03 §5.5). {@code amountCents} is the amount of one copy.
     */
    public record Effect(String txnKey, LocalDate date, long amountCents, String statementText, String categoryNow,
            String categoryAfter, String merchantNow, String merchantAfter, PaidCard payingNow,
            PaidCard payingAfter, boolean moneyInNow, boolean moneyInAfter) {}
}
