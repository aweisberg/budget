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

import budget.core.app.RuleService.Found;
import budget.core.classify.MerchantKey;
import budget.core.classify.Patterns.Pattern;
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
 * {@code screen.patterns} (03 §7): the uncategorised transactions of every account by their key, the one
 * that spent most first. A row is named by the earliest transaction of its pattern, and opening it is making
 * a rule from that transaction: the rule form starts with the key's condition and the suggested category. A
 * pattern whose transactions have all been given a category is not listed again.
 */
public final class PatternsScreen {
    public static final String METHOD = "screen.patterns";
    /** The key that opens this screen from the dashboard and from the transactions list. */
    public static final String KEY = "P";

    private PatternsScreen() {}

    /** The action that opens the patterns. */
    public static Action open() {
        return new Action("patterns", "Patterns",
                "Groups uncategorized transactions by merchant, so one rule can settle each group.",
                Action.Role.NORMAL, KEY, Action.Scope.SCREEN, Call.of(METHOD));
    }

    public static Screen build(List<Found> found) {
        List<Row> rows = new ArrayList<>();
        int transactions = 0;
        for (Found f : found) {
            Pattern p = f.pattern();
            transactions += p.count();
            String first = p.members().getFirst().key();
            rows.add(Row.data(first, Map.of("txn", first), List.of(
                    p.key().map(MerchantKey::key).map(Cell::of).orElse(Cell.of("No text to test", Style.MUTED)),
                    Cell.of(Formatters.number(p.count())),
                    Labels.money(p.totalCents()),
                    Cell.of(String.join(", ", f.accounts())),
                    Cell.of(Formatters.date(p.first())),
                    Cell.of(Formatters.date(p.last())))));
        }
        ListBlock list = new ListBlock(List.of(
                elastic("pattern", "Pattern", Role.TITLE, 1),
                right("count", "Count", Role.VALUE, 2),
                right("total", "Total", Role.STATUS, 3),
                elastic("accounts", "Accounts", Role.SUBTITLE, 4),
                field("first", "First", Role.META, 5),
                field("last", "Last", Role.META, 6)),
                rows, ListBlock.Select.ROW, "No uncategorized transactions: nothing is left to find.");
        Text intro = new Text(List.of(Cell.of("Uncategorized spending by merchant, over every account, the largest "
                + "first. Open one to make its rule: say once what it is, and the list gets shorter.", Style.MUTED)));
        String status = Formatters.counted(transactions, "uncategorized transaction", "uncategorized transactions")
                + ", " + Formatters.counted(rows.size(), "pattern", "patterns");
        return new Screen(Call.of(METHOD), "Patterns", null, List.of(intro, list),
                List.of(Labels.open("Make a rule",
                        "Starts a rule for this pattern's transactions; you see its effect before saving.",
                        Call.of("rule.form"))), status);
    }
}
