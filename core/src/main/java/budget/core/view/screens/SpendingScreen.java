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

import static budget.core.model.Words.word;
import static budget.core.view.screens.Labels.field;
import static budget.core.view.screens.Labels.right;

import budget.core.budget.BudgetFigures;
import budget.core.budget.Period;
import budget.core.budget.SpendingReport;
import budget.core.budget.SpendingReport.Line;
import budget.core.classify.Kind;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.CallNav;
import budget.core.view.Cell;
import budget.core.view.ClientContext;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code screen.spending {months, month}}, and by year {@code {by: "year", years, year}} (03 §4.1): what was
 * spent by category and period, a column for each month or year ending at the one named, newest last. The
 * expense categories under their groups, each group row carrying its subtotal; what has no category; then
 * the total, which is spending (03 §5.5). Apart and muted, what the transfers and the excluded amounts come
 * to, a line each.
 *
 * <p>By year the report also says what a row comes to per month, over the months that its years cover, and
 * a year the data covers in part says which months in its heading.
 *
 * <p>Opening a row lists its transactions of the newest period shown, a line of what is not counted the
 * whole of that period, and the keys {@code [} and {@code ]}
 * move the whole report a period, so every period can be opened. {@code y} shows the report by the other
 * unit, keeping the newest period: a month's year, and of a year its last month with anything in it.
 *
 * <p>{@code screen.spending {from, to}} is the same rows over any two dates, as one table (03 §4.3): what
 * was spent, and for a period of whole months what its months were budgeted and what is left of that, in
 * the budget screen's words. A category with a budget in one of the months has a row also when it spent
 * nothing; one without has no budget and nothing left. Under a plan the table ends with discretionary and
 * with the totals of the months against all that was spent. {@code [} and {@code ]} move the period by its
 * own length, and {@code b} shows, in the table's place, the budget of the month it ends in, which is where
 * what rolled over is.
 *
 * <p>{@code p} opens the form that chooses the period of the table, from the table and from the columns,
 * where the form starts at the newest of them.
 */
public final class SpendingScreen {
    public static final String METHOD = "screen.spending";
    public static final String RANGE_FORM = "spending.range.form";
    /** The value of {@code by} that asks for years; months need none. */
    public static final String BY_YEAR = "year";
    public static final int MOST_MONTHS = 36;
    public static final int MOST_YEARS = 20;
    /** What a period that is not whole months says in place of what it was budgeted. */
    static final String BY_THE_MONTH = "The budget is by the month: a period of whole months is shown against it.";

    private SpendingScreen() {}

    /** How many months, or years, a client of this size is sent when it asks for no number. */
    public static int columns(boolean years, ClientContext.Size size) {
        boolean months = !years;
        return switch (size) {
            case COMPACT -> months ? 3 : 2;
            case REGULAR -> months ? 6 : 4;
            case WIDE -> months ? 12 : 8;
        };
    }

    /**
     * The cells of one row: {@code first}, then what {@code line} comes to in the row's columns.
     * {@code against} is what the row was budgeted against what it spent, null for a row that has no budget.
     */
    private interface Cells {
        List<Cell> of(Cell first, Line line, Style style, BudgetFigures against);
    }

    /** {@code asked} is the number of periods the call asked for, null when the size decided. */
    public static Screen build(SpendingReport report, Integer asked) {
        List<Period> periods = report.periods();
        Period newest = periods.getLast();
        String span = (periods.size() == 1 ? "" : Formatters.period(periods.getFirst()) + " – ")
                + Formatters.period(newest);
        List<Action> actions = new ArrayList<>();
        Period reach = report.span() == null ? null : Period.of(report.span());
        actions.addAll(Labels.period(choosing(newest, false), newest, reach, p -> replacing(params(p, asked))));
        Labels.by(newest, reach, p -> replacing(params(p, null))).ifPresent(actions::add);

        boolean perMonth = report.byYear();
        List<Field> fields = new ArrayList<>();
        fields.add(field("category", "Category", Role.TITLE, 1));
        for (int i = 0; i < periods.size(); i++) {
            boolean last = i == periods.size() - 1;
            // The newer a period, the sooner a narrow client shows it; the total, and what it is per month,
            // come right after the newest.
            fields.add(right(id(periods.get(i)), heading(report.columns().get(i)), last ? Role.VALUE : Role.META,
                    last ? 2 : (perMonth ? 4 : 3) + periods.size() - 1 - i));
        }
        fields.add(right("total", "Total", Role.META, 3));
        if (perMonth) {
            fields.add(right("per_month", "Per month", Role.META, 4));
        }
        // An amount for each period, then their total, and by year what that is per month.
        Cells cells = (first, line, style, against) -> {
            List<Cell> row = new ArrayList<>();
            row.add(first);
            line.byPeriod().forEach(cents -> row.add(Labels.money(cents, style)));
            row.add(Labels.money(line.total(), style));
            if (perMonth) {
                row.add(Labels.money(report.perMonth(line), style));
            }
            return row;
        };
        return table(report, Call.of(METHOD, params(newest, asked)), span, actions, fields, cells, List.of());
    }

    /**
     * The table of a report over one period (03 §4.3): what each category spent in it and, when the period
     * is whole months, what its months were budgeted and what of that is left.
     */
    public static Screen over(SpendingReport report) {
        Period period = report.periods().getFirst();
        boolean budgeted = report.budgeted() != null;
        List<Action> actions = new ArrayList<>(Labels.period(choosing(period, true), period,
                report.span() == null ? null : Period.of(report.span()), p -> replacing(Labels.in(p))));
        actions.add(BudgetScreen.open(BudgetScreen.replacing(YearMonth.from(period.last()))));
        List<Field> fields = new ArrayList<>();
        fields.add(field("category", "Category", Role.TITLE, 1));
        if (budgeted) {
            fields.add(right("target", "Budget", Role.META, 4));
        }
        fields.add(right("spent", "Spent", budgeted ? Role.STATUS : Role.VALUE, budgeted ? 3 : 2));
        if (budgeted) {
            fields.add(right("remaining", "Left", Role.VALUE, 2));
        }
        return table(report, Call.of(METHOD, Labels.in(period)), Formatters.period(period), actions, fields,
                (first, line, style, against) -> {
                    Cell spent = Labels.money(line.total(), style);
                    return !budgeted ? List.of(first, spent)
                            : against == null ? List.of(first, Cell.of(""), spent, Cell.of(""))
                            : List.of(first, Labels.money(against.target(), style), spent,
                                    BudgetScreen.remaining(against, style));
                }, budgeted ? List.of() : List.of(new Text(List.of(Cell.of(BY_THE_MONTH, Style.MUTED)))));
    }

    /**
     * The screen of a report: its rows under {@code fields}, each row's cells as {@code cells} makes them,
     * then apart what is not counted, then {@code after}. A row opens its transactions of the newest period;
     * {@code others} are the screen's actions after that one.
     */
    private static Screen table(SpendingReport report, Call source, String subtitle, List<Action> others,
            List<Field> fields, Cells cells, List<Block> after) {
        Period opened = report.periods().getLast();
        List<Action> actions = new ArrayList<>();
        actions.add(TransactionsScreen.ofRow("Transactions"));
        actions.addAll(others);
        if (report.span() == null) {
            return new Screen(source, "Spending", subtitle, List.of(new Text(List.of(
                    Cell.of("Nothing is imported yet.", Style.STRONG),
                    Cell.of("The report fills in once there are transactions.")))), actions, null);
        }

        SpendingReport.Budgeted budgeted = report.budgeted();
        List<Row> rows = new ArrayList<>();
        for (SpendingReport.Group g : report.groups()) {
            rows.add(Row.group(cells.of(Cell.of(g.name().isEmpty() ? CategoriesScreen.NO_GROUP : g.name()),
                    g.subtotal(), null, null)));
            for (SpendingReport.Row r : g.rows()) {
                long id = r.category().id();
                rows.add(Row.data(BudgetScreen.rowId(id), Labels.categoryIn(id, opened), cells.of(
                        Cell.of(r.category().name()), r.amounts(), null,
                        budgeted == null ? null : budgeted.of(id, r.amounts().total()))));
            }
        }
        if (report.uncategorized().byPeriod().stream().anyMatch(cents -> cents != 0)) {
            rows.add(Row.data("uncategorized", Labels.uncategorizedIn(opened),
                    cells.of(Cell.of(Labels.UNCATEGORIZED, Style.WARN), report.uncategorized(), null, null)));
        }
        boolean planned = budgeted != null && budgeted.total() != null;
        if (planned) {
            long spent = budgeted.discretionary().spent();
            rows.add(Row.total(cells.of(Cell.of(BudgetScreen.DISCRETIONARY), new Line(List.of(spent), spent), null,
                    budgeted.discretionary())));
        }
        rows.add(Row.total(cells.of(Cell.of("Total"), report.spending(), null,
                planned ? new BudgetFigures(budgeted.total(), 0, report.spending().total()) : null)));

        List<Block> blocks = new ArrayList<>();
        blocks.add(new ListBlock(fields, rows, ListBlock.Select.ROW, null));
        List<Row> apart = new ArrayList<>();
        for (Kind kind : List.of(Kind.TRANSFER, Kind.EXCLUDED)) {
            Line line = kind == Kind.TRANSFER ? report.transfers() : report.excluded();
            // A kind that is not counted has no line when it comes to nothing in every period.
            if (line.byPeriod().stream().anyMatch(cents -> cents != 0)) {
                apart.add(Row.data(word(kind), Labels.in(opened),
                        cells.of(Cell.of(Labels.notCounted(kind), Style.MUTED), line, Style.MUTED, null)));
            }
        }
        if (!apart.isEmpty()) {
            blocks.add(new ListBlock(fields, apart, ListBlock.Select.ROW, null));
        }
        blocks.addAll(after);
        return new Screen(source, "Spending", subtitle, blocks, actions,
                "A row opens its transactions of " + Formatters.period(opened) + ".");
    }

    /**
     * The params that name the report: its newest month or year, {@code by} unless that is a month, and how
     * many of them when the call said so.
     */
    private static Map<String, Object> params(Period newest, Integer asked) {
        Map<String, Object> p = new LinkedHashMap<>();
        boolean years = newest.isYear();
        if (years) {
            p.put("by", BY_YEAR);
        }
        if (asked != null) {
            p.put(years ? "years" : "months", asked);
        }
        if (years) {
            p.put("year", newest.first().getYear());
        } else {
            p.put("month", YearMonth.from(newest.first()).toString());
        }
        return p;
    }

    /**
     * The call of the report that a screen of {@code period} opens: of a calendar month the columns that end
     * with it, of any other period its table.
     */
    public static Call of(Period period) {
        return Call.of(METHOD, period.isMonth() ? params(period, null) : Labels.in(period));
    }

    /**
     * The call of the form that chooses a period, from a screen that shows {@code shown}. The table of the
     * period chosen takes the place of a table, and comes after the columns.
     */
    public static Call choosing(Period shown, boolean table) {
        return Call.of(RANGE_FORM, CallNav.said(Labels.in(shown), table ? CallNav.REPLACE : null));
    }

    /** The call of a report with those params that takes the place of this one. */
    private static Call replacing(Map<String, Object> params) {
        return Call.replacing(METHOD, params);
    }

    /** The name of a month's or a year's field: {@code m2026-03}, {@code y2026}. */
    private static String id(Period period) {
        return period.isYear() ? "y" + period.first().getYear() : "m" + YearMonth.from(period.first());
    }

    /** A year the data covers in part says which months: {@code 2022 Jun–Dec}. */
    private static String heading(SpendingReport.Column column) {
        return Formatters.periodShort(column.period())
                + (column.partly() ? " " + Formatters.monthSpan(column.covered()) : "");
    }

}
