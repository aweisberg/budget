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

import budget.core.budget.Ahead;
import budget.core.budget.MonthRange;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Stats;
import budget.core.view.Style;
import budget.core.view.Text;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code screen.ahead}: the months after the current one (03 §4.2). What is left of discretionary now and what
 * it usually spends in a month; then a row for each month ahead with its total, what is budgeted, what it adds
 * to discretionary, and what discretionary would have left by its end: at most, if nothing more were spent
 * from it and each budget were spent in full, and likely, if it is spent at the usual rate. A plan without a
 * whole month behind it has no usual rate and no such column. Without a total in the current month the screen
 * says how to set one.
 */
public final class AheadScreen {
    public static final String METHOD = "screen.ahead";
    /** How many months the screen looks ahead. */
    public static final int MONTHS = 12;

    private AheadScreen() {}

    /** The action that opens the screen, the same wherever it is offered. */
    static Action open() {
        return new Action("ahead", "Look ahead",
                "Shows what the next twelve months leave to spend if the budgets hold.",
                Action.Role.NORMAL, "a", Action.Scope.SCREEN, Call.of(METHOD));
    }

    /** What discretionary would have left, bad when that is less than nothing. */
    private static Cell left(long cents) {
        return Labels.money(cents, cents < 0 ? Style.BAD : null);
    }

    /** {@code Jun 2026 to Nov 2026}, or the one month. */
    private static String months(MonthRange range) {
        return range.first().equals(range.last()) ? Formatters.monthShort(range.first())
                : Formatters.monthShort(range.first()) + " to " + Formatters.monthShort(range.last());
    }

    /** One line: what discretionary would have left by the end of a month ahead. */
    static Cell by(Ahead.Line line) {
        return Cell.of(BudgetScreen.DISCRETIONARY + " by the end of " + Formatters.month(line.month()) + ": at most "
                + Formatters.money(line.ahead())
                + (line.likely() == null ? "" : ", likely " + Formatters.money(line.likely())) + ".");
    }

    public static Screen build(Ahead ahead) {
        String current = Formatters.month(ahead.current());
        List<Block> blocks = new ArrayList<>();
        if (ahead.discretionary() == null) {
            blocks.add(new Text(List.of(ahead.planStart() == null
                    ? Cell.of("No month has a total yet. Open Budget and choose Set total to say what may be spent "
                            + "in a month: what the budgets do not take of it is discretionary, and this screen "
                            + "shows what it comes to in the months ahead.")
                    : Cell.of("The plan begins in " + Formatters.month(ahead.planStart()) + ". Until then there is "
                            + "nothing to look ahead from."))));
        } else {
            Ahead.Usual usual = ahead.usual();
            List<Stats.Item> stats = new ArrayList<>();
            stats.add(BudgetScreen.leftOfDiscretionary(ahead.discretionary(), "in " + current));
            if (usual != null) {
                stats.add(new Stats.Item("Usually spent",
                        "The mean of what a month spent outside the budgets, over the months named.",
                        Cell.of(Formatters.money(usual.cents())),
                        "a month, the mean of " + months(usual.months())));
            }
            blocks.add(new Stats(stats));
            List<Cell> said = new ArrayList<>();
            said.add(Cell.of("Adds is the month's total less its budgets. At most is what discretionary would have "
                    + "left by the end of the month if nothing more were spent from it and each budget were spent "
                    + "in full; a budget already overspent in " + current + " counts against it."
                    + (usual == null ? "" : " Likely is what would be left if discretionary is spent as it "
                            + "usually is.")));
            long spread = ahead.months().stream().mapToLong(Ahead.Line::spread).sum();
            if (spread != 0) {
                said.add(Cell.of("Purchases spread over months take " + Formatters.money(spread) + " of it in these "
                        + "months, which is spent already: At most" + (usual == null ? " is" : " and Likely are")
                        + " after their parts" + (usual == null ? "." : ", and Usually spent is without them.")));
            }
            if (usual == null) {
                said.add(Cell.of("The plan began in " + current + ". Once a whole month of it is behind, a column "
                        + "says what is likely to be left at the rate discretionary is spent."));
            }
            blocks.add(new Text(said));
            blocks.add(months(ahead));
        }
        return new Screen(Call.of(METHOD), "Looking ahead", "from " + current, blocks, List.of(
                BudgetScreen.open(Call.of(BudgetScreen.METHOD))), null);
    }

    private static ListBlock months(Ahead ahead) {
        boolean likely = ahead.usual() != null;
        List<Field> fields = new ArrayList<>();
        fields.add(field("month", "Month", Role.TITLE, 1));
        fields.add(right("total", "Total", Role.META, 5));
        fields.add(right("budgeted", "Budgeted", Role.META, 6));
        fields.add(right("adds", "Adds", Role.SUBTITLE, 4));
        fields.add(right("ahead", "At most", likely ? Role.STATUS : Role.VALUE, likely ? 3 : 2));
        if (likely) {
            fields.add(right("likely", "Likely", Role.VALUE, 2));
        }
        List<Row> rows = new ArrayList<>();
        for (Ahead.Line line : ahead.months()) {
            List<Cell> cells = new ArrayList<>(List.of(Cell.of(Formatters.month(line.month())),
                    Labels.money(line.total()), Labels.money(line.budgeted()), left(line.adds()),
                    left(line.ahead())));
            if (likely) {
                cells.add(left(line.likely()));
            }
            rows.add(Row.data(line.month().toString(), null, cells));
        }
        return new ListBlock(fields, rows, ListBlock.Select.NONE, null);
    }
}
