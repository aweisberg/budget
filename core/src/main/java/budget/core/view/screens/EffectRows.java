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

import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Stats;
import budget.core.view.Style;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * The list of the transactions that something not yet done would change, a rule being saved or a file being
 * applied: each as it is and as it would be.
 */
final class EffectRows {
    private EffectRows() {}

    /**
     * The list of {@code rows}, each made by {@link #row}. The change that is looked for is what a narrow
     * client keeps: the category, or the merchant name when {@code byName}.
     */
    static ListBlock list(boolean byName, List<Row> rows, Call more) {
        return new ListBlock(List.of(
                elastic("statement", "Statement text", Role.TITLE, 1),
                right("amount", "Amount", Role.VALUE, 4),
                field("category", "Category", byName ? Role.META : Role.SUBTITLE, byName ? 5 : 2),
                elastic("name", "Merchant name", byName ? Role.SUBTITLE : Role.META, byName ? 2 : 5),
                field("date", "Date", Role.STATUS, 3)),
                rows, ListBlock.Select.ROW, null, more);
    }

    /** One transaction, which the row opens; {@code amountCents} is the amount of one copy. */
    static Row row(String txnKey, LocalDate date, long amountCents, String statementText, String categoryNow,
            String categoryAfter, String merchantNow, String merchantAfter) {
        return Row.data(txnKey, Map.of("txn", txnKey), List.of(
                Cell.of(statementText),
                Cell.of(Formatters.money(amountCents), amountCents > 0 ? Style.GOOD : null),
                change(categoryNow, categoryAfter),
                change(merchantNow, merchantAfter),
                Cell.of(Formatters.date(date))));
    }

    /** The three figures over a list of what would change: {@code categories} is a screen's own cell. */
    static Stats stats(int changed, Cell categories, int names) {
        return new Stats(List.of(
                new Stats.Item("Transactions that change", "Transactions that would get another category or name.",
                        count(changed), null),
                categoryChanges(categories),
                nameChanges(names)));
    }

    static Stats.Item categoryChanges(Cell count) {
        return new Stats.Item("Category changes", "Transactions that would move to another category, or to none.",
                count, null);
    }

    static Stats.Item nameChanges(int count) {
        return new Stats.Item("Name changes", "Transactions whose merchant would be shown under another name.",
                count(count), null);
    }

    /** How many of something change: muted when none does. */
    static Cell count(int n) {
        return Cell.of(Formatters.number(n), n == 0 ? Style.MUTED : Style.ACCENT);
    }

    /** What a field is and would be, {@code Uncategorized → Groceries}; muted, and said once, where it stays. */
    private static Cell change(String now, String after) {
        return now.equals(after) ? Cell.of(now, Style.MUTED) : Cell.of(now + " → " + after, Style.ACCENT);
    }
}
