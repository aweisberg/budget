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

import budget.core.app.BrowseService.Spread;
import budget.core.budget.Part;
import budget.core.view.Action;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code screen.spread}: the purchases spread over months (03 §3) that have a part in the current month or a
 * later one, the one that ends last first. Each row says what the purchase counts in the current month, how
 * many months it has after that, its total, its last month, its category and when it was bought, and opens
 * the purchase. The total row is what the parts come to in the current month. A purchase whose parts are all
 * behind is not listed: it shows in the lists of its months and on its own screen.
 */
public final class SpreadScreen {
    public static final String METHOD = "screen.spread";

    private SpreadScreen() {}

    /** The action that opens the screen, the same wherever it is offered. */
    static Action open() {
        return new Action("spread_purchases", "Spread purchases",
                "Lists the purchases counted in monthly parts that still have months to come.",
                Action.Role.NORMAL, "S", Action.Scope.SCREEN, Call.of(METHOD));
    }

    /** {@code spreads} are in the order to show them, and each has a part in {@code current} or after it. */
    public static Screen build(YearMonth current, List<Spread> spreads) {
        List<Row> rows = new ArrayList<>();
        long inMonth = 0;
        for (Spread s : spreads) {
            Long now = s.parts().stream().filter(p -> p.month().equals(current)).map(Part::cents).findFirst()
                    .orElse(null);
            long left = s.parts().stream().filter(p -> p.month().isAfter(current)).count();
            inMonth += now == null ? 0 : now;
            rows.add(Row.data(s.txn().key(), Map.of("txn", s.txn().key()), List.of(
                    Cell.of(s.txn().merchant()),
                    now == null ? Labels.none() : Labels.money(-now),
                    Cell.of(Formatters.number(left), left == 0 ? Style.MUTED : null),
                    Labels.money(-s.parts().stream().mapToLong(Part::cents).sum()),
                    Cell.of(Formatters.monthShort(s.parts().getLast().month())),
                    Labels.category(s.txn()),
                    Cell.of(Formatters.date(s.txn().date())))));
        }
        if (!rows.isEmpty()) {
            rows.add(Row.total(List.of(Cell.of("Total", Style.STRONG), Labels.money(-inMonth, Style.STRONG),
                    Cell.of(""), Cell.of(""), Cell.of(""), Cell.of(""), Cell.of(""))));
        }
        String month = Formatters.month(current);
        ListBlock list = new ListBlock(List.of(
                elastic("merchant", "Merchant", Role.TITLE, 1),
                right("month", "This month", Role.VALUE, 2),
                right("left", "Months left", Role.STATUS, 3),
                right("total", "Total", Role.META, 4),
                field("last", "Last month", Role.SUBTITLE, 5),
                field("category", "Category", Role.META, 6),
                field("bought", "Bought", Role.META, 7)),
                rows, ListBlock.Select.ROW, "No purchase has a part in " + month + " or after it. To spread one over "
                        + "months, open it or select it in a list of transactions and choose Spread.");
        return new Screen(Call.of(METHOD), "Spread purchases", "from " + month, List.of(list), List.of(
                TransactionScreen.ofRow(),
                TransactionScreen.spread(Action.Scope.ROW, Call.of(TransactionScreen.SPREAD_FORM))),
                spreads.isEmpty() ? null : Formatters.counted(spreads.size(), "purchase", "purchases"));
    }
}
