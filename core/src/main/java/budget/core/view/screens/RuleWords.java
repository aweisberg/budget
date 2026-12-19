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

import budget.core.classify.Category;
import budget.core.classify.Condition;
import budget.core.classify.RuleSpec;
import budget.core.view.Cell;
import budget.core.view.Detail;
import budget.core.view.Detail.Item;
import budget.core.view.Formatters;
import budget.core.view.Style;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** A rule in words: {@code description contains “WILLOW KETTLE” and account equals “citi-card”}. */
public final class RuleWords {
    private RuleWords() {}

    /** Every condition on one line. */
    public static String conditions(RuleSpec spec) {
        return spec.conditions().stream().map(RuleWords::condition).collect(Collectors.joining(" and "));
    }

    public static String condition(Condition c) {
        return c.field().tag() + " " + operator(c.operator()) + " " + quoted(c.value());
    }

    /** An operator, given as JSON spells it, in words. */
    public static String operator(String operator) {
        return switch (operator) {
            case "starts_with" -> "starts with";
            case "ends_with" -> "ends with";
            case "regex" -> "matches";
            default -> operator;
        };
    }

    /** What the rule sets: {@code Groceries}, {@code Groceries, named “Ukejo”} or {@code named “Safojekiles”}. */
    public static String sets(RuleSpec spec, Map<Long, Category> categories) {
        List<String> parts = new ArrayList<>();
        if (spec.categoryId() != null) {
            parts.add(categories.get(spec.categoryId()).name());
        }
        if (spec.merchantName() != null) {
            parts.add("named " + quoted(spec.merchantName()));
        }
        return String.join(", ", parts);
    }

    /** The rule as labelled values: each condition, then what it sets, then its note if it has one. */
    public static List<Detail.Group> detail(RuleSpec spec, Map<Long, Category> categories) {
        List<Item> when = new ArrayList<>();
        for (Condition c : spec.conditions()) {
            when.add(new Item(when.isEmpty() ? "When" : "and", Cell.of(condition(c))));
        }
        Category category = spec.categoryId() == null ? null : categories.get(spec.categoryId());
        List<Item> sets = new ArrayList<>(List.of(
                new Item("Category", category == null ? Cell.of("Left as it is", Style.MUTED)
                        : Cell.of(category.name() + (category.archived() ? " (archived)" : ""))),
                new Item("Merchant name", spec.merchantName() == null ? Cell.of("Left as it is", Style.MUTED)
                        : Cell.of(spec.merchantName()))));
        if (spec.note() != null) {
            sets.add(new Item("Note", Cell.of(spec.note())));
        }
        return List.of(new Detail.Group(null, when), new Detail.Group("Sets", sets));
    }

    /** {@code No transactions}, {@code 1 transaction}, {@code 1,234 transactions}. */
    public static String transactionsOrNone(int n) {
        return n == 0 ? "No transactions" : Formatters.transactions(n);
    }

    private static String quoted(String text) {
        return "“" + text + "”";
    }
}
